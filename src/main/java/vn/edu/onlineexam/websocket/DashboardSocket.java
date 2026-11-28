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
    private final JdbcUnitOfWork jdbc=new JdbcUnitOfWork(()->ConnectionFactory.fromEnvironment().open());
    private final DashboardDao dao=new DashboardDao();
    private Session ws;
    private HttpSession http;
    private String ref;
    private DashboardSockets registry;
    long owner;
    private volatile long exam;
    private long window;
    private int messages;
    private final Instant connectedAt=Instant.now();
    private Instant lastActivity=connectedAt;
    private boolean closed,sending;
    private final ArrayDeque<String> queue=new ArrayDeque<>();

    @OnOpen public synchronized void open(Session session,EndpointConfig cfg){
        ws=session;
        ws.setMaxIdleTimeout(120000);
        ws.setMaxTextMessageBufferSize(1024);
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
            var actor=auth.current(ref,false);
            if(actor==null || actor.id()!=owner || !actor.roles().contains("TEACHER") || (exam!=0 && !owns(exam)))throw new IllegalStateException();
            return true;
        }catch(SQLException|RuntimeException e){disconnect();return false;}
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
                    exam=cmd.examId();reply("SUBSCRIBED",cmd.requestId(),exam);
                }
                case "UNSUBSCRIBE" -> {
                    if(exam!=cmd.examId()){error("NOT_SUBSCRIBED",cmd.requestId());return;}
                    exam=0;reply("UNSUBSCRIBED",cmd.requestId(),cmd.examId());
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
    boolean subscribedTo(long id){return id>0 && exam==id;}
    synchronized void deliver(DashboardSockets.Change change){
        if(exam==0 || exam!=change.examId() || !revalidate())return;
        enqueue("{\"version\":1,\"type\":\""+change.kind()+"\",\"eventId\":\""+change.eventId()+"\",\"examId\":"+exam
                +",\"attemptId\":"+change.attemptId()+",\"serverTimeUtc\":\""+Instant.now()+"\"}");
    }
    private void enqueue(String data){
        if(closed)return;
        if(queue.size()>=16){disconnect();return;}
        queue.add(data);if(!sending)next();
    }
    private synchronized void next(){
        if(closed || queue.isEmpty()){sending=false;return;}
        sending=true;
        ws.getAsyncRemote().sendText(queue.remove(),result->{if(result.isOK())next();else disconnect();});
    }
    synchronized void disconnect(){
        if(closed)return;
        cleanup();
        try{if(ws!=null && ws.isOpen())ws.close(new CloseReason(CloseReason.CloseCodes.VIOLATED_POLICY,"Connection ended"));}catch(IOException|RuntimeException ignored){}
    }
    private void cleanup(){closed=true;queue.clear();exam=0;if(registry!=null)registry.remove(this);}
    @OnClose public synchronized void close(Session ignored,CloseReason reason){cleanup();}
    @OnError public void failed(Session ignored,Throwable error){disconnect();}
}
