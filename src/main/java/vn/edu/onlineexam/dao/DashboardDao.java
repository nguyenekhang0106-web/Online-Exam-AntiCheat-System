package vn.edu.onlineexam.dao;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import vn.edu.onlineexam.model.DashboardQuery;
import vn.edu.onlineexam.model.DashboardResponse;

/** SQL JSON_OBJECT projections are the dashboard wire DTOs. No entity is serialized. */
public final class DashboardDao {
    private static String load(String name) {
        try (var in = DashboardDao.class.getResourceAsStream("/dashboard/" + name + ".sql")) {
            return new String(Objects.requireNonNull(in).readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }
    private static final String BASE = load("base");
    private static final String SUMMARY = load("summary");
    private static final String PARTICIPANTS = load("participants");
    private static final String PARTICIPANTS_CAMERA = load("participants-camera");
    private static final String EVENTS = load("events");

    public record ExamChoice(long id,String title,String status,boolean publicExam,boolean live) {}

    public List<ExamChoice> choices(Connection connection,long owner) throws SQLException {
        String sql = """
                SELECT e.id,e.title,e.status,EXISTS(SELECT 1 FROM exam_public_assignments p WHERE p.exam_id=e.id),JSON_VALUE(e.policy_snapshot_json,'$.webcam.live')
                FROM exams e WHERE e.created_by=? ORDER BY e.created_at DESC,e.id DESC
                """;
        try (var statement=connection.prepareStatement(sql)) {
            statement.setLong(1,owner);
            try (var rows=statement.executeQuery()) {
                var choices=new ArrayList<ExamChoice>();
                while(rows.next()) choices.add(new ExamChoice(rows.getLong(1),rows.getString(2),rows.getString(3),rows.getBoolean(4),rows.getInt(5)==1));
                return choices;
            }
        }
    }

    public boolean owns(Connection c,long owner,long examId) throws SQLException {
        try (var check = c.prepareStatement("SELECT id FROM exams WHERE id=? AND created_by=?")) {
            check.setLong(1,examId);
            check.setLong(2,owner);
            try (var rows=check.executeQuery()) { return rows.next(); }
        }
    }
    public boolean authorized(Connection c,String sessionRef,long owner,long examId) throws SQLException {
        String sql = """
                SELECT 1 FROM login_sessions s
                JOIN users u ON u.id=s.user_id
                JOIN user_roles ur ON ur.user_id=u.id
                JOIN roles r ON r.id=ur.role_id
                WHERE s.session_hash=? AND s.user_id=?
                  AND s.revoked_at IS NULL AND s.expires_at>UTC_TIMESTAMP(3)
                  AND s.last_seen_at>UTC_TIMESTAMP(3)-INTERVAL 30 MINUTE
                  AND u.status='ACTIVE' AND r.role_code='TEACHER'
                """ + (examId > 0 ? " AND EXISTS(SELECT 1 FROM exams e WHERE e.id=? AND e.created_by=u.id)" : "") + " LIMIT 1";
        try (var check = c.prepareStatement(sql)) {
            check.setString(1,sessionRef);
            check.setLong(2,owner);
            if (examId > 0) check.setLong(3,examId);
            try (var rows=check.executeQuery()) { return rows.next(); }
        }
    }
    public DashboardResponse read(Connection c, long owner, String view, DashboardQuery f) throws SQLException {
        if (!owns(c,owner,f.examId())) throw new NoSuchElementException();
        List<Object> params = new ArrayList<>(List.of(f.examId(),owner));
        String query = SUMMARY;
        boolean summary = view.equals("summary");
        if (!summary) {
            List<String> filters = new ArrayList<>(List.of("TRUE"));
            if (!f.q().isEmpty()) {
                filters.add("(LOCATE(?,p.fullName)>0 OR LOCATE(?,p.studentCode)>0)");
                params.add(f.q());
                params.add(f.q());
            }
            if (!f.status().isEmpty()) { filters.add("p.attemptStatus=?"); params.add(f.status()); }
            if (!f.connection().isEmpty()) { filters.add("p.connectionStatus=?"); params.add(f.connection()); }
            if (f.warned()!=null) { filters.add("(p.warningCount>0)=?"); params.add(f.warned()); }
            boolean events = view.equals("events");
            boolean cameraQuery = !events && (f.sort().equals("ai") || !f.camera().isEmpty());
            if (!events && !f.camera().isEmpty()) {
                filters.add(switch (f.camera()) {
                    case "READY" -> "p.attemptStatus='IN_PROGRESS' AND p.webcamState='CAMERA_READY'";
                    case "AI_ALERT" -> "p.faceEventCount>0";
                    case "ISSUE" -> "(p.webcamState IN ('CAMERA_INTERRUPTED','AI_UNAVAILABLE') OR (p.attemptStatus='IN_PROGRESS' AND p.webcamState IN ('NOT_STARTED','UNKNOWN')))";
                    default -> throw new IllegalArgumentException();
                });
            }
            String where = String.join(" AND ",filters);
            String direction = f.sort().equals("oldest") ? " ASC" : " DESC";
            String order = f.sort().equals("ai")
                    ? "p.faceEventCount DESC,p.latestFaceAt DESC,(p.attemptStatus='IN_PROGRESS') DESC,(p.webcamState='CAMERA_READY') DESC,p.warningCount DESC,p.startedAt DESC,p.studentId,p.attemptId DESC"
                    : (f.sort().equals("warnings") ? "p.warningCount DESC," : "")
                      + (events ? "v.server_received_at"+direction+",v.id"+direction
                                : "p.startedAt"+direction+",p.studentId,p.attemptId"+direction);
            query = events ? EVENTS.formatted(where,order,order.replace("v.","ep.").replace("p.warningCount","ep.warningCount"))
                           : (cameraQuery ? PARTICIPANTS_CAMERA : PARTICIPANTS).formatted(where,order,order);
            params.add(f.pageSize()+1);
            params.add((long)(f.page()-1)*f.pageSize());
        }
        try (var stmt=c.prepareStatement(BASE+query)) {
            for (int i=0;i<params.size();i++) stmt.setObject(i+1,params.get(i));
            try (var rows=stmt.executeQuery()) {
                if (summary) { if (!rows.next()) throw new NoSuchElementException(); return new DashboardResponse.Summary(rows.getString(1)); }
                var items=new ArrayList<String>();
                while (rows.next()) {
                    if (items.size()==f.pageSize()) return new DashboardResponse.Page(f.page(),f.pageSize(),true,items);
                    items.add(rows.getString(1));
                }
                return new DashboardResponse.Page(f.page(),f.pageSize(),false,items);
            }
        }
    }
}
