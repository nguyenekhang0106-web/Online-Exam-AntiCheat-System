package fixture;

import jakarta.servlet.*;
import jakarta.servlet.annotation.WebListener;
import java.nio.file.*;
import java.util.UUID;
import java.util.concurrent.*;
import vn.edu.onlineexam.websocket.DashboardSockets;

/** Compiled only into the isolated Tomcat test copy of the WAR. */
@WebListener
public final class SocketPublisherFixture implements ServletContextListener {
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();
    public void contextInitialized(ServletContextEvent event){
        var file=Path.of(System.getenv("WS_FIXTURE_MARKER"));
        worker.scheduleWithFixedDelay(()->{
            try{
                if(!Files.exists(file))return;
                var registry=(DashboardSockets)event.getServletContext().getAttribute(DashboardSockets.class.getName());
                long exam=Long.parseLong(Files.readString(file).strip());
                Files.delete(file);
                long[] threads=Thread.getAllStackTraces().keySet().stream()
                    .filter(t->t.getContextClassLoader()==getClass().getClassLoader() && t.getName().matches("pool-[0-9]+-thread-[0-9]+"))
                    .mapToLong(Thread::threadId).toArray();
                Files.writeString(Path.of(file+".threads"),java.util.Arrays.toString(threads));
                registry.dispatch(new DashboardSockets.Change(UUID.randomUUID(),DashboardSockets.Kind.EXAM_UPDATED,exam,null));
            }catch(Exception e){throw new IllegalStateException("fixture dispatch failed",e);}
        },100,100,TimeUnit.MILLISECONDS);
    }
    public void contextDestroyed(ServletContextEvent event){worker.shutdownNow();}
}
