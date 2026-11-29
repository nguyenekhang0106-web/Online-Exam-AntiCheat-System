package vn.edu.onlineexam.service;

import java.sql.*;
import java.util.concurrent.*;
import vn.edu.onlineexam.dao.DashboardDao;
import vn.edu.onlineexam.model.*;
import vn.edu.onlineexam.util.ConnectionFactory;

public final class DashboardService {
    private record ReadKey(long owner, String view, DashboardQuery query) {}
    private final ConnectionFactory factory;
    private final DashboardDao dao=new DashboardDao();
    private final ConcurrentHashMap<ReadKey, CompletableFuture<DashboardResponse>> inflight = new ConcurrentHashMap<>();
    public DashboardService(ConnectionFactory factory) { this.factory=factory; }

    public java.util.List<DashboardDao.ExamChoice> choices(AuthUser actor) throws SQLException {
        if (actor==null || !actor.roles().contains("TEACHER")) throw new SecurityException();
        return new JdbcUnitOfWork(factory).read(c -> dao.choices(c,actor.id()));
    }

    public DashboardResponse read(AuthUser actor,String view,DashboardQuery query) throws SQLException {
        if (actor==null || !actor.roles().contains("TEACHER")) throw new SecurityException();
        var key = new ReadKey(actor.id(), view, query);
        var created = new CompletableFuture<DashboardResponse>();
        var existing = inflight.putIfAbsent(key, created);
        if (existing != null) {
            try { return existing.get(); }
            catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new SQLException("Interrupted waiting for dashboard snapshot", ie);
            } catch (ExecutionException ee) {
                Throwable cause = ee.getCause();
                if (cause instanceof SQLException sqle) throw sqle;
                if (cause instanceof RuntimeException re) throw re;
                if (cause instanceof Error err) throw err;
                throw new SQLException("Dashboard query failed", cause);
            }
        }
        try {
            DashboardResponse result = readFresh(actor.id(), view, query);
            created.complete(result);
            return result;
        } catch (Throwable failure) {
            created.completeExceptionally(failure);
            if (failure instanceof SQLException sqle) throw sqle;
            if (failure instanceof RuntimeException re) throw re;
            throw (Error) failure;
        } finally {
            inflight.remove(key, created);
        }
    }

    private DashboardResponse readFresh(long ownerId,String view,DashboardQuery query) throws SQLException {
        try (var c=factory.openReadOnly()) {
            c.setReadOnly(true);
            c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            c.setAutoCommit(false);
            try {
                DashboardResponse result=dao.read(c,ownerId,view,query);
                c.commit();
                return result;
            } catch (RuntimeException | SQLException e) {
                try { c.rollback(); } catch (SQLException rollback) { e.addSuppressed(rollback); }
                throw e;
            }
        }
    }
}
