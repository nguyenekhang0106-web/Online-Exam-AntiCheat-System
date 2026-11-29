package vn.edu.onlineexam.service;

import java.sql.*;
import vn.edu.onlineexam.dao.DashboardDao;
import vn.edu.onlineexam.model.*;
import vn.edu.onlineexam.util.ConnectionFactory;

public final class DashboardService {
    private final ConnectionFactory factory;
    private final DashboardDao dao=new DashboardDao();
    public DashboardService(ConnectionFactory factory) { this.factory=factory; }

    public java.util.List<DashboardDao.ExamChoice> choices(AuthUser actor) throws SQLException {
        if (actor==null || !actor.roles().contains("TEACHER")) throw new SecurityException();
        return new JdbcUnitOfWork(factory).read(c -> dao.choices(c,actor.id()));
    }

    public DashboardResponse read(AuthUser actor,String view,DashboardQuery query) throws SQLException {
        if (actor==null || !actor.roles().contains("TEACHER")) throw new SecurityException();
        try (var c=factory.openReadOnly()) {
            c.setReadOnly(true);
            c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            c.setAutoCommit(false);
            try {
                DashboardResponse result=dao.read(c,actor.id(),view,query);
                c.commit();
                return result;
            } catch (RuntimeException | SQLException e) {
                try { c.rollback(); } catch (SQLException rollback) { e.addSuppressed(rollback); }
                throw e;
            }
        }
    }
}
