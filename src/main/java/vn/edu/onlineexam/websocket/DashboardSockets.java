package vn.edu.onlineexam.websocket;

import jakarta.servlet.*;
import jakarta.servlet.annotation.WebListener;
import java.util.*;
import java.util.concurrent.*;
import vn.edu.onlineexam.service.DashboardChanges;

@WebListener
public final class DashboardSockets implements ServletContextListener {
    static final String KEY=DashboardSockets.class.getName();
    private final Set<DashboardSocket> connections=ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService health=Executors.newSingleThreadScheduledExecutor();
    private final ExecutorService delivery=new ThreadPoolExecutor(8,8,0,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1024),new ThreadPoolExecutor.AbortPolicy());
    private volatile boolean stopping;
    private record Key(long exam, Long attempt, Kind kind) {}
    private final Map<Key, Change> pending=new LinkedHashMap<>();
    private final List<Change> pendingDistinct=new ArrayList<>();
    private final ScheduledExecutorService batch=Executors.newSingleThreadScheduledExecutor();

    private void committed(Kind kind,long exam,Long attempt){
        if(connections.stream().noneMatch(s->s.subscribedTo(exam)))return;
        dispatch(new Change(UUID.randomUUID(),kind,exam,attempt));
    }

    private void flush(){
        List<Change> ready;
        synchronized(pending){
            if(pending.isEmpty() && pendingDistinct.isEmpty()) ready=List.of();
            else {
                ready=new ArrayList<>(pending.size()+pendingDistinct.size());
                ready.addAll(pending.values());
                ready.addAll(pendingDistinct);
                pending.clear();
                pendingDistinct.clear();
            }
        }
        connections.forEach(DashboardSocket::recoverOverflow);
        if(ready.isEmpty())return;
        var byExam=new HashMap<Long,List<Change>>();
        for(var ch:ready)byExam.computeIfAbsent(ch.examId(),k->new ArrayList<>()).add(ch);
        for(var socket:connections){
            var subscription=socket.subscription();
            var batchChanges=byExam.get(subscription.exam());
            if(batchChanges==null || batchChanges.isEmpty())continue;
            try{delivery.execute(()->socket.deliverBatch(batchChanges,subscription));}
            catch(RejectedExecutionException full){socket.overflow();}
        }
    }
    public void contextInitialized(ServletContextEvent event){
        DashboardChanges.listen(this::committed);
        batch.scheduleWithFixedDelay(this::flush,100,100,TimeUnit.MILLISECONDS);
        event.getServletContext().setAttribute(KEY,this);
        health.scheduleWithFixedDelay(()->connections.forEach(DashboardSocket::revalidate),5,5,TimeUnit.SECONDS);
    }
    synchronized boolean add(DashboardSocket socket){
        if(stopping || connections.size()>=128 || connections.stream().filter(s->s.owner==socket.owner).count()>=8)return false;
        return connections.add(socket);
    }
    void remove(DashboardSocket socket){connections.remove(socket);}
    public static void revokeSessions(ServletContext context, Set<String> refs) {
        if (context.getAttribute(KEY) instanceof DashboardSockets registry) {
            registry.connections.forEach(socket -> socket.revokeSession(refs));
        }
    }
    public enum Kind { ATTEMPT_STARTED, ATTEMPT_PROGRESS_UPDATED, HEARTBEAT_UPDATED, PROCTORING_EVENT_CREATED,
        CONNECTION_STATUS_CHANGED, CONCURRENT_SESSION_CHANGED, WARNING_CREATED, ATTEMPT_SUBMITTED, ATTEMPT_FORCED_SUBMITTED, REVIEW_UPDATED, EXAM_UPDATED }
    public record Change(UUID eventId,Kind kind,long examId,Long attemptId,java.time.Instant observedAt){
        public Change(UUID eventId,Kind kind,long examId,Long attemptId){
            this(eventId,kind,examId,attemptId,java.time.Instant.now());
        }
    }
    private static final Set<Kind> BATCHED_DISTINCT=Set.of(
            Kind.ATTEMPT_STARTED, Kind.PROCTORING_EVENT_CREATED, Kind.ATTEMPT_SUBMITTED,
            Kind.CONNECTION_STATUS_CHANGED, Kind.CONCURRENT_SESSION_CHANGED);

    public void dispatch(Change change){
        if(stopping)return;
        if(change.kind()==Kind.ATTEMPT_PROGRESS_UPDATED || change.kind()==Kind.HEARTBEAT_UPDATED){
            var key=new Key(change.examId(),change.attemptId(),change.kind());
            synchronized(pending){
                if(pending.size()<1024 || pending.containsKey(key)){pending.put(key,change);return;}
            }
            connections.forEach(s->{if(s.subscribedTo(change.examId()))s.overflow();});
        }else if(BATCHED_DISTINCT.contains(change.kind())){
            synchronized(pending){
                if(pendingDistinct.size()<2048){pendingDistinct.add(change);return;}
            }
            connections.forEach(s->{if(s.subscribedTo(change.examId()))s.overflow();});
        }else distribute(change);
    }

    private void distribute(Change change){
        for(var socket:connections){
            var subscription=socket.subscription();
            if(subscription.exam()!=change.examId())continue;
            try{delivery.execute(()->socket.deliver(change,subscription));}
            catch(RejectedExecutionException full){socket.overflow();}
        }
    }

    public void contextDestroyed(ServletContextEvent event){
        synchronized(this){stopping=true;}
        DashboardChanges.listen(null);
        batch.shutdownNow();
        synchronized(pending){pending.clear();pendingDistinct.clear();}
        health.shutdownNow();delivery.shutdownNow();
        connections.forEach(DashboardSocket::disconnect);
        event.getServletContext().removeAttribute(KEY);
    }
}
