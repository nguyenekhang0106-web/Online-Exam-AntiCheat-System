package vn.edu.onlineexam.websocket;

import jakarta.servlet.http.HttpSession;
import jakarta.websocket.*;
import jakarta.websocket.server.*;
import java.io.IOException;
import java.sql.SQLException;
import java.util.*;
import com.fasterxml.jackson.core.*;
import vn.edu.onlineexam.service.JdbcUnitOfWork;
import vn.edu.onlineexam.util.ConnectionFactory;

@ServerEndpoint(value="/ws/live/{role}/{exam}/{attempt}",configurator=DashboardSocket.Handshake.class)
public final class LiveCameraSocket {
    private static final Map<Long,LiveCameraSocket> students=new HashMap<>();
    private static final Set<LiveCameraSocket> viewers=new HashSet<>();
    private final JdbcUnitOfWork jdbc=new JdbcUnitOfWork(ConnectionFactory.lazyFromEnvironment());
    private HttpSession http;
    private Session ws;
    private String ref,role,viewTicket;
    private long attempt,exam,user;
    private volatile LiveCameraSocket peer;
    private int messages;
    private long window;
    private volatile long lastMessage=System.nanoTime();
    private volatile boolean offered;
    private boolean answered;
    private static final JsonFactory JSON=new JsonFactory();

    private static boolean validSignal(String frame)throws IOException{
        int split=frame.indexOf(' ');
        if(split<1)return false;
        String type=frame.substring(0,split);
        try(var json=JSON.createParser(frame.substring(split+1))){
            if(type.equals("ICE")){
                if(json.nextToken()!=JsonToken.START_OBJECT || frame.length()>2048)return false;
                var keys=new HashSet<String>();
                while(json.nextToken()==JsonToken.FIELD_NAME){
                    String key=json.currentName();
                    var token=json.nextToken();
                    if(!keys.add(key))return false;
                    switch(key){
                        case "candidate" -> {if(token!=JsonToken.VALUE_STRING || !json.getText().startsWith("candidate:"))return false;}
                        case "sdpMid","usernameFragment" -> {if(token!=JsonToken.VALUE_NULL && token!=JsonToken.VALUE_STRING)return false;}
                        case "sdpMLineIndex" -> {if(token!=JsonToken.VALUE_NUMBER_INT || json.getIntValue()!=0)return false;}
                        default -> {return false;}
                    }
                }
                return keys.contains("candidate") && json.currentToken()==JsonToken.END_OBJECT && json.nextToken()==null;
            }
            if(!Set.of("OFFER","ANSWER").contains(type) || json.nextToken()!=JsonToken.VALUE_STRING)return false;
            var lines=json.getText().lines().toList();
            var media=lines.stream().filter(l->l.startsWith("m=")).toList();
            return json.nextToken()==null && media.size()==1 && media.getFirst().startsWith("m=video ")
                && lines.contains(type.equals("OFFER")?"a=recvonly":"a=sendonly");
        }
    }

    // Coturn's REST credentials are issued only for an authorized, paired viewer.
    private static String turnConfig(long user) throws java.security.GeneralSecurityException {
        String host = System.getenv("ONLINE_EXAM_TURN_HOST");
        if (host == null || host.isBlank()) return null;
        String secret = System.getenv("ONLINE_EXAM_TURN_SECRET");
        if (!host.matches("[A-Za-z0-9.-]{1,253}") || secret == null || secret.length() < 32)
            throw new IllegalStateException("TURN_CONFIG_INVALID");
        long expires = java.time.Instant.now().getEpochSecond() + 1800;
        String username = expires + ":" + user;
        var mac = javax.crypto.Mac.getInstance("HmacSHA1");
        var utf8 = java.nio.charset.StandardCharsets.UTF_8;
        mac.init(new javax.crypto.spec.SecretKeySpec(secret.getBytes(utf8), "HmacSHA1"));
        String password = Base64.getEncoder().encodeToString(mac.doFinal(username.getBytes(utf8)));
        return """
            CONFIG [{"urls":"stun:%1$s:3478"},{"urls":["turn:%1$s:3478?transport=udp","turn:%1$s:3478?transport=tcp"],"username":"%2$s","credential":"%3$s"}]"""
            .formatted(host, username, password).stripLeading();
    }

    private long authorized() throws SQLException {
        if(ref==null || !ref.equals(http.getAttribute("sessionRef")))return 0;
        String scope=teacher() ? " AND e.created_by=l.user_id AND e.id=?" : """
             AND a.student_id=l.user_id AND EXISTS(SELECT 1 FROM attempt_sessions t
               WHERE t.attempt_id=a.id AND t.closed_at IS NULL
               AND t.session_token_hash=SHA2(CONCAT(a.id,':',l.session_hash),256))
             AND ((COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.warning_modes.CONCURRENT_TAB_DETECTED'),'OFF')='OFF'
               AND COALESCE(JSON_VALUE(e.policy_snapshot_json,'$.warning_modes.CONCURRENT_SESSION_DETECTED'),'OFF')='OFF')
               OR (a.client_owner_ref=l.session_hash AND a.client_lease_until>UTC_TIMESTAMP(3)
                   AND SHA2(CONCAT('view:',a.client_owner_hash),256)=?))
             """;
        return jdbc.read(c->{
            try(var p=c.prepareStatement("""
                SELECT l.user_id FROM exam_attempts a JOIN exams e ON e.id=a.exam_id
                JOIN login_sessions l ON l.session_hash=? JOIN users u ON u.id=l.user_id
                JOIN user_roles ur ON ur.user_id=u.id JOIN roles r ON r.id=ur.role_id
                WHERE a.id=? AND a.status='IN_PROGRESS' AND a.deadline_at>UTC_TIMESTAMP(3)
                AND JSON_VALUE(e.policy_snapshot_json,'$.webcam.live')='1'
                AND JSON_VALUE(e.policy_snapshot_json,'$.webcam.mode') IN ('OPTIONAL','REQUIRED')
                AND r.role_code=? AND u.status='ACTIVE' AND l.revoked_at IS NULL
                AND l.expires_at>UTC_TIMESTAMP(3) AND l.last_seen_at>UTC_TIMESTAMP(3)-INTERVAL 30 MINUTE
                """+scope)){
                p.setString(1,ref);p.setLong(2,attempt);p.setString(3,role);
                if(teacher())p.setLong(4,exam);
                else p.setString(4,viewTicket);
                try(var rows=p.executeQuery()){return rows.next()?rows.getLong(1):0L;}
            }
        });
    }
    private boolean teacher(){return "TEACHER".equals(role);}
    @OnOpen public void open(Session socket,EndpointConfig config,@PathParam("role") String side,
                              @PathParam("exam") long examId,@PathParam("attempt") long attemptId){
        ws=socket;attempt=attemptId;exam=examId;role=side;
        ws.setMaxIdleTimeout(18000);ws.setMaxTextMessageBufferSize(16384);
        try{
            if(!Set.of("TEACHER","STUDENT").contains(role) || attempt<=0 || (teacher()?exam<=0:exam!=0)
                    )throw new SecurityException();
            String query=ws.getQueryString();
            if(query!=null && !query.isEmpty()){
                if(teacher() || !query.matches("view=[0-9a-f]{64}"))throw new SecurityException();
                viewTicket=query.substring(5);
            }
            http=(HttpSession)config.getUserProperties().get("http");
            ref=(String)http.getAttribute("sessionRef");
            user=authorized();
            if(user==0)throw new SecurityException();
            String ice=System.getenv("ONLINE_EXAM_RTC_ICE_SERVERS");
            send("CONFIG "+(ice==null || ice.isBlank()?"[]":ice));
            synchronized(students){
                if(teacher()){
                    if(viewers.stream().filter(v->v.user==user).count()>=4)
                        throw new IllegalStateException("QUOTA_EXCEEDED");
                    var available=students.get(attempt);
                    if(available==null)throw new IllegalStateException("CAMERA_UNAVAILABLE");
                    if(available.peer!=null)throw new IllegalStateException("STREAM_BUSY");
                    viewers.add(this);peer=available;available.peer=this;
                }else if(students.putIfAbsent(attempt,this)!=null)throw new IllegalStateException("STREAM_BUSY");
            }
            if(teacher()){
                if(peer.authorized()!=peer.user)throw new SecurityException("CAMERA_UNAVAILABLE");
                var sender = peer;
                String viewerConfig = turnConfig(user);
                if (viewerConfig != null) {
                    sender.send(turnConfig(sender.user));
                    send(viewerConfig);
                }
                send("START");
            }
        }catch(Exception denied){
            diagnose("open",denied);
            String reason=denied instanceof IllegalStateException && denied.getMessage()!=null
                    ? denied.getMessage()
                    : (denied instanceof SecurityException && denied.getMessage()!=null ? denied.getMessage() : "UNAUTHORIZED");
            end(reason);
        }
    }
    private synchronized void send(String data)throws IOException{ws.getBasicRemote().sendText(data);}
    @OnMessage(maxMessageSize=16384) public void message(String data){
        try{
            long now=System.nanoTime();
            if(now-window>60_000_000_000L){window=now;messages=0;}
            if(++messages>160 || user==0 || authorized()!=user)throw new SecurityException();
            lastMessage=now;
            var target=peer;
            if(target!=null && target.authorized()!=target.user)throw new SecurityException();
            if("PING".equals(data)){send("PONG");return;}
            if(target==null || !validSignal(data))throw new SecurityException();
            if(data.startsWith("OFFER ") && teacher() && !offered){offered=true;}
            else if(data.startsWith("ANSWER ") && !teacher() && !answered && target.offered){answered=true;}
            else if(!data.startsWith("ICE ") || data.length()>2048)throw new SecurityException();
            target.send(data);
        }catch(Exception failure){diagnose("signal",failure);end();}
    }
    private void diagnose(String step,Exception failure){
        if("1".equals(System.getenv("LIVE_CAMERA_TEST")))
            System.getLogger(getClass().getName()).log(System.Logger.Level.INFO,
                "Scratch live "+step+" "+role+" "+failure.getClass().getSimpleName()+" at "+failure.getStackTrace()[0]
                    +(failure instanceof SQLException sql?" SQLState="+sql.getSQLState()+" vendor="+sql.getErrorCode():""));
    }
    @OnMessage(maxMessageSize=1024) public void binary(byte[] ignored){end();}
    @OnError public void error(Throwable ignored){end();}
    @OnClose public void closed(){end();}
    static void inspectPairs(){
        List<LiveCameraSocket> snapshot;
        synchronized(students){snapshot=List.copyOf(viewers);}
        for(var viewer:snapshot){
            var sender=viewer.peer;
            if(sender==null)continue;
            try{
                long cutoff=System.nanoTime()-18_000_000_000L;
                if(viewer.lastMessage<cutoff || sender.lastMessage<cutoff
                        || viewer.authorized()!=viewer.user || sender.authorized()!=sender.user)viewer.end();
            }catch(SQLException|RuntimeException denied){viewer.end();}
        }
    }
    public static void revokeSessions(Set<String> refs) {
        List<LiveCameraSocket> snapshot;
        synchronized (students) {
            snapshot = new ArrayList<>(students.values());
            snapshot.addAll(viewers);
        }
        snapshot.stream().filter(socket -> socket.ref != null && refs.contains(socket.ref)).forEach(LiveCameraSocket::end);
    }
    static void shutdown(){
        List<LiveCameraSocket> snapshot;
        synchronized(students){snapshot=List.copyOf(students.values());}
        snapshot.forEach(LiveCameraSocket::end);
    }
    private void end(){end("Live camera ended");}
    private void end(String reason){
        LiveCameraSocket other;
        synchronized(students){
            other=peer;peer=null;
            students.remove(attempt,this);viewers.remove(this);
            if(other!=null){other.peer=null;students.remove(other.attempt,other);viewers.remove(other);}
        }
        close(reason);if(other!=null)other.close("Live camera ended");
    }
    private void close(String reason){
        try{if(ws!=null && ws.isOpen())ws.close(new CloseReason(CloseReason.CloseCodes.NORMAL_CLOSURE,reason));}
        catch(IOException|RuntimeException ignored){}
    }
}
