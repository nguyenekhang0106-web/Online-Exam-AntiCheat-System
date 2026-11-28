package vn.edu.onlineexam.service;

import vn.edu.onlineexam.websocket.DashboardSockets.Kind;

/** Webapp-local listener, optional for JDBC tools running outside Tomcat. */
public final class DashboardChanges {
    private DashboardChanges() {}

    @FunctionalInterface
    public interface Listener {
        void committed(Kind kind, long examId, Long attemptId);
    }

    private static volatile Listener listener;

    public static void listen(Listener value) {
        listener = value;
    }

    static void publish(Kind kind, long examId, Long attemptId) {
        var current = listener;
        if (current != null) current.committed(kind, examId, attemptId);
    }
}
