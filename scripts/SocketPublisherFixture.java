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
                String command=Files.readString(file).strip();
                if(command.isEmpty())return;
                Files.delete(file);
                if(command.equals("saturate") || command.startsWith("hold:")){
                    holdDelivery(registry,file,command);
                    return;
                }
                long exam=Long.parseLong(command);
                long[] threads=Thread.getAllStackTraces().keySet().stream()
                    .filter(t->t.getContextClassLoader()==getClass().getClassLoader() && t.getName().matches("pool-[0-9]+-thread-[0-9]+"))
                    .mapToLong(Thread::threadId).toArray();
                Files.writeString(Path.of(file+".threads"),java.util.Arrays.toString(threads));
                registry.dispatch(new DashboardSockets.Change(UUID.randomUUID(),DashboardSockets.Kind.EXAM_UPDATED,exam,null));
            }catch(Exception e){throw new IllegalStateException("fixture dispatch failed",e);}
        },100,100,TimeUnit.MILLISECONDS);
    }
    // Hold only the scratch deployment's delivery executor. HTTP and MySQL stay live.
    private static void holdDelivery(DashboardSockets registry,Path marker,String command)throws Exception{
        var field=DashboardSockets.class.getDeclaredField("delivery");
        field.setAccessible(true);
        var pool=(ThreadPoolExecutor)field.get(registry);
        var running=new CountDownLatch(pool.getCorePoolSize());
        var release=new CountDownLatch(1);
        try{
            for(int i=0;i<pool.getCorePoolSize();i++)pool.execute(()->{
                running.countDown();
                try{release.await(12,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}
            });
            if(!running.await(4,TimeUnit.SECONDS))throw new IllegalStateException("workers busy");
            if(command.equals("saturate")){
                while(pool.getQueue().remainingCapacity()>0)pool.execute(()->{});
            }else{
                long exam=Long.parseLong(command.substring(5));
                registry.dispatch(new DashboardSockets.Change(UUID.randomUUID(),DashboardSockets.Kind.EXAM_UPDATED,exam,null));
            }
            Files.writeString(Path.of(marker+".full"),"ready");
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
            while(Files.exists(Path.of(marker+".full")) && System.nanoTime()<until)Thread.sleep(25);
        }finally{release.countDown();}
    }
    public void contextDestroyed(ServletContextEvent event){worker.shutdownNow();}
}
