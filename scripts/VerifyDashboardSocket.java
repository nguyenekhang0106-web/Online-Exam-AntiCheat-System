import java.net.URI;
import java.net.http.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;

final class VerifyDashboardSocket implements WebSocket.Listener,AutoCloseable {
    final BlockingQueue<String> replies=new LinkedBlockingQueue<>();
    volatile boolean pauseReads;
    final StringBuilder partial=new StringBuilder();
    final java.util.concurrent.atomic.AtomicInteger progressHints=new java.util.concurrent.atomic.AtomicInteger();
    final java.util.concurrent.atomic.LongAccumulator maxLatencyMs=new java.util.concurrent.atomic.LongAccumulator(Long::max,0);
    final WebSocket socket;
    static final String origin="http://127.0.0.1:18085";
    VerifyDashboardSocket(AcceptAuth client,String site){
        this(client,site,"ws/teacher/proctoring/dashboard");
    }
    VerifyDashboardSocket(AcceptAuth client,String site,String path){
        var builder=client.http.newWebSocketBuilder();
        if(site!=null)builder.header("Origin",site);
        socket=builder.buildAsync(URI.create(AcceptAuth.base.resolve(path).toString().replace("http:","ws:")),this).join();
    }
    public CompletionStage<?> onText(WebSocket ws,CharSequence data,boolean last){
        partial.append(data);
        if(last){
            String frame=partial.toString();
            if(frame.contains("\"eventId\"")){
                String timestamp=frame.split("\"serverTimeUtc\":\"")[1].split("\"")[0];
                maxLatencyMs.accumulate(java.time.Duration.between(java.time.Instant.parse(timestamp),java.time.Instant.now()).toMillis());
                if(frame.contains("ATTEMPT_PROGRESS_UPDATED"))progressHints.incrementAndGet();
            }
            replies.add(frame);partial.setLength(0);
        }
        if(!pauseReads)ws.request(1);return null;
    }
    public CompletionStage<?> onClose(WebSocket ws,int code,String reason){replies.add("CLOSED");return null;}
    public void onError(WebSocket ws,Throwable e){replies.add("CLOSED");}
    void expect(String value)throws Exception{
        String reply=replies.poll(22,TimeUnit.SECONDS);
        AcceptAuth.require(reply!=null && reply.contains(value),"WS expected "+value+" received "+reply);
    }
    void awaitTypes(long attempt,Map<String,Integer> counts)throws Exception{
        var remaining=new HashMap<>(counts);
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(45);
        while(!remaining.isEmpty()){
            var msg=replies.poll(Math.max(0,until-System.nanoTime()),TimeUnit.NANOSECONDS);
            AcceptAuth.require(msg!=null,"WS missing "+remaining);
            AcceptAuth.require(msg.contains("\"attemptId\":"+attempt+","),"WS attempt scope: "+msg);
            for(var kind:List.copyOf(remaining.keySet())){
                if(msg.contains("\"type\":\""+kind+"\"") && remaining.merge(kind,-1,Integer::sum)==0)remaining.remove(kind);
            }
        }
    }
    void quietBusiness()throws Exception{
        long until=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(550);
        while(System.nanoTime()<until){
            var msg=replies.poll(until-System.nanoTime(),TimeUnit.NANOSECONDS);
            if(msg==null)return;
            AcceptAuth.require(msg.contains("ATTEMPT_PROGRESS_UPDATED"),"unexpected business hint: "+msg);
        }
    }
    void command(String type,long exam,String expected)throws Exception{
        socket.sendText("{\"version\":1,\"requestId\":\"a\",\"type\":\""+type+"\""+(exam==0?"":",\"examId\":"+exam)+"}",true).join();expect(expected);
    }
    public void close(){if(!socket.isInputClosed() && !socket.isOutputClosed())socket.sendClose(1000,"done").exceptionally(e->null).join();}
    interface Mutation { void run()throws Exception; }
    static void whileDeliveryQueued(java.nio.file.Path marker,long exam,Mutation mutation)throws Exception{
        var ready=java.nio.file.Path.of(marker+".full");
        java.nio.file.Files.writeString(marker,"hold:"+exam);
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(6);
        while(!java.nio.file.Files.exists(ready)){
            AcceptAuth.require(System.nanoTime()<until,"queued hint barrier");Thread.sleep(25);
        }
        try{mutation.run();}finally{java.nio.file.Files.deleteIfExists(ready);}
    }
    static void run(Connection c,AcceptAuth teacher,AcceptAuth student)throws Exception{
        for(String site:new String[]{null,"null","https://other.invalid"}){
            try(var probe=new VerifyDashboardSocket(teacher,site)){throw new AssertionError("origin accepted");}
            catch(CompletionException e){AcceptAuth.require(e.getCause() instanceof WebSocketHandshakeException h && h.getResponse().statusCode()==403,"origin rejected");}
        }
        for(var client:List.of(new AcceptAuth(),VerifyRoles.login("admin@attempt.invalid"),student)){
            try(var probe=new VerifyDashboardSocket(client,origin)){probe.expect("CLOSED");}
        }
        try(var st=c.createStatement()){
            st.executeUpdate("INSERT INTO exams(id,subject_id,created_by,title,duration_minutes,max_attempts,pass_percentage) VALUES(8501,1,2,'WS-A',20,1,50),(8502,1,1,'WS-B',20,1,50)");
            st.executeUpdate("INSERT INTO user_roles(user_id,role_id,assigned_at) VALUES(1,2,UTC_TIMESTAMP())");
        }
        var peer=VerifyRoles.login("admin@attempt.invalid");
        try(var one=new VerifyDashboardSocket(teacher,origin);var two=new VerifyDashboardSocket(peer,origin)){
            one.expect("CONNECTED");two.expect("CONNECTED");
            one.command("SUBSCRIBE",8501,"SUBSCRIBED");two.command("SUBSCRIBE",8502,"SUBSCRIBED");
            one.command("SUBSCRIBE",8502,"ACCESS_DENIED");
            var marker=java.nio.file.Path.of(System.getenv("WS_FIXTURE_MARKER"));
            java.nio.file.Files.writeString(marker,"8501");one.expect("EXAM_UPDATED");
            java.nio.file.Files.writeString(marker,"8502");two.expect("8502");
            whileDeliveryQueued(marker,8501,()->one.command("SUBSCRIBE",1,"SUBSCRIBED"));
            java.nio.file.Files.writeString(marker,"8501");Thread.sleep(350);
            one.command("PING",0,"PONG");two.command("PING",0,"PONG");
            whileDeliveryQueued(marker,1,()->{
                try(var st=c.createStatement()){st.executeUpdate("UPDATE exams SET created_by=1 WHERE id=1");}
            });
            one.expect("CLOSED");
        }finally{
            try(var st=c.createStatement()){
                st.executeUpdate("UPDATE exams SET created_by=2 WHERE id=1");
                st.executeUpdate("DELETE FROM exams WHERE id IN (8501,8502)");
                st.executeUpdate("DELETE FROM user_roles WHERE user_id=1 AND role_id=2");
            }
        }
        for(String mutation:List.of("UPDATE users SET status='LOCKED' WHERE id=2",
                "UPDATE login_sessions SET created_at=created_at-INTERVAL 1 DAY,expires_at=UTC_TIMESTAMP(3)-INTERVAL 1 SECOND WHERE user_id=2",
                "UPDATE login_sessions SET revoked_at=UTC_TIMESTAMP(3) WHERE user_id=2",
                "DELETE FROM user_roles WHERE user_id=2 AND role_id=2")){
            var login=VerifyRoles.login("teacher@attempt.invalid");
            try(var probe=new VerifyDashboardSocket(login,origin);var st=c.createStatement()){
                probe.expect("CONNECTED");st.executeUpdate(mutation);probe.command("PING",0,"CLOSED");
            }finally{
                try(var st=c.createStatement()){
                    st.executeUpdate("UPDATE users SET status='ACTIVE' WHERE id=2");
                    if(mutation.startsWith("DELETE"))st.executeUpdate("INSERT INTO user_roles(user_id,role_id,assigned_at) VALUES(2,2,UTC_TIMESTAMP())");
                }
            }
        }
        teacher=VerifyRoles.login("teacher@attempt.invalid");
        try(var probe=new VerifyDashboardSocket(teacher,origin)){
            probe.expect("CONNECTED");
            for(String text:List.of("{\"type\":\"CONNECTED\",\"version\":1,\"requestId\":\"x\"}",
                    "{\"type\":\"PING\",\"version\":2,\"requestId\":\"x\"}",
                    "{\"type\":\"PING\",\"version\":1,\"requestId\":\"x\",\"role\":\"TEACHER\"}")){
                probe.socket.sendText(text,true).join();probe.expect("INVALID_COMMAND");
            }
            probe.socket.sendText("x".repeat(1500),true).join();probe.expect("CLOSED");
        }
        try(var probe=new VerifyDashboardSocket(teacher,origin)){
            probe.expect("CONNECTED");
            for(int i=0;i<60;i++)probe.command("PING",0,"PONG");
            probe.command("PING",0,"CLOSED");
        }
        try(var one=new VerifyDashboardSocket(teacher,origin);var two=new VerifyDashboardSocket(teacher,origin)){
            one.expect("CONNECTED");two.expect("CONNECTED");
            one.command("SUBSCRIBE",1,"SUBSCRIBED");two.command("SUBSCRIBE",1,"SUBSCRIBED");
            one.command("SUBSCRIBE",900000,"ACCESS_DENIED");one.command("UNSUBSCRIBE",1,"UNSUBSCRIBED");
            one.command("PING",0,"PONG");one.command("CHANGE_SCORE",1,"INVALID_COMMAND");
            one.socket.sendText("{",true).join();one.expect("INVALID_COMMAND");
            var tabs=new ArrayList<VerifyDashboardSocket>();
            try{
                for(int i=0;i<6;i++){var tab=new VerifyDashboardSocket(teacher,origin);tabs.add(tab);tab.expect("CONNECTED");}
                try(var overflow=new VerifyDashboardSocket(teacher,origin)){overflow.expect("CLOSED");}
                var tasks=tabs.stream().map(tab->CompletableFuture.runAsync(()->{
                    try{tab.command("SUBSCRIBE",1,"SUBSCRIBED");tab.command("UNSUBSCRIBE",1,"UNSUBSCRIBED");}
                    catch(Exception e){throw new CompletionException(e);}
                })).toArray(CompletableFuture[]::new);
                CompletableFuture.allOf(tasks).join();
            }finally{tabs.forEach(VerifyDashboardSocket::close);}
            for(int i=0;i<16;i++){
                try(var tab=new VerifyDashboardSocket(teacher,origin)){tab.expect("CONNECTED");}
            }
            two.command("PING",0,"PONG");
            try(var slow=new VerifyDashboardSocket(teacher,origin)){
                slow.expect("CONNECTED");slow.pauseReads=true;slow.command("SUBSCRIBE",1,"SUBSCRIBED");
                var marker=java.nio.file.Path.of(System.getenv("WS_FIXTURE_MARKER"));
                for(int i=0;i<4;i++){
                    java.nio.file.Files.writeString(marker,"1");two.expect("EXAM_UPDATED");
                }
            }
            String csrf=AcceptAuth.csrf(teacher.send("teacher/account",null).body());
            teacher.send("logout","csrf="+csrf);one.expect("CLOSED");two.expect("CLOSED");
        }
        // Use the local JDK attach channel of this test JVM's Tomcat, never an HTTP administration endpoint.
        var vm=com.sun.tools.attach.VirtualMachine.attach(System.getenv("WS_FIXTURE_TOMCAT_PID"));
        String address;
        try{address=vm.startLocalManagementAgent();}finally{vm.detach();}
        try(var jmx=javax.management.remote.JMXConnectorFactory.connect(new javax.management.remote.JMXServiceURL(address))){
            var server=jmx.getMBeanServerConnection();
            var app=server.queryNames(new javax.management.ObjectName("Catalina:j2eeType=WebModule,*"),null).stream()
                .filter(n->n.getKeyProperty("name").endsWith("/online-exam")).findFirst().orElseThrow();
            String ids=java.nio.file.Files.readString(java.nio.file.Path.of(System.getenv("WS_FIXTURE_MARKER")+".threads"));
            long[] old=Arrays.stream(ids.replace("[","").replace("]","").split(",")).map(String::strip).mapToLong(Long::parseLong).toArray();
            server.invoke(app,"reload",new Object[0],new String[0]);
            var threads=java.lang.management.ManagementFactory.newPlatformMXBeanProxy(server,"java.lang:type=Threading",java.lang.management.ThreadMXBean.class);
            AcceptAuth.require(Arrays.stream(threads.getThreadInfo(old)).allMatch(Objects::isNull),"old executor threads stopped after webapp reload");
            try(var fresh=new VerifyDashboardSocket(VerifyRoles.login("teacher@attempt.invalid"),origin)){fresh.expect("CONNECTED");}
        }
        System.out.println("PASS native dashboard WebSocket authentication, origin, two tabs, commands and passive logout cleanup");
    }
}
