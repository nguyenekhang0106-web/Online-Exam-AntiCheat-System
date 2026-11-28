package vn.edu.onlineexam.websocket;

import jakarta.servlet.*;
import jakarta.servlet.annotation.WebListener;
import java.util.*;
import java.util.concurrent.*;

@WebListener
public final class DashboardSockets implements ServletContextListener {
    static final String KEY=DashboardSockets.class.getName();
    private final Set<DashboardSocket> connections=ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService health=Executors.newSingleThreadScheduledExecutor();
    // Hints may be dropped under pressure; REST remains authoritative.
    private final ExecutorService delivery=new ThreadPoolExecutor(4,4,0,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(256),new ThreadPoolExecutor.DiscardPolicy());
    private boolean stopping;
    public void contextInitialized(ServletContextEvent event){
        event.getServletContext().setAttribute(KEY,this);
        health.scheduleWithFixedDelay(()->connections.forEach(DashboardSocket::revalidate),15,15,TimeUnit.SECONDS);
    }
    synchronized boolean add(DashboardSocket socket){
        if(stopping || connections.size()>=128 || connections.stream().filter(s->s.owner==socket.owner).count()>=8)return false;
        return connections.add(socket);
    }
    void remove(DashboardSocket socket){connections.remove(socket);}
    public enum Kind { ATTEMPT_STARTED, ATTEMPT_PROGRESS_UPDATED, HEARTBEAT_UPDATED, PROCTORING_EVENT_CREATED,
        WARNING_CREATED, ATTEMPT_SUBMITTED, ATTEMPT_FORCED_SUBMITTED, REVIEW_UPDATED, EXAM_UPDATED }
    public record Change(UUID eventId,Kind kind,long examId,Long attemptId){}
    /** Internal invalidation hint. Future callers must invoke after commit. */
    public void dispatch(Change change){connections.forEach(s->{if(s.subscribedTo(change.examId()))delivery.execute(()->s.deliver(change));});}
    public void contextDestroyed(ServletContextEvent event){
        synchronized(this){stopping=true;}
        health.shutdownNow();delivery.shutdownNow();
        connections.forEach(DashboardSocket::disconnect);
        event.getServletContext().removeAttribute(KEY);
    }
}
