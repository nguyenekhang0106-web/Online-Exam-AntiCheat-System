package vn.edu.onlineexam.service;

import java.sql.Connection;
import java.sql.SQLException;
import vn.edu.onlineexam.util.ConnectionFactory;

public final class JdbcUnitOfWork {
    private final ConnectionFactory connections;

    public JdbcUnitOfWork(ConnectionFactory connections) {
        this.connections = java.util.Objects.requireNonNull(connections);
    }

    @FunctionalInterface
    public interface Work<T> {
        T execute(Connection connection) throws SQLException;
    }

    public <T> T read(Work<T> work) throws SQLException {
        try (Connection connection = connections.openReadOnly()) {
            connection.setReadOnly(true);
            return work.execute(connection);
        }
    }

    // Bound to this invocation and its connection, including helpers sharing that connection.
    private static final class Pending {
        final Connection connection;
        final java.util.List<Runnable> callbacks = new java.util.ArrayList<>();
        boolean rollbackOnly;

        Pending(Connection connection) { this.connection = connection; }
    }
    private static final ThreadLocal<Pending> active = new ThreadLocal<>();

    void changed(Connection connection, vn.edu.onlineexam.websocket.DashboardSockets.Kind kind, long exam, Long attempt) {
        var work = active.get();
        if (work == null || work.connection != connection) throw new IllegalStateException("No active transaction");
        work.callbacks.add(() -> DashboardChanges.publish(kind, exam, attempt));
    }

    public <T> T transaction(Work<T> work) throws SQLException {
        var outer = active.get();
        if (outer != null) {
            try { return work.execute(outer.connection); }
            catch (SQLException | RuntimeException | Error failure) {
                outer.rollbackOnly = true;
                throw failure;
            }
        }
        Pending transaction;
        T result;
        try (Connection connection = connections.open()) {
            connection.setAutoCommit(false);
            transaction = new Pending(connection);
            active.set(transaction);
            try {
                result = work.execute(connection);
                if (transaction.rollbackOnly) throw new SQLException("Nested transaction requested rollback");
                connection.commit();
            } catch (SQLException | RuntimeException | Error failure) {
                try { connection.rollback(); } catch (SQLException rollbackError) { failure.addSuppressed(rollbackError); }
                throw failure;
            } finally {
                active.remove();
            }
        }
        for (var callback : transaction.callbacks) {
            try { callback.run(); }
            catch (RuntimeException failure) {
                System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "Dashboard hint unavailable after commit");
            }
        }
        return result;
    }
}
