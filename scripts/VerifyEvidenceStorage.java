package vn.edu.onlineexam.service;

import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.lang.reflect.*;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.*;
import vn.edu.onlineexam.model.AuthUser;
import vn.edu.onlineexam.service.QuestionBankService.Access;
import vn.edu.onlineexam.util.ConnectionFactory;

public final class VerifyEvidenceStorage {
    private static final Map<String,byte[]> objects=new ConcurrentHashMap<>();
    private static final ThreadLocal<Integer> borrowed=ThreadLocal.withInitial(()->0);
    private static volatile boolean failPut,failDelete;
    private static ConnectionFactory factory;
    private static long attempt;
    private static Access student,teacher;

    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static void sql(Connection c,String query,Object... args)throws SQLException{
        try(var p=c.prepareStatement(query)){for(int i=0;i<args.length;i++)p.setObject(i+1,args[i]);p.executeUpdate();}
    }
    private static String scalar(Connection c,String query,Object... args)throws SQLException{
        try(var p=c.prepareStatement(query)){
            for(int i=0;i<args.length;i++)p.setObject(i+1,args[i]);
            try(var r=p.executeQuery()){check(r.next(),"fixture scalar");return r.getString(1);}
        }
    }
    private static Connection tracked(Connection raw,int fault){
        borrowed.set(borrowed.get()+1);
        return (Connection)Proxy.newProxyInstance(Connection.class.getClassLoader(),new Class<?>[]{Connection.class},(p,m,args)->{
            try{
                if(fault==1 && m.getName().equals("commit"))throw new SQLException("fixture rollback");
                Object value=m.invoke(raw,args);
                if(fault==2 && m.getName().equals("commit"))throw new SQLException("fixture lost commit reply");
                return value;
            }catch(InvocationTargetException error){throw error.getCause();}
            finally{if(m.getName().equals("close"))borrowed.set(borrowed.get()-1);}
        });
    }

    private static void transport(com.sun.net.httpserver.HttpExchange exchange)throws IOException{
        try(exchange){
            String path=exchange.getRequestURI().getPath();
            if(!path.matches("/fixture-bucket/evidence/dev/[0-9]+-[a-f0-9-]+\\.jpg")){
                exchange.sendResponseHeaders(403,-1);return;
            }
            String key=path.substring("/fixture-bucket/".length());
            switch(exchange.getRequestMethod()){
                case "PUT" -> {
                    byte[] bytes=exchange.getRequestBody().readAllBytes();
                    String checksum=Base64.getEncoder().encodeToString(HexFormat.of().parseHex(EvidenceFiles.sha256(bytes)));
                    if(!checksum.equals(exchange.getRequestHeaders().getFirst("x-amz-checksum-sha256"))){
                        System.out.println("S3 loopback received unexpected checksum (content encoding "+exchange.getRequestHeaders().getFirst("Content-Encoding")+")");
                        exchange.sendResponseHeaders(400,-1);
                        return;
                    }
                    objects.put(key,bytes);
                    if(failPut){exchange.sendResponseHeaders(500,-1);return;}
                    exchange.getResponseHeaders().set("x-amz-checksum-sha256",checksum);
                    exchange.sendResponseHeaders(200,-1);
                }
                case "GET" -> {
                    byte[] bytes=objects.get(key);
                    if(bytes==null){exchange.sendResponseHeaders(404,-1);return;}
                    exchange.getResponseHeaders().set("Content-Type","image/jpeg");
                    exchange.sendResponseHeaders(200,bytes.length);
                    exchange.getResponseBody().write(bytes);
                }
                case "DELETE" -> {
                    if(failDelete){exchange.sendResponseHeaders(503,-1);return;}
                    objects.remove(key);
                    exchange.sendResponseHeaders(204,-1);
                }
                default -> exchange.sendResponseHeaders(405,-1);
            }
        }
    }

    private static S3Client checkedClient(S3Client sdk){
        return (S3Client)Proxy.newProxyInstance(S3Client.class.getClassLoader(),new Class<?>[]{S3Client.class},(p,m,args)->{
            check(borrowed.get()==0,"JDBC connection is still borrowed during S3 "+m.getName());
            try{return m.invoke(sdk,args);}catch(InvocationTargetException error){throw error.getCause();}
        });
    }

    public static void main(String[] args)throws Exception{
        check(args.length==3 && args[0].equals("13371") && args[1].matches("role_test_[0-9a-f]{32}"),"scratch only");
        Path root=Path.of(args[2]).toRealPath();
        Path target=Path.of("target").toRealPath();
        check(root.startsWith(target) && root.getParent().equals(target),"scratch evidence root");
        String url="jdbc:mysql://127.0.0.1:"+args[0]+"/"+args[1];
        ConnectionFactory raw=()->DriverManager.getConnection(url,"root","");
        factory=()->tracked(raw.open(),0);
        try(var c=raw.open()){
            check(args[0].equals(scalar(c,"SELECT @@port")) && args[1].equals(c.getCatalog()),"test schema");
            for(long id:List.of(2L,3L)){
                String ref=EvidenceFiles.sha256(UUID.randomUUID().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                sql(c,"INSERT INTO login_sessions(user_id,session_hash,created_at,last_seen_at,expires_at) VALUES(?,?,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3),UTC_TIMESTAMP(3)+INTERVAL 1 HOUR)",id,ref);
                String role=id==2?"TEACHER":"STUDENT";
                var access=new Access(new AuthUser(id,Set.of(role)),role,ref);
                if(id==2)teacher=access;else student=access;
            }
            sql(c,"INSERT INTO exams(id,subject_id,created_by,title,status,duration_minutes,pass_percentage,policy_snapshot_json) VALUES(991,1,2,'Evidence storage fixture','PUBLISHED',30,50,JSON_OBJECT('webcam',JSON_OBJECT('mode','OPTIONAL','photo',1,'no_face',1)))");
            sql(c,"INSERT INTO exam_attempts(exam_id,student_id,attempt_no,started_at,deadline_at,status) VALUES(991,3,1,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3)+INTERVAL 30 MINUTE,'IN_PROGRESS')");
            attempt=Long.parseLong(scalar(c,"SELECT id FROM exam_attempts WHERE exam_id=991"));
        }
        var fixture=new ByteArrayOutputStream();
        ImageIO.write(new java.awt.image.BufferedImage(8,8,java.awt.image.BufferedImage.TYPE_INT_RGB),"jpeg",fixture);
        byte[] jpeg=fixture.toByteArray();
        var endpoint=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        endpoint.createContext("/",VerifyEvidenceStorage::transport);
        endpoint.start();
        var sdk=S3Client.builder().region(Region.AP_SOUTHEAST_1)
            .endpointOverride(URI.create("http://127.0.0.1:"+endpoint.getAddress().getPort()))
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("fixture","fixture")))
            .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).chunkedEncodingEnabled(false).build())
            .overrideConfiguration(o->o.retryPolicy(r->r.numRetries(0))).build();
        var remote=new EvidenceS3("fixture-bucket","dev",checkedClient(sdk),null);
        var jdbc=new JdbcUnitOfWork(factory);
        try(var service=new EvidenceService(jdbc,root,remote,"dev",true);var c=raw.open()){
            String first=event(c),second=event(c);
            try(var pool=Executors.newFixedThreadPool(2)){
                var job=pool.submit(()->upload(service,first,jpeg));
                check(upload(service,second,jpeg)+job.get()==1,"concurrent quota admits one");
            }
            String stored=key(c);
            long id=Long.parseLong(stored.substring("evidence/dev/".length(),stored.indexOf('-', "evidence/dev/".length())));
            service.upload(student,attempt,scalar(c,"SELECT client_event_id FROM proctoring_events WHERE id=?",id),jpeg);
            check(objects.size()==1,"retry has one object and one metadata row");
            byte[] read=service.read(teacher,attempt,id);
            check(Arrays.equals(read,objects.get(stored)) && ImageIO.read(new ByteArrayInputStream(read))!=null,"authorized image checksum and decode");
            byte[] clean=objects.get(stored);
            objects.put(stored,new byte[clean.length]);
            try{service.read(teacher,attempt,id);throw new AssertionError("checksum mismatch accepted");}catch(SQLException expected){}
            objects.put(stored,clean);
            try{service.read(student,attempt,id);throw new AssertionError("unauthorized read");}catch(SecurityException expected){}
            try{service.read(teacher,attempt+10000,id);throw new AssertionError("cross-attempt read");}catch(NoSuchElementException expected){}
            System.out.println("PASS SDK PUT/GET, checksum, authorized read, IDOR, duplicate and concurrent quota, no JDBC during network");

            expire(c,id);
            failDelete=true;
            service.sweep();
            check(objects.containsKey(stored) && "0".equals(scalar(c,"SELECT deleted_at IS NOT NULL FROM proctoring_evidence WHERE event_id=?",id)),"failed DELETE stays pending");
            failDelete=false;
            service.sweep();
            check(!objects.containsKey(stored) && "1".equals(scalar(c,"SELECT deleted_at IS NOT NULL FROM proctoring_evidence WHERE event_id=?",id)),"expired object deleted");
            System.out.println("PASS retryable S3 expiry deletion");
            for(int fault:List.of(1,2)){
                var opened=new AtomicInteger();
                var failJdbc=new JdbcUnitOfWork(()->tracked(raw.open(),opened.incrementAndGet()==2?fault:0));
                String event=event(c);
                try{
                    new EvidenceService(failJdbc,root,remote,"dev",true).upload(student,attempt,event,jpeg);
                    throw new AssertionError("commit fault not observed");
                }catch(SQLException expected){}
                check(objects.size()==fault-1 && (fault==1 || objects.containsKey(key(c))),"rollback vs lost commit reply");
            }
            System.out.println("PASS SQL rollback removes orphan and ambiguous committed row keeps object");

            expire(c,Long.parseLong(scalar(c,"SELECT MAX(v.id) FROM proctoring_evidence x JOIN proctoring_events v ON v.id=x.event_id WHERE v.attempt_id=?",attempt)));
            service.sweep();
            failPut=true;
            try{service.upload(student,attempt,event(c),jpeg);throw new AssertionError("missing PUT failure");}
            catch(SQLException expected){}
            failPut=false;
            Path journal=root.resolve("pending-s3-dev");
            try(var markers=Files.list(journal)){
                for(var marker:markers.toList())Files.setLastModifiedTime(marker,FileTime.from(Instant.now().minusSeconds(4000)));
            }
            service.sweep();
            check(objects.isEmpty(),"delayed reconciliation of ambiguous storage PUT");
            System.out.println("PASS timed-out/failed PUT recovery via durable marker");

            var local=new EvidenceService(jdbc,root);
            local.upload(student,attempt,event(c),jpeg);
            long localId=Long.parseLong(scalar(c,"SELECT MAX(v.id) FROM proctoring_evidence x JOIN proctoring_events v ON v.id=x.event_id WHERE v.attempt_id=?",attempt));
            String filename=key(c);
            check(Arrays.equals(local.read(teacher,attempt,localId),service.read(teacher,attempt,localId)),"legacy LOCAL read in S3 mode");
            check(EvidenceMigration.run(jdbc,new EvidenceFiles(root),null)==0 && key(c).equals(filename),"dry-run does not write");
            check(EvidenceMigration.run(jdbc,new EvidenceFiles(root),service)==0 && key(c).equals("evidence/dev/"+filename),"migration verifies and publishes");
            int count=objects.size();
            check(EvidenceMigration.run(jdbc,new EvidenceFiles(root),service)==0 && objects.size()==count,"migration rerun idempotent");
            Files.setLastModifiedTime(root.resolve(filename),FileTime.from(Instant.now().minusSeconds(4000)));
            service.sweep();
            check(Files.isRegularFile(root.resolve(filename)) && service.read(teacher,attempt,localId).length>0,"migration preserves source after sweep");
            System.out.println("PASS LOCAL plus migration dry-run, checksum, apply, rerun and retained source");

            sql(c,"UPDATE exam_attempts SET status='SUBMITTED',submitted_at=UTC_TIMESTAMP(3) WHERE id=?",attempt);
            sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(991,1,2,1)");
            sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) VALUES(991,3,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,2)");
            sql(c,"""
                UPDATE exams SET max_attempts=5,policy_snapshot_json=JSON_SET(policy_snapshot_json,
                  '$.warning_modes',JSON_OBJECT('NO_FACE','OFFICIAL'),
                  '$.enforcement',JSON_OBJECT('version',1,'enabled',1,'warning_limit',1,'penalty_points',1),
                  '$.webcam.no_seconds',1) WHERE id=991
                """);
            var attempts=new AttemptService(jdbc);
            var proctor=new ProctoringService(jdbc);
            for(boolean fail:List.of(false,true)){
                attempt=attempts.start(student,991,attempt,false);
                String event=UUID.randomUUID().toString();
                var receipt=proctor.receive(student,attempt,event,"NO_FACE",null,true);
                check(receipt.created() && receipt.forced(),"AI event forces submission before image storage");
                failPut=fail;
                try{
                    service.publishEventPhoto(student,attempt,event,jpeg,null,receipt);
                    check(!fail,"forced photo PUT should fail");
                }catch(SQLException expected){check(fail,"forced photo should publish");}
                finally{failPut=false;}
                check("1".equals(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE id=? AND status='FORCED_SUBMITTED' AND penalty_score=1 AND trigger_warning_id IS NOT NULL",attempt)),"storage outcome is independent of grading");
                check((fail?"0":"1").equals(scalar(c,"SELECT COUNT(*) FROM proctoring_events v JOIN proctoring_evidence x ON x.event_id=v.id WHERE v.attempt_id=?",attempt)),"forced evidence metadata outcome");
            }
            System.out.println("PASS AI forced submission, warning and penalty survive S3 failure");
        }finally{endpoint.stop(0);}
    }

    private static int upload(EvidenceService service,String key,byte[] jpeg)throws SQLException{
        try{service.upload(student,attempt,key,jpeg);return 1;}catch(ProctoringService.Limited expected){return 0;}
    }
    private static String event(Connection c)throws SQLException{
        String key=UUID.randomUUID().toString();
        sql(c,"INSERT INTO proctoring_events(attempt_id,client_event_id,event_code,severity,server_received_at,detail_json) VALUES(?,?,'NO_FACE','INFO',UTC_TIMESTAMP(3),JSON_OBJECT('source','BROWSER'))",attempt,key);
        return key;
    }
    private static String key(Connection c)throws SQLException{
        return scalar(c,"SELECT x.storage_key FROM proctoring_evidence x JOIN proctoring_events v ON v.id=x.event_id WHERE v.attempt_id=? AND x.deleted_at IS NULL ORDER BY x.id DESC LIMIT 1",attempt);
    }
    private static void expire(Connection c,long event)throws SQLException{
        sql(c,"UPDATE proctoring_evidence SET captured_at=UTC_TIMESTAMP(3)-INTERVAL 2 DAY,expires_at=UTC_TIMESTAMP(3)-INTERVAL 1 DAY WHERE event_id=?",event);
    }
}
