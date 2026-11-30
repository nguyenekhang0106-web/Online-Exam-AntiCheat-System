package vn.edu.onlineexam.websocket;

import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@WebListener
public final class LiveCameraLifecycle implements ServletContextListener {
    private final ScheduledExecutorService health=Executors.newSingleThreadScheduledExecutor();
    @Override public void contextInitialized(ServletContextEvent event){
        health.scheduleWithFixedDelay(LiveCameraSocket::inspectPairs,5,5,TimeUnit.SECONDS);
    }
    @Override public void contextDestroyed(ServletContextEvent event){
        health.shutdownNow();
        LiveCameraSocket.shutdown();
    }
}
