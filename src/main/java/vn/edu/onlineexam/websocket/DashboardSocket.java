package vn.edu.onlineexam.websocket;

import jakarta.servlet.http.HttpSession;
import jakarta.websocket.*;
import jakarta.websocket.server.*;
import java.io.IOException;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import vn.edu.onlineexam.dao.DashboardDao;
import vn.edu.onlineexam.service.*;
import vn.edu.onlineexam.util.ConnectionFactory;

@ServerEndpoint(value="/ws/teacher/proctoring/dashboard",configurator=DashboardSocket.Handshake.class)
public final class DashboardSocket {
    public static final class Handshake extends ServerEndpointConfig.Configurator {
        public boolean checkOrigin(String origin){
            String trusted=System.getenv("ONLINE_EXAM_WS_ORIGINS");
            if(origin==null || origin.equals("null") || !origin.matches("https?://[^/\\s?#@*]+"))return false;
            return trusted!=null && Arrays.stream(trusted.split(",")).map(String::strip).anyMatch(origin::equals);
        }
        public void modifyHandshake(ServerEndpointConfig cfg,HandshakeRequest req,HandshakeResponse res){
            if(req.getHttpSession()!=null)cfg.getUserProperties().put("http",req.getHttpSession());
        }
    }
    private final AuthenticationService auth=AuthenticationService.configured();
    private final JdbcUnitOfWork jdbc=new JdbcUnitOfWork(ConnectionFactory.lazyFromEnvironment());
    private final DashboardDao dao=new DashboardDao();
    private Session ws;
    private HttpSession http;
    private String ref;
    private DashboardSockets registry;
    long owner;
    record Subscription(long exam){}
    private volatile Subscription subscription=new Subscription(0);
    Subscription subscription(){return subscription;}
    private volatile boolean overflow;
    synchronized void revokeSession(Set<String> refs) {
        if (ref != null && refs.contains(ref)) disconnect();
    }
    void overflow(){overflow=true;}
    void recoverOverflow(){
        if(overflow){
            System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,"Closing dashboard socket for snapshot resync");
            disconnect(CloseReason.CloseCodes.TRY_AGAIN_LATER,"Reload dashboard snapshot");
        }
    }
    private long window;
    private int messages;
    private final Instant connectedAt=Instant.now();
    private Instant lastActivity=connectedAt;
    private long lastRevalidatedNanos;
    private boolean closed,sending;
    private record Frame(Subscription subscription,DashboardSockets.Kind kind,String data){}
    private final ArrayDeque<Frame> queue=new ArrayDeque<>();

    @OnOpen public synchronized void open(Session session,EndpointConfig cfg){
        ws=session;
        ws.setMaxIdleTimeout(120000);
        ws.setMaxTextMessageBufferSize(1024);
        ws.setMaxBinaryMessageBufferSize(1024);
        ws.getAsyncRemote().setSendTimeout(3000);
        try{
            http=(HttpSession)cfg.getUserProperties().get("http");
            if(http==null || !ws.getRequestParameterMap().isEmpty()){disconnect();return;}
            ref=(String)http.getAttribute("sessionRef");
            var actor=ref==null?null:auth.current(ref,false);
            if(actor==null || !actor.roles().contains("TEACHER")){disconnect();return;}
            owner=actor.id();
            registry=(DashboardSockets)http.getServletContext().getAttribute(DashboardSockets.KEY);
            if(!registry.add(this)){disconnect();return;}
            reply("CONNECTED",null,0);
        }catch(SQLException|RuntimeException e){disconnect();}
    }
    private boolean owns(long id)throws SQLException{return jdbc.read(c->dao.owns(c,owner,id));}
    synchronized boolean revalidate(){
        if(closed)return false;
        try{
            if(!ref.equals(http.getAttribute("sessionRef")))throw new IllegalStateException();
            long exam=subscription.exam();
            if(!jdbc.read(c->dao.authorized(c,ref,owner,exam)))throw new IllegalStateException();
            lastRevalidatedNanos=System.nanoTime();
            return true;
        }catch(SQLException|RuntimeException e){disconnect();return false;}
    }
    @OnMessage(maxMessageSize=1024) public synchronized void binary(byte[] ignored){
        disconnect(CloseReason.CloseCodes.CANNOT_ACCEPT,"Text JSON only");
    }
    @OnMessage(maxMessageSize=1024) public synchronized void message(String text){
        long now=System.nanoTime();
        if(messages==0 || now-window>=60_000_000_000L){window=now;messages=0;}
        if(++messages>60){disconnect();return;}
        if(!revalidate())return;
        lastActivity=Instant.now();
        try{
            Command cmd=Command.parse(text);
            switch(cmd.type()){
                case "PING" -> reply("PONG",cmd.requestId(),0);
                case "SUBSCRIBE" -> {
                    if(!owns(cmd.examId())){error("ACCESS_DENIED",cmd.requestId());return;}
                    subscription=new Subscription(cmd.examId());reply("SUBSCRIBED",cmd.requestId(),cmd.examId());
                }
                case "UNSUBSCRIBE" -> {
                    if(subscription.exam()!=cmd.examId()){error("NOT_SUBSCRIBED",cmd.requestId());return;}
                    subscription=new Subscription(0);reply("UNSUBSCRIBED",cmd.requestId(),cmd.examId());
                }
            }
        }catch(IOException e){error("INVALID_COMMAND",null);}
        catch(SQLException|RuntimeException e){disconnect();}
    }
    private void error(String code,String id){enqueue("{\"version\":1,\"type\":\"ERROR\",\"code\":\""+code+"\""+request(id)+"}");}
    private static String request(String id){return id==null?"":",\"requestId\":\""+id+"\"";}
    private void reply(String type,String id,long examId){
        enqueue("{\"version\":1,\"type\":\""+type+"\""+request(id)+(examId==0?"":",\"examId\":"+examId)+",\"serverTimeUtc\":\""+Instant.now()+"\"}");
    }
    boolean subscribedTo(long id){return id>0 && subscription.exam()==id;}
    synchronized void deliver(DashboardSockets.Change change,Subscription expected){
        if(subscription!=expected || closed)return;
        enqueue(expected,change.kind(),formatChange(change));
    }
    synchronized void deliverBatch(List<DashboardSockets.Change> changes,Subscription expected){
        if(subscription!=expected || closed || changes.isEmpty())return;
        if(!revalidate())return;
        for(var change:changes){
            if(closed || subscription!=expected)return;
            enqueue(expected,change.kind(),formatChange(change),false);
        }
    }
    private static String formatChange(DashboardSockets.Change change){
        return "{\"version\":1,\"type\":\""+change.kind()+"\",\"eventId\":\""+change.eventId()+"\",\"examId\":"+change.examId()
                +",\"attemptId\":"+change.attemptId()+",\"serverTimeUtc\":\""+change.observedAt()+"\"}";
    }
    private void enqueue(String data){enqueue(null,null,data,false);}
    private void enqueue(Subscription expected,DashboardSockets.Kind kind,String data){enqueue(expected,kind,data,true);}
    private void enqueue(Subscription expected,DashboardSockets.Kind kind,String data,boolean requireCheck){
        if(closed)return;
        // Under heavy single-exam fan-out, coalesce redundant queued progress/heartbeat frames
        // when the socket already has >= 16 frames queued and a matching hint is waiting.
        if(expected!=null && queue.size()>=16 && (kind==DashboardSockets.Kind.ATTEMPT_PROGRESS_UPDATED || kind==DashboardSockets.Kind.HEARTBEAT_UPDATED)){
            for(var f:queue){
                if(f.subscription()==expected && f.kind()==kind)return;
            }
        }
        if(queue.size()>=128){disconnect(CloseReason.CloseCodes.TRY_AGAIN_LATER,"Reload dashboard snapshot");return;}
        queue.add(new Frame(expected,kind,data));if(!sending)next(requireCheck);
    }
    private synchronized void next(boolean freshBurst){
        while(!queue.isEmpty() && queue.peek().subscription()!=null && queue.peek().subscription()!=subscription)queue.remove();
        if(closed || queue.isEmpty()){sending=false;return;}
        if(queue.peek().subscription()!=null){
            boolean needCheck=freshBurst || (System.nanoTime()-lastRevalidatedNanos>=1_000_000_000L);
            if(needCheck && !revalidate())return;
        }
        sending=true;
        try{
            ws.getAsyncRemote().sendText(queue.remove().data(),result->{if(result.isOK())next(false);else disconnect();});
        }catch(RuntimeException failed){disconnect();}
    }
    void disconnect(){disconnect(CloseReason.CloseCodes.VIOLATED_POLICY,"Connection ended");}
    private synchronized void disconnect(CloseReason.CloseCode code,String reason){
        if(closed)return;
        cleanup();
        try{if(ws!=null && ws.isOpen())ws.close(new CloseReason(code,reason));}catch(IOException|RuntimeException ignored){}
    }
    private void cleanup(){closed=true;queue.clear();subscription=new Subscription(0);if(registry!=null)registry.remove(this);}
    @OnClose public synchronized void close(Session ignored,CloseReason reason){cleanup();}
    @OnError public void failed(Session ignored,Throwable error){disconnect();}
}
