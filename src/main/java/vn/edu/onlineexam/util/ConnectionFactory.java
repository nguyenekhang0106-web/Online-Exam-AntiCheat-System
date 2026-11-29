package vn.edu.onlineexam.util;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@FunctionalInterface
public interface ConnectionFactory {
    /** Returns a caller-owned connection (or pooled lease) in auto-commit mode with UTC session timezone. */
    Connection open() throws SQLException;

    /** Returns a connection intended for read-only work (isolated from write-pool saturation when pooled). */
    default Connection openReadOnly() throws SQLException {
        return open();
    }

    static ConnectionFactory fromEnvironment() {
        var config = JdbcSettings.load(System.getenv());
        String url = config.get("DB_URL");
        String user = config.get("DB_USER");
        String password = config.get("DB_PASSWORD");
        if (!url.startsWith("jdbc:mysql://")) {
            throw new IllegalArgumentException("DB_URL must be a MySQL JDBC URL");
        }
        int maxWrite = PoolRegistry.configuredMaxPool();
        int maxRead = Math.max(12, Math.min(24, (maxWrite * 2) / 3));
        var writePool = PoolRegistry.forConfig(url, user, password, "W", maxWrite, Connection.TRANSACTION_READ_COMMITTED, false);
        var readPool = PoolRegistry.forConfig(url, user, password, "R", maxRead, Connection.TRANSACTION_REPEATABLE_READ, true);
        return new ConnectionFactory() {
            @Override public Connection open() throws SQLException { return writePool.borrow(); }
            @Override public Connection openReadOnly() throws SQLException { return readPool.borrow(); }
        };
    }

    /** Lazy environment-backed factory preserving both read-only and write pool routing. */
    static ConnectionFactory lazyFromEnvironment() {
        return new ConnectionFactory() {
            @Override public Connection open() throws SQLException { return fromEnvironment().open(); }
            @Override public Connection openReadOnly() throws SQLException { return fromEnvironment().openReadOnly(); }
        };
    }

    /** Closes all pooled physical connections cleanly (invoked on webapp undeploy/reload). */
    static void closeAll() {
        PoolRegistry.closeAll();
    }

    final class PoolRegistry {
        private record Key(String url, String user, String password, String kind) {}
        private static final class Physical {
            final Connection raw;
            long returnedAtNanos;
            boolean autoCommit = true;
            boolean readOnly;
            int isolation;

            Physical(Connection raw, int isolation, boolean readOnly) {
                this.raw = raw;
                this.isolation = isolation;
                this.readOnly = readOnly;
            }
        }
        private static final Map<Key, Pool> POOLS = new ConcurrentHashMap<>();

        static int configuredMaxPool() {
            String raw = System.getenv("ONLINE_EXAM_DB_POOL_MAX");
            if (raw != null && !raw.isBlank()) {
                try {
                    return Math.max(8, Math.min(128, Integer.parseInt(raw.strip())));
                } catch (NumberFormatException ignored) {}
            }
            int cores = Runtime.getRuntime().availableProcessors();
            return Math.max(16, Math.min(24, cores * 2));
        }

        static Pool forConfig(String url, String user, String password, String kind, int maxSize, int defaultIsolation, boolean defaultReadOnly) {
            return POOLS.compute(new Key(url, user, password, kind), (k, existing) ->
                    existing != null && !existing.closed.get() ? existing : new Pool(url, user, password, maxSize, defaultIsolation, defaultReadOnly));
        }

        static void closeAll() {
            for (var key : POOLS.keySet()) {
                var pool = POOLS.remove(key);
                if (pool != null) pool.shutdown();
            }
        }

        static final class Pool {
            private static final long VALIDATE_IDLE_NANOS = TimeUnit.SECONDS.toNanos(15);
            private final String url, user, password;
            private final int defaultIsolation;
            private final boolean defaultReadOnly;
            private final Semaphore permits;
            private final ArrayBlockingQueue<Physical> idle;
            final AtomicBoolean closed = new AtomicBoolean();

            Pool(String url, String user, String password, int maxSize, int defaultIsolation, boolean defaultReadOnly) {
                this.url = url;
                this.user = user;
                this.password = password;
                this.defaultIsolation = defaultIsolation;
                this.defaultReadOnly = defaultReadOnly;
                this.permits = new Semaphore(maxSize, true);
                this.idle = new ArrayBlockingQueue<>(maxSize);
            }

            private Physical createPhysical() throws SQLException {
                Connection connection = DriverManager.getConnection(url, user, password);
                try {
                    try (PreparedStatement statement = connection.prepareStatement("SET SESSION time_zone = '+00:00'")) {
                        statement.execute();
                    }
                    if (defaultIsolation != Connection.TRANSACTION_REPEATABLE_READ) {
                        connection.setTransactionIsolation(defaultIsolation);
                    }
                    if (defaultReadOnly) {
                        connection.setReadOnly(true);
                    }
                    return new Physical(connection, defaultIsolation, defaultReadOnly);
                } catch (SQLException | RuntimeException ex) {
                    closeQuietly(connection);
                    throw ex;
                }
            }

            Connection borrow() throws SQLException {
                if (closed.get()) throw new SQLException("Connection pool closed");
                boolean acquired;
                try {
                    acquired = permits.tryAcquire(10, TimeUnit.SECONDS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new SQLException("Interrupted while waiting for database connection", ie);
                }
                if (!acquired) throw new SQLException("Database connection pool exhausted");

                Physical physical = null;
                try {
                    long now = System.nanoTime();
                    Physical candidate;
                    while ((candidate = idle.poll()) != null) {
                        if (isUsable(candidate, now)) {
                            physical = candidate;
                            break;
                        }
                        closeQuietly(candidate.raw);
                    }
                    if (physical == null) physical = createPhysical();
                    return wrap(physical);
                } catch (SQLException | RuntimeException | Error ex) {
                    if (physical != null) closeQuietly(physical.raw);
                    permits.release();
                    throw ex;
                }
            }

            private static boolean isUsable(Physical p, long now) {
                try {
                    if (p.raw.isClosed()) return false;
                    if (now - p.returnedAtNanos >= VALIDATE_IDLE_NANOS && !p.raw.isValid(1)) return false;
                    return true;
                } catch (SQLException e) {
                    return false;
                }
            }

            private Connection wrap(Physical physical) {
                Connection raw = physical.raw;
                var leaseClosed = new AtomicBoolean();
                return (Connection) Proxy.newProxyInstance(
                        Connection.class.getClassLoader(),
                        new Class<?>[]{Connection.class},
                        (proxy, method, args) -> {
                            String name = method.getName();
                            if ("equals".equals(name)) return proxy == args[0];
                            if ("hashCode".equals(name)) return System.identityHashCode(proxy);
                            if ("toString".equals(name)) return "PooledConnection[" + raw + "]";
                            if ("isClosed".equals(name)) return leaseClosed.get() || raw.isClosed();
                            if ("close".equals(name)) {
                                if (leaseClosed.compareAndSet(false, true)) release(physical);
                                return null;
                            }
                            if (leaseClosed.get()) throw new SQLException("Connection is closed");
                            if ("setAutoCommit".equals(name) && args != null && args.length == 1) {
                                boolean target = (Boolean) args[0];
                                if (physical.autoCommit == target) return null;
                                raw.setAutoCommit(target);
                                physical.autoCommit = target;
                                return null;
                            }
                            if ("getAutoCommit".equals(name)) return physical.autoCommit;
                            if ("setReadOnly".equals(name) && args != null && args.length == 1) {
                                boolean target = (Boolean) args[0];
                                if (physical.readOnly == target) return null;
                                raw.setReadOnly(target);
                                physical.readOnly = target;
                                return null;
                            }
                            if ("isReadOnly".equals(name)) return physical.readOnly;
                            if ("setTransactionIsolation".equals(name) && args != null && args.length == 1) {
                                int target = (Integer) args[0];
                                if (physical.isolation == target) return null;
                                raw.setTransactionIsolation(target);
                                physical.isolation = target;
                                return null;
                            }
                            if ("getTransactionIsolation".equals(name)) return physical.isolation;
                            try {
                                return method.invoke(raw, args);
                            } catch (InvocationTargetException ite) {
                                throw ite.getTargetException();
                            }
                        });
            }

            private void release(Physical physical) {
                Connection raw = physical.raw;
                boolean reusable = !closed.get();
                try {
                    if (reusable) {
                        if (raw.isClosed()) {
                            reusable = false;
                        } else {
                            if (!physical.autoCommit) {
                                try { raw.rollback(); } catch (SQLException rollbackErr) { reusable = false; }
                                if (reusable) {
                                    raw.setAutoCommit(true);
                                    physical.autoCommit = true;
                                }
                            }
                            if (reusable && physical.readOnly != defaultReadOnly) {
                                raw.setReadOnly(defaultReadOnly);
                                physical.readOnly = defaultReadOnly;
                            }
                            if (reusable && physical.isolation != defaultIsolation) {
                                raw.setTransactionIsolation(defaultIsolation);
                                physical.isolation = defaultIsolation;
                            }
                        }
                    }
                } catch (SQLException | RuntimeException e) {
                    reusable = false;
                } finally {
                    physical.returnedAtNanos = System.nanoTime();
                    if (!reusable || closed.get() || !idle.offer(physical)) {
                        closeQuietly(raw);
                    }
                    permits.release();
                }
            }

            void shutdown() {
                closed.set(true);
                Physical p;
                while ((p = idle.poll()) != null) closeQuietly(p.raw);
            }

            private static void closeQuietly(Connection c) {
                try { c.close(); } catch (SQLException | RuntimeException ignored) {}
            }
        }
    }
}
