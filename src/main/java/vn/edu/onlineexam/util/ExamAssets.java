package vn.edu.onlineexam.util;

import jakarta.servlet.ServletContext;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/** Keep the exam document and its lightweight CSS/JS on the same release. */
public final class ExamAssets {
    private static final String REVISION = ExamAssets.class.getName();
    private static final List<String> FILES = List.of(
            "css/app.css", "css/subjects.css", "css/attempt-focus.css", "css/proctoring-dashboard.css",
            "js/theme.js", "js/ui.js", "img/ui-icons.svg", "img/academic-art.svg",
            "js/exam-window.js", "js/attempt.js", "css/attempt-review.css", "js/attempt-review.js",
            "js/attempt-contact.js", "js/attempt-navigator.js", "js/attempt-warnings.js",
            "js/browser-proctoring.js", "js/webcam.js", "js/webcam-preview.js",
            "js/face-monitor.js", "js/face-worker.js", "js/live-camera.js", "js/question-media.js", "js/proctoring-dashboard.js",
            "js/async-form.js", "js/attempt-client.js", "js/exam-experience.js", "js/attempt-audio.js");

    private ExamAssets() {}

    public static String examAsset(ServletContext context, String file) {
        return context.getContextPath() + "/assets/" + file + "?v=" + revision(context);
    }

    private static String revision(ServletContext context) {
        synchronized (context) {
            var cached = (String) context.getAttribute(REVISION);
            if (cached != null) return cached;
            try {
                var sha = MessageDigest.getInstance("SHA-256");
                for (String file : FILES) {
                    try (var input = context.getResourceAsStream("/assets/" + file)) {
                        if (input == null) throw new IllegalStateException("Missing exam asset: " + file);
                        sha.update(input.readAllBytes());
                    }
                }
                var revision = HexFormat.of().formatHex(sha.digest(), 0, 12);
                context.setAttribute(REVISION, revision);
                return revision;
            } catch (IOException | NoSuchAlgorithmException failure) {
                throw new IllegalStateException("Cannot version exam assets", failure);
            }
        }
    }
}
