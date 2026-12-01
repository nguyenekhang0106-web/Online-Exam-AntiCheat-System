package vn.edu.onlineexam.service;

import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Single container-managed scheduler executing database retention cleanup every 60 minutes
 * (configurable via DB_CLEANUP_* / DB_RETENTION_* environment variables).
 */
@WebListener
public final class DatabaseCleanupScheduler implements ServletContextListener {
    public static final String CONTEXT_KEY = DatabaseCleanupScheduler.class.getName();
    private static final System.Logger LOG = System.getLogger(DatabaseCleanupScheduler.class.getName());

    private DatabaseCleanupService cleanup;
    private ScheduledExecutorService executor;

    @Override
    public void contextInitialized(ServletContextEvent event) {
        cleanup = DatabaseCleanupService.configured();
        event.getServletContext().setAttribute(CONTEXT_KEY, cleanup);
        var cfg = cleanup.config();
        if (!cfg.enabled()) {
            LOG.log(System.Logger.Level.INFO, "Automatic database cleanup scheduler is disabled (DB_CLEANUP_ENABLED=0).");
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon(true).name("online-exam-db-cleanup").factory());
        long initialDelaySec = cfg.initialDelaySeconds();
        long intervalSec = TimeUnit.MINUTES.toSeconds(cfg.intervalMinutes());
        executor.scheduleWithFixedDelay(this::runSafe, initialDelaySec, intervalSec, TimeUnit.SECONDS);
        LOG.log(System.Logger.Level.INFO,
                "Database cleanup scheduler started: interval={0}m, batchSize={1}, audit={2}d/{3}d, login={4}h, attemptSession={5}d, notification={6}d/{7}d, authToken={8}h",
                cfg.intervalMinutes(), cfg.batchSize(), cfg.auditDays(), cfg.auditCriticalDays(),
                cfg.loginSessionHours(), cfg.attemptSessionDays(),
                cfg.notificationReadDays(), cfg.notificationUnreadDays(), cfg.authTokenHours());
    }

    private void runSafe() {
        try {
            var stats = cleanup.runCleanupCycle();
            int total = stats.totalDeleted();
            if (total > 0) {
                LOG.log(System.Logger.Level.INFO,
                        "Database cleanup cycle completed: totalDeleted={0}, breakdown={1}",
                        total, stats.deletedByCategory());
            }
        } catch (RuntimeException unexpected) {
            LOG.log(System.Logger.Level.WARNING, "Database cleanup cycle encountered an unexpected error", unexpected);
        }
    }

    @Override
    public void contextDestroyed(ServletContextEvent event) {
        event.getServletContext().removeAttribute(CONTEXT_KEY);
        if (cleanup != null) {
            cleanup.requestStop();
        }
        if (executor != null) {
            executor.shutdown();
            try {
                if (!executor.awaitTermination(3, TimeUnit.SECONDS)) {
                    executor.shutdownNow();
                }
                if (executor.awaitTermination(1, TimeUnit.SECONDS)) {
                    LOG.log(System.Logger.Level.INFO, "Database cleanup scheduler stopped.");
                }
            } catch (InterruptedException interrupted) {
                executor.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }
}
