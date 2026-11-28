package vn.edu.onlineexam.service;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import vn.edu.onlineexam.util.ConnectionFactory;
import vn.edu.onlineexam.websocket.DashboardSockets.Kind;

/** Additional JDBC boundary tests in the runner JVM; WebSocket acceptance runs in Tomcat. */
public final class VerifyNestedCommit {
    public static void run(ConnectionFactory factory) throws SQLException {
        var outer = new JdbcUnitOfWork(factory);
        var inner = new JdbcUnitOfWork(factory);
        var received = new ArrayList<Kind>();
        DashboardChanges.listen((kind, exam, attempt) -> {
            received.add(kind);
            if (kind == Kind.WARNING_CREATED) throw new IllegalStateException("Injected publisher failure");
        });
        try {
            int result = outer.transaction(c -> {
                outer.changed(c, Kind.WARNING_CREATED, 1, 1L);
                inner.transaction(nested -> {
                    if (nested != c) throw new AssertionError("Nested connection");
                    inner.changed(nested, Kind.ATTEMPT_FORCED_SUBMITTED, 1, 1L);
                    return null;
                });
                if (!received.isEmpty()) throw new AssertionError("Early publication");
                return 42;
            });
            if (result != 42 || !received.equals(List.of(Kind.WARNING_CREATED, Kind.ATTEMPT_FORCED_SUBMITTED)))
                throw new AssertionError("Commit result after publisher failure");
            received.clear();
            try {
                outer.transaction(c -> {
                    outer.changed(c, Kind.ATTEMPT_STARTED, 1, 1L);
                    try {
                        inner.transaction(nested -> { throw new SQLException("Injected nested failure"); });
                    } catch (SQLException handled) { /* outer must still roll back */ }
                    return null;
                });
                throw new AssertionError("Nested failure committed");
            } catch (SQLException expected) {
                if (!"Nested transaction requested rollback".equals(expected.getMessage())) throw expected;
            }
            if (!received.isEmpty()) throw new AssertionError("Rollback delivered");
            System.out.println("PASS nested JDBC rollback-only and publisher failure after commit");
        } finally { DashboardChanges.listen(null); }
    }
}
