import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;
import vn.edu.onlineexam.util.ConnectionFactory;

/** Independent, synthetic fixtures on the dedicated loopback MySQL instance. */
class VerifyAttempts {
    static final String route="student/attempts";
    static long mediaCount(java.nio.file.Path directory)throws java.io.IOException {
        if (!java.nio.file.Files.exists(directory)) return 0;
        try(var files=java.nio.file.Files.list(directory)){return files.count();}
    }
    static long mediaCount(Connection c,String query,Object... args)throws SQLException {
        try(var q=c.prepareStatement(query)){
            for(int i=0;i<args.length;i++)q.setObject(i+1,args[i]);
            try(var rows=q.executeQuery()){rows.next();return rows.getLong(1);}
        }
    }
    static void verifyMediaLimits(AcceptAuth teacher,String token,byte[] png,Connection c,boolean s3)throws Exception {
        int imageLimit=5*1024*1024,audioLimit=20*1024*1024;
        var fixture=java.nio.file.Files.createTempFile("question-size-",".media");
        var image=java.nio.file.Files.createTempFile("question-size-",".png");
        try {
            // Insert one ancillary PNG chunk before IEND, with a valid checksum.
            try(var out=new java.io.DataOutputStream(java.nio.file.Files.newOutputStream(image))){
                int end=png.length-12;
                byte[] type={'p','a','D','d'},payload=new byte[8192];
                var crc=new java.util.zip.CRC32();crc.update(type);
                out.write(png,0,end);
                int chunk=imageLimit-png.length-12;
                out.writeInt(chunk);out.write(type);
                while(chunk>0){int n=Math.min(chunk,payload.length);out.write(payload,0,n);crc.update(payload,0,n);chunk-=n;}
                out.writeInt((int)crc.getValue());out.write(png,end,12);
            }
            try(var wave=new java.io.RandomAccessFile(fixture.toFile(),"rw")){
                int samples=audioLimit-44;
                wave.setLength(audioLimit);
                wave.write(java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    .put("RIFF".getBytes()).putInt(audioLimit-8).put("WAVEfmt ".getBytes()).putInt(16)
                    .putShort((short)1).putShort((short)1).putInt(8000).putInt(8000).putShort((short)1)
                    .putShort((short)8).put("data".getBytes()).putInt(samples).array());
            }
            var accepted=postMediaLimits(teacher,token,image,fixture);
            check(accepted.statusCode()==303,"files exactly 5/20 MiB accepted, HTTP "+accepted.statusCode());
            long version=mediaCount(c,"SELECT id FROM question_versions WHERE content='Media size limits'");
            check(mediaCount(c,"SELECT COUNT(*) FROM question_attachments WHERE question_version_id=? AND (size_bytes=? OR size_bytes=?)",version,imageLimit,audioLimit)==2,
                  "exact sizes persisted");
            long question=mediaCount(c,"SELECT question_id FROM question_versions WHERE id=?",version);
            long audio=mediaCount(c,"SELECT id FROM question_attachments WHERE question_version_id=? AND size_bytes=?",version,audioLimit);
            var range=mediaGet(teacher,"teacher/questions/media?id="+question+"&attachment="+audio,"bytes="+(audioLimit-1)+"-",s3);
            check(range.statusCode()==206 && range.body().length==1,"last byte of 20 MiB audio");
            java.nio.file.Files.write(image,new byte[1],java.nio.file.StandardOpenOption.APPEND);
            var badImage=postMediaLimits(teacher,token,image,null);
            check(badImage.statusCode()==413 && badImage.body().contains("Ảnh câu hỏi tối đa 5 MB"),"image +1 byte HTTP "+badImage.statusCode());
            java.nio.file.Files.write(fixture,new byte[1],java.nio.file.StandardOpenOption.APPEND);
            var badAudio=postMediaLimits(teacher,token,null,fixture);
            check(badAudio.statusCode()==413 && badAudio.body().contains("Âm thanh câu hỏi tối đa 20 MB"),"audio +1 byte HTTP "+badAudio.statusCode());
            // Send only headers: the request must be rejected by its declared size before reading the body.
            try(var socket=new java.net.Socket("127.0.0.1",AcceptAuth.base.getPort())){
                socket.setSoTimeout(10000);
                var head="POST "+AcceptAuth.base.resolve("teacher/questions/new").getPath()+" HTTP/1.1\r\n"
                    +"Host: 127.0.0.1:"+AcceptAuth.base.getPort()+"\r\nConnection: close\r\n"
                    +"Cookie: JSESSIONID="+teacher.id()+"\r\nContent-Type: multipart/form-data; boundary=fixture\r\n"
                    +"Content-Length: "+(30L*1024*1024+1)+"\r\n\r\n";
                socket.getOutputStream().write(head.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                socket.shutdownOutput();
                var response=new String(socket.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
                check(response.startsWith("HTTP/1.1 413") && response.contains("Tổng dung lượng"),"aggregate multipart rejected before body");
            }
            check(mediaCount(c,"SELECT COUNT(*) FROM question_versions WHERE content='Media size limits'")==1,"rejected requests wrote no versions");
            System.out.println("PASS 5 MiB PNG + 20 MiB WAV, final audio range, +1-byte per-file and 30 MiB multipart rejection, no rejected writes");
            if(!s3){
                try(var p=c.prepareStatement("SELECT storage_key FROM question_attachments WHERE question_version_id=?")){
                    p.setLong(1,version);
                    try(var rows=p.executeQuery()){
                        while(rows.next()){
                            String key=rows.getString(1);
                            check(key.matches("question-media/[a-f0-9-]{36}"),"scratch local cleanup scope");
                            java.nio.file.Files.deleteIfExists(java.nio.file.Path.of("target","tomcat-smoke","private").resolve(key));
                        }
                    }
                }
            }
        } finally {
            for(var file:List.of(fixture,image)){
                try{java.nio.file.Files.deleteIfExists(file);}
                catch(java.io.IOException inUse){file.toFile().deleteOnExit();}
            }
        }
    }
    static java.net.http.HttpResponse<String> postMediaLimits(AcceptAuth teacher,String token,
            java.nio.file.Path image,java.nio.file.Path audio)throws Exception {
        String boundary="media-size-"+UUID.randomUUID();
        var parts=new ArrayList<java.net.http.HttpRequest.BodyPublisher>();
        var fields=Map.of("csrf",token,"bank","1","type","SINGLE_CHOICE","difficulty","EASY","content","Media size limits","points","2","correct","0");
        for(var field:fields.entrySet())parts.add(java.net.http.HttpRequest.BodyPublishers.ofString("--"+boundary+"\r\nContent-Disposition: form-data; name=\""+field.getKey()+"\"\r\n\r\n"+field.getValue()+"\r\n"));
        for(String option:List.of("First","Second"))parts.add(java.net.http.HttpRequest.BodyPublishers.ofString("--"+boundary+"\r\nContent-Disposition: form-data; name=\"option\"\r\n\r\n"+option+"\r\n"));
        for(String field:List.of("questionImage","questionAudio")){
            var file=field.equals("questionImage")?image:audio;
            if(file==null)continue;
            parts.add(java.net.http.HttpRequest.BodyPublishers.ofString("--"+boundary+"\r\nContent-Disposition: form-data; name=\""+field+"\"; filename=\"limit.bin\"\r\nContent-Type: application/octet-stream\r\n\r\n"));
            parts.add(java.net.http.HttpRequest.BodyPublishers.ofFile(file));
            parts.add(java.net.http.HttpRequest.BodyPublishers.ofString("\r\n"));
        }
        parts.add(java.net.http.HttpRequest.BodyPublishers.ofString("--"+boundary+"--\r\n"));
        return teacher.http.send(java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve("teacher/questions/new"))
            .header("Content-Type","multipart/form-data; boundary="+boundary).version(java.net.http.HttpClient.Version.HTTP_1_1)
            .timeout(java.time.Duration.ofSeconds(120)).POST(java.net.http.HttpRequest.BodyPublishers.concat(parts.toArray(java.net.http.HttpRequest.BodyPublisher[]::new))).build(),
            java.net.http.HttpResponse.BodyHandlers.ofString());
    }
    static java.net.http.HttpResponse<byte[]> mediaGet(AcceptAuth actor,String route,String range,boolean s3)throws Exception {
        var request=java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve(route));
        if(range!=null)request.header("Range",range);
        var response=actor.http.send(request.build(),java.net.http.HttpResponse.BodyHandlers.ofByteArray());
        if (!s3) return response;
        check(response.statusCode()==307,"question media redirect HTTP "+response.statusCode());
        return fixtureS3Get(response.headers().firstValue("Location").orElseThrow(),range);
    }
    static java.net.http.HttpResponse<byte[]> fixtureS3Get(String signed,String range)throws Exception {
        var uri=java.net.URI.create(signed);
        String expected="s3.ap-southeast-1.amazonaws.com";
        String bucket="dut-online-exam-media";
        check("https".equals(uri.getScheme()) && ((bucket+"."+expected).equals(uri.getHost())
                || expected.equals(uri.getHost()) && uri.getPath().startsWith("/"+bucket+"/")),
                "signed fixture uses the configured AWS HTTPS origin");
        check(uri.getPath().contains("/questions/_validation/"+System.getenv("QUESTION_MEDIA_S3_VALIDATION_ID")+"/"),"isolated S3 object prefix");
        var request=java.net.http.HttpRequest.newBuilder(uri).timeout(java.time.Duration.ofSeconds(15));
        if(range!=null)request.header("Range",range);
        try { return java.net.http.HttpClient.newHttpClient().send(request.build(),java.net.http.HttpResponse.BodyHandlers.ofByteArray()); }
        catch(java.io.IOException failure){throw new java.io.IOException("Signed S3 fixture fetch failed ("+failure.getClass().getSimpleName()+")");}
    }
    static void cleanupS3Media(ConnectionFactory factory)throws Exception {
        String run=System.getenv("QUESTION_MEDIA_S3_VALIDATION_ID");
        check(run!=null && run.matches("[a-f0-9-]{36}") && "dut-online-exam-media".equals(System.getenv("AWS_S3_BUCKET"))
                && "ap-southeast-1".equals(System.getenv("AWS_REGION")),"S3 fixture cleanup scope");
        String prefix="question-media/s3/questions/_validation/"+run+"/";
        var references=new ArrayList<String>();
        try(var c=factory.open();var q=c.prepareStatement("SELECT DISTINCT storage_key FROM question_attachments WHERE LEFT(storage_key,?)=?")){
            q.setInt(1,prefix.length());q.setString(2,prefix);
            try(var rows=q.executeQuery()){while(rows.next())references.add(rows.getString(1));}
        }
        if(references.isEmpty())return;
        try(var credentials=software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider.builder().build();
            var client=software.amazon.awssdk.services.s3.S3Client.builder()
                .region(software.amazon.awssdk.regions.Region.AP_SOUTHEAST_1).credentialsProvider(credentials)
                .endpointOverride(java.net.URI.create("https://s3.ap-southeast-1.amazonaws.com"))
                .overrideConfiguration(c->c.apiCallTimeout(java.time.Duration.ofSeconds(20))).build()){
            for(String ref:references){
                check(ref.startsWith(prefix) && ref.substring(prefix.length()).matches("[a-f0-9-]{36}"),"cleanup key belongs to this run");
                client.deleteObject(d->d.bucket("dut-online-exam-media").key(ref.substring("question-media/s3/".length())));
            }
            System.out.println("PASS cleanup removed "+references.size()+" S3 fixture objects from this run only");
        } catch(software.amazon.awssdk.core.exception.SdkException failure) {
            System.err.println("S3 fixture cleanup failed for run "+run+" ("+failure.getClass().getSimpleName()+")");
            throw new AssertionError("S3 fixture cleanup requires reconciliation");
        }
    }
    static void expiredMediaSignature(String objectKey)throws Exception {
        try(var credentials=software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider.builder().build();
            var signer=software.amazon.awssdk.services.s3.presigner.S3Presigner.builder()
                .credentialsProvider(credentials).region(software.amazon.awssdk.regions.Region.AP_SOUTHEAST_1).build()){
            var signed=signer.presignGetObject(r->r.signatureDuration(java.time.Duration.ofSeconds(1))
                    .getObjectRequest(o->o.bucket("dut-online-exam-media").key(objectKey)));
            Thread.sleep(2800);
            check(fixtureS3Get(signed.url().toExternalForm(),null).statusCode()==403,"S3 rejects an expired signature");
        }
    }
    static void verifySingleFlight(ConnectionFactory factory) throws Exception {
        var opens = new java.util.concurrent.atomic.AtomicInteger();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var service = new vn.edu.onlineexam.service.DashboardService(() -> {
            opens.incrementAndGet();
            entered.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) throw new SQLException("reader gate timeout");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SQLException(e);
            }
            return factory.openReadOnly();
        });
        var actor = new vn.edu.onlineexam.model.AuthUser(2, Set.of("TEACHER"));
        var query = new vn.edu.onlineexam.model.DashboardQuery(1,1,20,"","","",null,"newest");
        Callable<vn.edu.onlineexam.model.DashboardResponse> read = () -> service.read(actor,"participants",query);
        var first = new FutureTask<>(read);
        var second = new FutureTask<>(read);
        Thread.ofPlatform().start(first);
        try {
            check(entered.await(5, TimeUnit.SECONDS),"reader opens connection");
            var follower = Thread.ofPlatform().start(second);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (follower.getState() != Thread.State.WAITING && System.nanoTime()<deadline) Thread.sleep(5);
            check(follower.getState()==Thread.State.WAITING,"follower waits for shared read");
        } finally { release.countDown(); }
        check(first.get(5,TimeUnit.SECONDS)==second.get(5,TimeUnit.SECONDS) && opens.get()==1,"single SQL snapshot");
        read.call();
        check(opens.get()==2,"later read is fresh");
        System.out.println("PASS concurrent dashboard readers share one JDBC snapshot; later read opens fresh connection");
    }
    static void verifyEvidenceFinalChecks(Connection c,java.nio.file.Path root,long attempt,String key,byte[] jpeg)throws Exception{
        var factory=ConnectionFactory.fromEnvironment();
        try(var q=c.prepareStatement("SELECT l.session_hash,a.student_id,a.deadline_at FROM exam_attempts a JOIN login_sessions l ON l.user_id=a.student_id WHERE a.id=? AND l.revoked_at IS NULL ORDER BY l.id DESC LIMIT 1")){
            q.setLong(1,attempt);
            try(var row=q.executeQuery()){
                check(row.next(),"active evidence fixture");
                String session=row.getString(1);
                var actor=new vn.edu.onlineexam.service.QuestionBankService.Access(
                    new vn.edu.onlineexam.model.AuthUser(row.getLong(2),Set.of("STUDENT")),"STUDENT",session);
                var deadline=row.getObject(3,java.time.LocalDateTime.class);
                for(boolean revoke:List.of(true,false)){
                    var opens=new java.util.concurrent.atomic.AtomicInteger();
                    var jdbc=new vn.edu.onlineexam.service.JdbcUnitOfWork(()->{
                        if(opens.incrementAndGet()==2){
                            try(var files=java.nio.file.Files.list(root)){
                                check(files.count()==1,"private JPEG before final transaction");
                            }catch(java.io.IOException ex){throw new SQLException(ex);}
                            if(revoke)sql(c,"UPDATE login_sessions SET revoked_at=UTC_TIMESTAMP(3) WHERE session_hash=?",session);
                            else sql(c,"UPDATE exam_attempts SET deadline_at=UTC_TIMESTAMP(3) WHERE id=?",attempt);
                        }
                        return factory.open();
                    });
                    try{
                        new vn.edu.onlineexam.service.EvidenceService(jdbc,root).upload(actor,attempt,key,jpeg);
                        throw new AssertionError("final evidence check accepted");
                    }catch(SecurityException ex){if(!revoke)throw ex;}
                    catch(IllegalStateException ex){if(revoke)throw ex;}
                    finally{
                        if(revoke)sql(c,"UPDATE login_sessions SET revoked_at=NULL WHERE session_hash=?",session);
                        else sql(c,"UPDATE exam_attempts SET deadline_at=? WHERE id=?",deadline,attempt);
                    }
                    check(opens.get()>=3,"final rejection checked committed reference");
                    try(var files=java.nio.file.Files.list(root)){check(files.count()==0,"final rejection removed JPEG");}
                    check(scalar(c,"SELECT COUNT(*) FROM proctoring_evidence x JOIN proctoring_events e ON e.id=x.event_id WHERE e.attempt_id=?",attempt)==0,"final rejection has no metadata");
                }
                System.out.println("PASS evidence revocation and deadline after file force, metadata and filesystem cleanup");
                var opens=new java.util.concurrent.atomic.AtomicInteger();
                var sweeper=new vn.edu.onlineexam.service.EvidenceService(new vn.edu.onlineexam.service.JdbcUnitOfWork(factory),root);
                var paused=new vn.edu.onlineexam.service.JdbcUnitOfWork(()->{
                    if(opens.incrementAndGet()==2){
                        try(var files=java.nio.file.Files.list(root)){
                            var staged=files.findFirst().orElseThrow();
                            java.nio.file.Files.setLastModifiedTime(staged,java.nio.file.attribute.FileTime.from(java.time.Instant.now().minusSeconds(4000)));
                            sweeper.sweep();
                            check(!java.nio.file.Files.exists(staged),"orphan sweep won before publication");
                        }catch(java.io.IOException ex){throw new SQLException(ex);}
                    }
                    return factory.open();
                });
                try{
                    new vn.edu.onlineexam.service.EvidenceService(paused,root).upload(actor,attempt,key,jpeg);
                    throw new AssertionError("published a swept JPEG");
                }catch(SQLException expected){check("Staged evidence unavailable".equals(expected.getMessage()),"swept JPEG rejection");}
                check(scalar(c,"SELECT COUNT(*) FROM proctoring_evidence x JOIN proctoring_events e ON e.id=x.event_id WHERE e.attempt_id=?",attempt)==0,"no dangling metadata after sweep");
                System.out.println("PASS aged staged JPEG swept between transactions, publication rejected");
            }
        }
    }
    static long loginWindowStart;
    static VerifyDashboardSocket liveWire(AcceptAuth client,String role,long exam,long attempt){
        return new VerifyDashboardSocket(client,VerifyDashboardSocket.origin,"ws/live/"+role+"/"+exam+"/"+attempt);
    }
    static void verifyMultiCamera7D5B(Connection c,AcceptAuth teacher)throws Exception{
        sql(c,"INSERT INTO exams(subject_id,created_by,title,status,duration_minutes,pass_percentage,policy_snapshot_json) VALUES(1,2,'MultiCamera 7D.5B','PUBLISHED',25,50,JSON_OBJECT('webcam',JSON_OBJECT('version',2,'mode','OPTIONAL','live',1,'photo',1,'no_face',1,'no_seconds',1,'many_faces',1,'many_seconds',1)))");
        long mcExam=scalar(c,"SELECT MAX(id) FROM exams WHERE created_by=?",2);
        sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(?,1,2,1),(?,2,3,2)",mcExam,mcExam);

        sql(c,"INSERT INTO exams(subject_id,created_by,title,status,duration_minutes,pass_percentage,policy_snapshot_json) VALUES(1,2,'NoLive 7D.5B','PUBLISHED',25,50,JSON_OBJECT('webcam',JSON_OBJECT('version',2,'mode','OPTIONAL','live',0)))");
        long noLiveExam=scalar(c,"SELECT MAX(id) FROM exams WHERE created_by=?",2);
        sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(?,1,2,1)",noLiveExam);

        String hash=vn.edu.onlineexam.util.PasswordHasher.hash(VerifyRoles.password.toCharArray());
        record LiveSim(int index,String code,String name,long attemptId,String cookie,java.net.http.HttpClient http,String csrf) {}
        var liveStudents=new ArrayList<LiveSim>();

        for(int i=1;i<=9;i++){
            String code=String.format("MC%03d",i);
            String name=String.format("Sinh viên Camera %02d",i);
            String email="mc"+i+"@live.invalid";
            sql(c,"INSERT INTO users(user_code,full_name,email,password_hash) VALUES(?,?,?,?)",code,name,email,hash);
            long uid=scalar(c,"SELECT MAX(id) FROM users WHERE id>?",0);
            sql(c,"INSERT INTO user_roles(user_id,role_id,assigned_at) VALUES(?,3,UTC_TIMESTAMP())",uid);
            sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) VALUES(?,?,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,2)",mcExam,uid);
            sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) VALUES(?,?,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,2)",noLiveExam,uid);

            if(i==9)continue; // MC009 stays NOT_STARTED

            var jar=new java.net.CookieManager(null,java.net.CookiePolicy.ACCEPT_ALL);
            var http=java.net.http.HttpClient.newBuilder()
                    .version(java.net.http.HttpClient.Version.HTTP_1_1)
                    .cookieHandler(jar)
                    .localAddress(java.net.InetAddress.getByName("127.0.0."+(40+i)))
                    .build();
            var loginPage=http.send(java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve("login")).GET().build(),java.net.http.HttpResponse.BodyHandlers.ofString());
            String loginCsrf=AcceptAuth.csrf(loginPage.body());
            var loginRes=http.send(java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve("login"))
                    .header("Content-Type","application/x-www-form-urlencoded")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString("csrf="+java.net.URLEncoder.encode(loginCsrf,java.nio.charset.StandardCharsets.UTF_8)
                            +"&email="+java.net.URLEncoder.encode(email,java.nio.charset.StandardCharsets.UTF_8)
                            +"&password="+java.net.URLEncoder.encode(VerifyRoles.password,java.nio.charset.StandardCharsets.UTF_8))).build(),
                    java.net.http.HttpResponse.BodyHandlers.ofString());
            check(loginRes.statusCode()==302,"MC login "+code);
            String stCsrf=AcceptAuth.csrf(http.send(java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve("student/account")).GET().build(),java.net.http.HttpResponse.BodyHandlers.ofString()).body());
            var startRes=http.send(java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve("student/attempts"))
                    .header("Content-Type","application/x-www-form-urlencoded")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString("csrf="+stCsrf+"&action=start&exam="+mcExam+"&previous=0")).build(),
                    java.net.http.HttpResponse.BodyHandlers.ofString());
            check(startRes.statusCode()==303,"MC start "+code);
            long aid=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE student_id=?",uid);

            if(i==8){
                var subRes=http.send(java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve("student/attempts"))
                        .header("Content-Type","application/x-www-form-urlencoded")
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofString("csrf="+stCsrf+"&action=submit&id="+aid)).build(),
                        java.net.http.HttpResponse.BodyHandlers.ofString());
                check(subRes.statusCode()==303,"MC008 submit");
                continue;
            }

            var hbRes=http.send(java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve("student/proctoring/heartbeat"))
                    .header("Content-Type","application/x-www-form-urlencoded")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString("csrf="+stCsrf+"&attempt="+aid)).build(),
                    java.net.http.HttpResponse.BodyHandlers.discarding());
            check(hbRes.statusCode()==204,"MC heartbeat "+code);

            if(i==3){
                for(String evCode:List.of("NO_FACE","MULTIPLE_FACES")){
                    var ev=http.send(java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve("student/proctoring/events"))
                            .header("Content-Type","application/x-www-form-urlencoded")
                            .POST(java.net.http.HttpRequest.BodyPublishers.ofString("csrf="+stCsrf+"&attempt="+aid+"&code="+evCode+"&key="+UUID.randomUUID())).build(),
                            java.net.http.HttpResponse.BodyHandlers.discarding());
                    check(ev.statusCode()==201,"MC003 AI seed");
                }
            }else if(i==5){
                var ev=http.send(java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve("student/proctoring/events"))
                        .header("Content-Type","application/x-www-form-urlencoded")
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofString("csrf="+stCsrf+"&attempt="+aid+"&code=NO_FACE&key="+UUID.randomUUID())).build(),
                        java.net.http.HttpResponse.BodyHandlers.discarding());
                check(ev.statusCode()==201,"MC005 AI seed");
            }else if(i==6){
                var ev=http.send(java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve("student/proctoring/events"))
                        .header("Content-Type","application/x-www-form-urlencoded")
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofString("csrf="+stCsrf+"&attempt="+aid+"&code=CAMERA_INTERRUPTED&key="+UUID.randomUUID())).build(),
                        java.net.http.HttpResponse.BodyHandlers.discarding());
                check(ev.statusCode()==201,"MC006 interrupted seed");
            }else if(i==7){
                sql(c,"UPDATE attempt_sessions SET opened_at=UTC_TIMESTAMP(3)-INTERVAL 2 MINUTE,last_seen_at=UTC_TIMESTAMP(3)-INTERVAL 100 SECOND WHERE attempt_id=?",aid);
            }

            if(i<=5){
                String cookie=jar.getCookieStore().getCookies().stream().filter(ck->ck.getName().equals("JSESSIONID")).findFirst().orElseThrow().getValue();
                liveStudents.add(new LiveSim(i,code,name,aid,cookie,http,stCsrf));
            }
        }

        // Verify strict parameter validation and AI sort / camera filter on Dashboard REST
        check(teacher.send("teacher/proctoring/dashboard/participants?examId="+mcExam+"&camera=bad",null).statusCode()==400,"invalid camera filter rejected");
        check(teacher.send("teacher/proctoring/dashboard/events?examId="+mcExam+"&sort=ai",null).statusCode()==400,"events rejects sort=ai");
        check(teacher.send("teacher/proctoring/dashboard/events?examId="+mcExam+"&camera=READY",null).statusCode()==400,"events rejects camera param");
        String aiSorted=dashboard(teacher,mcExam,"participants","&sort=ai&pageSize=8");
        check(aiSorted.indexOf("MC003")>0 && aiSorted.indexOf("MC003")<aiSorted.indexOf("MC005") && aiSorted.contains("\"hasMore\":true"),"REST sort=ai orders MC003 before MC005 and paginates");
        String aiAlertOnly=dashboard(teacher,mcExam,"participants","&camera=AI_ALERT&sort=ai");
        check(aiAlertOnly.contains("MC003") && aiAlertOnly.contains("MC005") && !aiAlertOnly.contains("MC001"),"REST camera=AI_ALERT");

        if("1".equals(System.getenv("ATTEMPT_BROWSER"))){
            var sb=new StringBuilder();
            sb.append("{\"base\":\"").append(AcceptAuth.base).append("\",\"examId\":").append(mcExam)
              .append(",\"noLiveExamId\":").append(noLiveExam)
              .append(",\"teacherCookie\":\"").append(teacher.id()).append("\"")
              .append(",\"screenshotDir\":\"target/screenshots-7d5b\",\"students\":[");
            for(int k=0;k<liveStudents.size();k++){
                var s=liveStudents.get(k);
                if(k>0)sb.append(',');
                sb.append("{\"code\":\"").append(s.code()).append("\",\"name\":\"").append(s.name())
                  .append("\",\"attemptId\":").append(s.attemptId()).append(",\"cookie\":\"").append(s.cookie()).append("\"}");
            }
            sb.append("]}");
            var proc=new ProcessBuilder("node","scripts/verify-multicamera-7d5b.mjs")
                    .redirectOutput(ProcessBuilder.Redirect.INHERIT)
                    .redirectError(ProcessBuilder.Redirect.INHERIT)
                    .start();
            try(var out=proc.outputWriter()){out.write(sb.toString());}
            boolean validation="1".equals(System.getenv("LIVE_CAMERA_VALIDATION"));
            boolean finished;
            if(validation){
                var marker=java.nio.file.Path.of(System.getenv("WS_FIXTURE_MARKER")+"-mc-policy");
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(480);
                while(!(finished=proc.waitFor(200,TimeUnit.MILLISECONDS)) && System.nanoTime()<until){
                    if(java.nio.file.Files.exists(marker)){
                        String request=java.nio.file.Files.readString(marker);
                        if(request.equals("deny"))sql(c,"UPDATE exams SET created_by=1 WHERE id=?",mcExam);
                        else if(request.equals("restore"))sql(c,"UPDATE exams SET created_by=2 WHERE id=?",mcExam);
                        else if(request.equals("deadline"))sql(c,"UPDATE exam_attempts SET deadline_at=UTC_TIMESTAMP(3) WHERE id=?",liveStudents.getFirst().attemptId());
                        else if(request.equals("enforce"))sql(c,"UPDATE exams SET policy_snapshot_json=JSON_SET(policy_snapshot_json,'$.require_fullscreen',1,'$.max_fullscreen_exits',0,'$.enforcement',JSON_OBJECT('version',1,'enabled',1,'warning_limit',1,'penalty_points',1)) WHERE id=?",mcExam);
                        else throw new AssertionError("Unknown scratch policy transition");
                        java.nio.file.Files.delete(marker);
                    }
                }
            }else finished=proc.waitFor(180,TimeUnit.SECONDS);
            if(!finished){
                var desc=proc.descendants().toList();
                proc.destroyForcibly();
                desc.forEach(ProcessHandle::destroyForcibly);
                throw new AssertionError("7D.5B browser timeout");
            }
            check(proc.exitValue()==0,"7D.5B multi-camera browser verification");

            long mc1Attempt=liveStudents.getFirst().attemptId();
            long mc1Ev=scalar(c,"SELECT MAX(v.id) FROM proctoring_evidence x JOIN proctoring_events v ON v.id=x.event_id WHERE v.attempt_id=?",mc1Attempt);
            check(mc1Ev>0 && teacher.send("teacher/proctoring/evidence?attempt="+mc1Attempt+"&event="+mc1Ev,null).statusCode()==200,"MC001 live JPEG evidence readable");
        }

        for(var s:liveStudents){
            var sub=s.http().send(java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve("student/attempts"))
                    .header("Content-Type","application/x-www-form-urlencoded")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString("csrf="+s.csrf()+"&action=submit&id="+s.attemptId())).build(),
                    java.net.http.HttpResponse.BodyHandlers.discarding());
            check(sub.statusCode()==303,"MC live student submit "+s.code());
        }
        check(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE exam_id=? AND status IN ('SUBMITTED','AUTO_SUBMITTED','FORCED_SUBMITTED') AND graded_at IS NOT NULL",mcExam)==6,"all 6 terminal MC attempts graded");
        if("1".equals(System.getenv("LIVE_CAMERA_VALIDATION"))){
            check(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE exam_id=? AND status IN ('AUTO_SUBMITTED','FORCED_SUBMITTED') AND graded_at IS NOT NULL",mcExam)==2,"live deadline and forced submission persisted");
        }
        System.out.println("PASS 7D.5B multi-camera REST, 4-stream WebRTC, 5th rejected, enlarge, partial DOM update, cleanup & submit");
    }
    static void verifyLiveAccess(Connection c,AcceptAuth teacher,AcceptAuth student,long exam,long attempt,long off)throws Exception{
        try(var disabled=liveWire(student,"STUDENT",0,off);
            var wrongRole=liveWire(student,"TEACHER",exam,attempt);
            var wrongExam=liveWire(teacher,"TEACHER",exam+1,attempt)){
            disabled.expect("CLOSED");wrongRole.expect("CLOSED");wrongExam.expect("CLOSED");
        }
        var sockets=new ArrayList<VerifyDashboardSocket>();
        try{
            for(int i=0;i<5;i++){
                sql(c,"INSERT INTO exams(subject_id,created_by,title,status,duration_minutes,pass_percentage,policy_snapshot_json) SELECT subject_id,created_by,CONCAT('Live quota ',?),status,duration_minutes,pass_percentage,policy_snapshot_json FROM exams WHERE id=?",i,exam);
                long copy=scalar(c,"SELECT MAX(id) FROM exams WHERE created_by=?",2);
                sql(c,"INSERT INTO exam_attempts(exam_id,student_id,attempt_no,started_at,deadline_at) SELECT ?,student_id,1,started_at,deadline_at FROM exam_attempts WHERE id=?",copy,attempt);
                long run=scalar(c,"SELECT id FROM exam_attempts WHERE exam_id=?",copy);
                sql(c,"INSERT INTO attempt_sessions(attempt_id,session_token_hash,opened_at,last_seen_at) SELECT ?,SHA2(CONCAT(?,':',l.session_hash),256),UTC_TIMESTAMP(),UTC_TIMESTAMP() FROM login_sessions l JOIN attempt_sessions s ON s.session_token_hash=SHA2(CONCAT(s.attempt_id,':',l.session_hash),256) WHERE s.attempt_id=? AND l.revoked_at IS NULL LIMIT 1",run,run,attempt);
                var sender=liveWire(student,"STUDENT",0,run);sockets.add(sender);sender.expect("CONFIG");
                var watch=liveWire(teacher,"TEACHER",copy,run);sockets.add(watch);watch.expect("CONFIG");
                watch.expect(i<4?"START":"CLOSED");
                if(i==4){
                    sockets.get(1).close();sockets.get(0).expect("CLOSED");
                    var again=liveWire(teacher,"TEACHER",copy,run);sockets.add(again);again.expect("CONFIG");again.expect("START");
                    sql(c,"UPDATE exams SET created_by=1 WHERE id=?",copy);
                    again.socket.sendText("PING",true).join();again.expect("CLOSED");sender.expect("CLOSED");
                }
            }
            var invalidSender=sockets.get(2);
            invalidSender.socket.sendText("OFFER \"v=0\"",true).join();
            invalidSender.expect("CLOSED");sockets.get(3).expect("CLOSED");
            sql(c,"UPDATE login_sessions SET revoked_at=UTC_TIMESTAMP(3) WHERE user_id=?",2);
            var revoked=sockets.get(5);
            revoked.expect("CLOSED");sockets.get(4).expect("CLOSED");
            System.out.println("PASS live OFF, RBAC, exam scope, four per teacher, slot reuse, ownership change, invalid signal and session revocation");
        }finally{for(var socket:sockets)socket.close();}
    }
    static void check(boolean value,String label){AcceptAuth.require(value,label);}
    static String csrf(AcceptAuth client)throws Exception{return "csrf="+AcceptAuth.csrf(client.send("student/account",null).body());}
    static int photo(AcceptAuth student,long attempt,String key,String token,byte[] image)throws Exception{
        var request=java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve("student/proctoring/evidence?attempt="+attempt+"&key="+key))
            .header("X-CSRF-Token",token).header("Content-Type","image/jpeg").POST(java.net.http.HttpRequest.BodyPublishers.ofByteArray(image)).build();
        return student.http.send(request,java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode();
    }
    static void evidence(Connection c,AcceptAuth student,AcceptAuth teacher,long attempt,String key,String token)throws Exception{
        var bytes=new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(64,48,java.awt.image.BufferedImage.TYPE_INT_RGB),"jpeg",bytes);
        byte[] jpeg=bytes.toByteArray();
        check(photo(student,attempt,key,token,jpeg)==409,"snapshot without opt-in");
        // Enable policy on this disposable protocol fixture; the separate teacher UI test publishes a real opt-in snapshot.
        sql(c,"UPDATE exams SET policy_snapshot_json=JSON_SET(policy_snapshot_json,'$.webcam.photo',1) WHERE id=(SELECT exam_id FROM exam_attempts WHERE id=?)",attempt);
        check(photo(student,attempt,key,"wrong",jpeg)==403,"photo CSRF");
        check(photo(student,attempt,key,token,new byte[9])==400,"not a JPEG");
        check(photo(student,attempt,key,token,new byte[204801])==413,"JPEG limit");
        var root=java.nio.file.Path.of(Objects.requireNonNull(System.getenv("ONLINE_EXAM_EVIDENCE_DIR"),"isolated evidence directory required"));
        verifyEvidenceFinalChecks(c,root,attempt,key,jpeg);
        try(var fault=c.createStatement()){
            fault.execute("CREATE TRIGGER fail_photo BEFORE INSERT ON proctoring_evidence FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='rollback fixture'");
            try{check(photo(student,attempt,key,token,jpeg)==503,"evidence insert rollback");}finally{fault.execute("DROP TRIGGER fail_photo");}
            check(scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE attempt_id=? AND event_code='NO_FACE'",attempt)==1,"upload rollback preserves original event");
            if(java.nio.file.Files.isDirectory(root)){
                try(var listing=java.nio.file.Files.list(root)){check(listing.count()==0,"rollback immediately removes orphan file");}
            }
        }
        var other=UUID.randomUUID().toString();
        check(student.send("student/proctoring/events","csrf="+token+"&code=NO_FACE&attempt="+attempt+"&key="+other).statusCode()==201,"second AI event");
        try(var pool=Executors.newFixedThreadPool(2)){
            var one=pool.submit(()->photo(student,attempt,key,token,jpeg));
            var two=pool.submit(()->photo(student,attempt,other,token,jpeg));
            int first=one.get(),second=two.get();
            check((first==204 && second==429)||(first==429 && second==204),"concurrent evidence quota");
            String winner=first==204?key:other;
            check(photo(student,attempt,winner,token,jpeg)==204,"photo retry");
        }
        long eid=scalar(c,"SELECT x.event_id FROM proctoring_evidence x JOIN proctoring_events v ON v.id=x.event_id WHERE v.attempt_id=?",attempt);
        String storageKey;
        try(var ps=c.prepareStatement("SELECT storage_key FROM proctoring_evidence WHERE event_id=?")){
            ps.setLong(1,eid);try(var rs=ps.executeQuery()){rs.next();storageKey=rs.getString(1);}
        }
        String read="teacher/proctoring/evidence?attempt="+attempt+"&event="+eid;
        var result=teacher.send(read,null);
        check(result.statusCode()==200 && result.headers().firstValue("Cache-Control").orElse("").contains("no-store")
            && "nosniff".equalsIgnoreCase(result.headers().firstValue("X-Content-Type-Options").orElse(""))
            && result.headers().firstValue("Content-Type").orElse("").startsWith("image/jpeg"),"authorized private JPEG");
        var reviewAvailable=teacher.send("teacher/proctoring/reviews/detail?attempt="+attempt,null);
        check(reviewAvailable.statusCode()==200 && reviewAvailable.body().contains("../evidence?attempt="+attempt+"&amp;event="+eid),"review detail renders evidence link");
        check(student.send(read,null).statusCode()==403 && teacher.send(read.replace("attempt="+attempt,"attempt=9999999"),null).statusCode()==404,"image access scoped to attempt");
        sql(c,"UPDATE proctoring_evidence SET captured_at=UTC_TIMESTAMP()-INTERVAL 8 DAY,expires_at=UTC_TIMESTAMP()-INTERVAL 1 DAY WHERE event_id=?",eid);
        check(teacher.send(read,null).statusCode()==404,"expired image inaccessible");
        var reviewExpired=teacher.send("teacher/proctoring/reviews/detail?attempt="+attempt,null);
        check(reviewExpired.statusCode()==200 && reviewExpired.body().contains("Đã hết hạn"),"review detail marks expired evidence");
        var svc=new vn.edu.onlineexam.service.EvidenceService(new vn.edu.onlineexam.service.JdbcUnitOfWork(ConnectionFactory.fromEnvironment()),root);
        // Simulate transient delete failure during sweep: deleted_at must stay NULL and succeed on retry once cleared.
        var storedPath=root.resolve(storageKey);
        java.nio.file.Files.setAttribute(storedPath,"dos:readonly",true);
        try{
            svc.sweep();
            check(java.nio.file.Files.exists(storedPath) && scalar(c,"SELECT COUNT(*) FROM proctoring_evidence WHERE event_id=? AND deleted_at IS NULL",eid)==1,"failed delete leaves deleted_at NULL for retry");
            check(teacher.send(read,null).statusCode()==404,"expired image remains unreadable after failed delete");
        }finally{
            java.nio.file.Files.setAttribute(storedPath,"dos:readonly",false);
        }
        var orphan=root.resolve(eid+"-"+UUID.randomUUID()+".jpg");
        java.nio.file.Files.write(orphan,jpeg);
        java.nio.file.Files.setLastModifiedTime(orphan,java.nio.file.attribute.FileTime.from(java.time.Instant.now().minusSeconds(4000)));
        svc.sweep();
        check(!java.nio.file.Files.exists(storedPath) && !java.nio.file.Files.exists(orphan) && scalar(c,"SELECT COUNT(*) FROM proctoring_evidence WHERE event_id=? AND deleted_at IS NOT NULL",eid)==1,"expiry retry and orphan reconciliation");
        try(var q=c.prepareStatement("INSERT INTO proctoring_evidence(event_id,storage_key,media_type,size_bytes,sha256,captured_at,expires_at,deleted_at) VALUES(?,UUID(),'image/jpeg',3,REPEAT('0',64),UTC_TIMESTAMP()-INTERVAL 8 DAY,UTC_TIMESTAMP()-INTERVAL 1 DAY,UTC_TIMESTAMP())")){
            for(int n=1;n<30;n++){q.setLong(1,eid);q.addBatch();}q.executeBatch();
        }
        String nextKey=UUID.randomUUID().toString();
        check(student.send("student/proctoring/events","csrf="+token+"&code=NO_FACE&attempt="+attempt+"&key="+nextKey).statusCode()==201,"event at image quota");
        check(photo(student,attempt,nextKey,token,jpeg)==429,"30 lifetime evidence quota includes purged files");
        check(photo(student,attempt,"..%2Foutside",token,jpeg)==400,"client path rejected");
        System.out.println("PASS evidence scope, content, concurrency, retry, expiration and orphan cleanup");
    }
    public static void main(String[] args)throws Exception{
        String url=System.getenv("DB_URL");
        check(url!=null && url.matches("jdbc:mysql://127[.]0[.]0[.]1:13367/role_test_[0-9a-f]{32}"),"scratch URL");
        try(var files=java.nio.file.Files.list(java.nio.file.Path.of("target"))){
            for(var f:files.toList()){
                String n=f.getFileName().toString();
                if(java.nio.file.Files.isRegularFile(f) && (n.startsWith("dashboard-") && !n.endsWith(".png") || n.startsWith("rt-"))) java.nio.file.Files.deleteIfExists(f);
            }
        }
        var factory=ConnectionFactory.fromEnvironment();
        if(args.length==2 && args[1].equals("restart")){
            AcceptAuth.base=java.net.URI.create("http://127.0.0.1:"+Integer.parseInt(args[0])+"/online-exam/");
            if("1".equals(System.getenv("WEBCAM_UI_ONLY"))){
                var teacher=VerifyRoles.login("teacher@attempt.invalid");
                try(var c=factory.open()){
                    long aid=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=?",1);
                    long eid=scalar(c,"SELECT MAX(v.id) FROM proctoring_evidence x JOIN proctoring_events v ON v.id=x.event_id WHERE x.deleted_at IS NULL AND v.attempt_id=?",aid);
                    check(teacher.send("teacher/proctoring/evidence?attempt="+aid+"&event="+eid,null).statusCode()==200,"image after restart");
                }
                System.out.println("PASS evidence survives Tomcat restart");return;
            }
            var student=VerifyRoles.login("extra@enrollment.invalid");
            try(var c=factory.open()){
                long id=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE status='FORCED_SUBMITTED' AND student_id=?",4);
                check(student.send(route+"?action=take&id="+id,null).body().contains("ngưỡng cảnh báo"),"forced after restart");
                status(student,csrf(student)+"&action=submit&id="+id,303);
                check(scalar(c,"SELECT raw_score=3 AND penalty_score=5 AND total_score=0 FROM exam_attempts WHERE id=?",id)==1,"restart preserves score");
            }
            try(var c=factory.open()){
                var teacher=VerifyRoles.login("teacher@attempt.invalid");
                long exam=scalar(c,"SELECT MAX(exam_id) FROM exam_attempts WHERE student_id=? AND status='FORCED_SUBMITTED'",4);
                sql(c,"UPDATE exam_student_assignments SET max_attempts_override=8 WHERE student_id=4 AND exam_id=?",exam);
                String token=csrf(student);
                long previous=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE student_id=4 AND exam_id=?",exam);
                status(student,token+"&action=start&exam="+exam+"&previous="+previous,303);
                long id=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE student_id=4 AND exam_id=?",exam);
                try(var wire=new VerifyDashboardSocket(teacher,VerifyDashboardSocket.origin)){
                    wire.expect("CONNECTED");
                    wire.command("SUBSCRIBE",exam,"SUBSCRIBED");
                    check(student.send(heartbeat,token+"&attempt="+id).statusCode()==204,"restart contact");
                    wire.expect("CONNECTION_STATUS_CHANGED");
                    verifyTimeoutRace(c,wire,student,teacher,token,exam,id);
                    status(student,token+"&action=submit&id="+id,303);
                    wire.expect("ATTEMPT_SUBMITTED");
                }
                VerifyDashboardSocket.run(c,teacher,student);
                if("1".equals(System.getenv("ATTEMPT_BROWSER")))verifyRealtimeReloadAndLogout(exam);
            }
            System.out.println("PASS restarted Tomcat retains terminal status and score");return;
        }
        try(var c=factory.open();var s=c.createStatement();var r=s.executeQuery("SELECT DATABASE(),@@port,(SELECT COUNT(*) FROM users),(SELECT COUNT(*) FROM roles),(SELECT COUNT(*) FROM exams)")){
            check(r.next() && url.endsWith("/"+r.getString(1)) && r.getInt(2)==13367 && r.getInt(3)==0 && r.getInt(4)==0 && r.getInt(5)==0,"empty scratch server");
        }
        vn.edu.onlineexam.service.VerifyNestedCommit.run(factory);
        try(var c=factory.open()){
            sql(c,"INSERT INTO roles(id,role_code,role_name) VALUES(1,'ADMIN','Admin'),(2,'TEACHER','Teacher'),(3,'STUDENT','Student')");
            String hash=vn.edu.onlineexam.util.PasswordHasher.hash(VerifyRoles.password.toCharArray());
            int id=0;
            for(String email:List.of("admin@attempt.invalid","teacher@attempt.invalid","student@subject.invalid","extra@enrollment.invalid")){
                id++;sql(c,"INSERT INTO users(id,full_name,email,password_hash) VALUES(?,?,?,?)",id,"Fixture "+id,email,hash);
                sql(c,"INSERT INTO user_roles(user_id,role_id,assigned_at) VALUES(?,?,UTC_TIMESTAMP())",id,Math.min(id,3));
            }
            sql(c,"INSERT INTO subjects(id,subject_code,subject_name) VALUES(1,'A5','Attempt fixture')");
            sql(c,"INSERT INTO question_banks(id,subject_id,owner_id,bank_name) VALUES(1,1,2,'Fixture')");
            sql(c,"INSERT INTO questions(id,bank_id,author_id,question_type,difficulty,status) VALUES(1,1,2,'SINGLE_CHOICE','EASY','PUBLISHED')");
            sql(c,"INSERT INTO question_versions(id,question_id,version_no,content,explanation,default_points,created_by) VALUES(1,1,1,'Exam4-private-text','HIDDEN-KEY-5',2,2)");
            sql(c,"INSERT INTO question_version_options(question_version_id,option_content,is_correct,display_order) VALUES(1,'A',1,1),(1,'B',0,2)");
            sql(c,"INSERT INTO questions(id,bank_id,author_id,question_type,difficulty,status) VALUES(2,1,2,'MULTIPLE_CHOICE','MEDIUM','PUBLISHED')");
            sql(c,"INSERT INTO question_versions(id,question_id,version_no,content,explanation,default_points,created_by) VALUES(2,2,1,'Multi fixture','HIDDEN-KEY-5',3,2)");
            sql(c,"INSERT INTO question_version_options(question_version_id,option_content,is_correct,display_order) VALUES(2,'C',1,1),(2,'D',1,2),(2,'E',0,3)");
            sql(c,"INSERT INTO exams(subject_id,created_by,title,duration_minutes,max_attempts,pass_percentage) VALUES(1,2,'Exam4',20,2,50)");
        }
        AcceptAuth.base=java.net.URI.create("http://127.0.0.1:"+Integer.parseInt(args[0])+"/online-exam/");
        if("1".equals(System.getenv("LIVE_CAMERA_PRIORITY_ONLY"))){
            try(var c=factory.open()){
                verifyMultiCamera7D5B(c,VerifyRoles.login("teacher@attempt.invalid"));
            }
            return;
        }
        String listeningFixture=System.getenv("TOEIC_LISTENING_FIXTURE");
        if(listeningFixture!=null){
            for(String phase:List.of("draft","publish","draft","publish")){
                var importer=new ProcessBuilder("node","scripts/import-toeic-listening.mjs",listeningFixture,
                    phase,AcceptAuth.base.toString(),"1").inheritIO();
                importer.environment().put("TOEIC_TEACHER_EMAIL","teacher@attempt.invalid");
                importer.environment().put("TOEIC_TEACHER_PASSWORD",VerifyRoles.password);
                check(importer.start().waitFor()==0,"listening import "+phase);
            }
            try(var c=factory.open()){
                check(mediaCount(c,"SELECT COUNT(*) FROM exams WHERE title LIKE 'TOEIC Listening (%)' AND status='PUBLISHED' AND duration_minutes=45 AND max_attempts=2 AND shuffle_questions=0 AND shuffle_options=0")==2,"two fixed listening exams");
                check(mediaCount(c,"""
                    SELECT COUNT(*) FROM exam_questions a
                    JOIN exams x ON x.id=a.exam_id AND x.title='TOEIC Listening (Full Anti-Cheat)'
                    JOIN exam_questions b ON b.question_version_id=a.question_version_id AND b.fixed_order=a.fixed_order
                    JOIN exams y ON y.id=b.exam_id AND y.title='TOEIC Listening (No Webcam)'
                    """)==100,"same 100 question versions and fixed positions");
                check(mediaCount(c,"SELECT COUNT(*) FROM exam_public_assignments")==2,"two independent PUBLIC assignments");
                check(mediaCount(c,"SELECT COUNT(*) FROM question_attachments")==60,"54 audio and six photo attachments without duplication");
                check(mediaCount(c,"""
                    SELECT COUNT(*) FROM exams x JOIN exams y
                    WHERE x.title='TOEIC Listening (Full Anti-Cheat)' AND y.title='TOEIC Listening (No Webcam)'
                      AND x.policy_snapshot_json->>'$.webcam.mode'='REQUIRED'
                      AND x.policy_snapshot_json->>'$.webcam.photo'='1' AND x.policy_snapshot_json->>'$.webcam.live'='1'
                      AND y.policy_snapshot_json->>'$.webcam.mode'='OFF'
                      AND y.policy_snapshot_json->>'$.webcam.photo'='0' AND y.policy_snapshot_json->>'$.webcam.live'='0'
                      AND x.policy_snapshot_json->>'$.warning_modes.NO_FACE'='OFFICIAL'
                      AND x.policy_snapshot_json->>'$.warning_modes.MULTIPLE_FACES'='OFFICIAL'
                      AND y.policy_snapshot_json->>'$.warning_modes.NO_FACE'='OFF'
                      AND y.policy_snapshot_json->>'$.warning_modes.MULTIPLE_FACES'='OFF'
                      AND JSON_REMOVE(x.policy_snapshot_json,'$.policy_id','$.policy_name','$.webcam','$.warning_modes.NO_FACE','$.warning_modes.MULTIPLE_FACES')=
                          JSON_REMOVE(y.policy_snapshot_json,'$.policy_id','$.policy_name','$.webcam','$.warning_modes.NO_FACE','$.warning_modes.MULTIPLE_FACES')
                    """)==1,"published snapshots only differ in camera rules and display name");
                var student=VerifyRoles.login("student@subject.invalid");
                String token=csrf(student);
                String schedule=student.send("student/schedule",null).body();
                check(schedule.contains("TOEIC Listening (Full Anti-Cheat)") && schedule.contains("TOEIC Listening (No Webcam)"),"eligible student sees both public exams");
                for(boolean webcam:List.of(true,false)){
                    long exam=scalar(c,"SELECT id FROM exams WHERE duration_minutes=? AND title='TOEIC Listening ("+(webcam?"Full Anti-Cheat":"No Webcam")+")'",45);
                    long previous=0;
                    for(int round=0;round<2;round++){
                        String start=token+"&action=start&exam="+exam+"&previous="+previous;
                        if(webcam && round==0)status(student,start,409);
                        status(student,start+(webcam?"&cameraReady=ready":""),303);
                        long attempt=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=?",exam);
                        String client=UUID.randomUUID().toString();
                        var heartbeat=student.send("student/proctoring/heartbeat",token+"&attempt="+attempt+"&client="+client+"&lease=claim");
                        check(heartbeat.statusCode()==204,"guarded listening lease");
                        if(round==0){
                            var request=java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve("student/attempts?action=take&id="+attempt))
                                .header("X-Exam-Client",client).GET().build();
                            var response=student.http.send(request,java.net.http.HttpResponse.BodyHandlers.ofString());
                            String paper=response.body();
                            check(response.statusCode()==200 && paper.split("<audio ",-1).length==55
                                && paper.split("data-listening-audio-link",-1).length==47
                                && !paper.contains("[[LISTENING:") && !paper.contains("Maya offered to do it.")
                                && !paper.contains("name=\"correct\""),"54 players, 46 shared links, no markers, transcripts or answer fields");
                        }
                        long question=scalar(c,"SELECT id FROM attempt_questions WHERE attempt_id=? AND display_order=1",attempt);
                        long option=scalar(c,"SELECT option_id FROM attempt_option_orders WHERE attempt_question_id=? AND display_order=1",question);
                        status(student,token+"&action=save&id="+attempt+"&client="+client+"&question="+question+"&revision=0&option="+option,303);
                        status(student,token+"&action=submit&id="+attempt+"&client="+client,303);
                        previous=attempt;
                    }
                    status(student,token+"&action=start&exam="+exam+"&previous="+previous+(webcam?"&cameraReady=ready":""),409);
                    check(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE exam_id=? AND status='SUBMITTED' AND graded_at IS NOT NULL",exam)==2,
                        "two independent graded attempts with no third attempt");
                }
            }
            System.out.println("PASS two full listening exams imported and published via HTTP, policy parity, shared media and versions, guarded paper, autosave and graded two-attempt cap, idempotent resume");
            return;
        }
        verifySingleFlight(factory);

        if("1".equals(System.getenv("FORCED_EVIDENCE_TEST"))){
            var student=VerifyRoles.login("student@subject.invalid");
            var teacher=VerifyRoles.login("teacher@attempt.invalid");
            try(var c=factory.open()){
                sql(c,"""
                    UPDATE exams SET status='PUBLISHED',max_attempts=3,policy_snapshot_json=JSON_OBJECT(
                      'webcam',JSON_OBJECT('version',2,'mode','OPTIONAL','photo',1,'no_face',1,'no_seconds',1,'many_faces',1,'many_seconds',1),
                      'warning_modes',JSON_OBJECT('NO_FACE','OFFICIAL','MULTIPLE_FACES','OFFICIAL','CONCURRENT_TAB_DETECTED','REMIND'),
                      'enforcement',JSON_OBJECT('version',1,'enabled',1,'warning_limit',1,'penalty_points',1)) WHERE id=1
                    """);
                sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(1,1,2,1)");
                sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) VALUES(1,3,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,2)");
                String token=csrf(student);
                status(student,token+"&action=start&exam=1&previous=0",303);
                long first=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=?",1);
                browser(first,0,0,0,student,"--forced-evidence-student");
                long event=scalar(c,"""
                    SELECT w.source_event_id FROM exam_attempts a JOIN proctoring_warnings w ON w.id=a.trigger_warning_id
                    JOIN proctoring_evidence x ON x.event_id=w.source_event_id WHERE a.id=? AND a.status='FORCED_SUBMITTED'
                    """,first);
                String path="proctoring/evidence?attempt="+first+"&event="+event;
                var response=teacher.http.send(java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve("teacher/"+path)).build(),java.net.http.HttpResponse.BodyHandlers.ofByteArray());
                check(response.statusCode()==200 && response.headers().firstValue("Content-Type").orElse("").equals("image/jpeg")
                    && javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(response.body()))!=null,"forced evidence valid JPEG");
                check(student.send("student/"+path,null).statusCode()==403,"student cannot read evidence");
                check(student.send("teacher/"+path,null).statusCode()==403,"student cannot use teacher evidence route");
                check(teacher.send("teacher/proctoring/reviews/detail?attempt="+first+"&event="+event,null).body().contains("Xem ảnh"),"review links forced evidence");
                browser(1,event,0,0,teacher,"--forced-evidence-teacher");
                status(student,token+"&action=start&exam=1&previous="+first,303);
                long second=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=?",1);
                String client=UUID.randomUUID().toString(), form=token+"&attempt="+second;
                check(student.send("student/proctoring/heartbeat",form+"&client="+client+"&lease=claim").statusCode()==204,"second owner");
                check(teacher.send("teacher/proctoring/evidence?attempt="+second+"&event="+event,null).statusCode()==404,"image belongs to another attempt");
                String key=UUID.randomUUID().toString();
                String prefix=form+"&code=MULTIPLE_FACES&key="+key+"&photoExpected=1&photoJpeg=";
                check(student.send("student/proctoring/events",prefix+"A".repeat(1100)).statusCode()==413,"regular requests retain 1 KiB bound");
                check(sendWithClient(student,"student/proctoring/events",prefix+"A".repeat(vn.edu.onlineexam.service.EvidenceService.MAX_ENCODED_BYTES+1025),client).statusCode()==413,"inline image requests are bounded");
                var malformed=sendWithClient(student,"student/proctoring/events",prefix+"not-jpeg",client);
                check(malformed.statusCode()==201 && malformed.headers().firstValue("X-Attempt-State").orElse("").equals("FORCED_SUBMITTED")
                    && malformed.headers().firstValue("X-Evidence-Result").orElse("").equals("failed"),"JPEG failure preserves warning and forced submission");
                check(scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE attempt_id=? AND detail_json->>'$.photo'='FAILED'",second)==1,"failed evidence is marked");
                check(sendWithClient(student,"student/proctoring/events",prefix+"not-jpeg",client).statusCode()==204,"event retry stays idempotent");
                check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",second)==1,"retry does not add a warning");
                System.out.println("PASS valid trigger JPEG, authorized viewer, denied student, malformed JPEG without changing grading and retry");
            }
            return;
        }

        if("1".equals(System.getenv("EXTENDED_WARNING_TEST"))){
            var student=VerifyRoles.login("student@subject.invalid");
            var second=VerifyRoles.login("student@subject.invalid");
            var teacher=VerifyRoles.login("teacher@attempt.invalid");
            try(var c=factory.open()){
                sql(c,"""
                    UPDATE exams SET status='PUBLISHED',policy_snapshot_json=JSON_OBJECT(
                      'extended_warning_version',1,'reload_warning_at',3,
                      'warning_modes',JSON_OBJECT('KEYBOARD_SHORTCUT','OFFICIAL','PAGE_RELOAD','OFFICIAL',
                        'CONCURRENT_TAB_DETECTED','REMIND','CONCURRENT_SESSION_DETECTED','OFFICIAL','COPY_ATTEMPT','REMIND'),
                      'enforcement',JSON_OBJECT('version',1,'enabled',1,'warning_limit',4,'penalty_points',1)) WHERE id=1
                    """);
                sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(1,1,2,1)");
                sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) VALUES(1,3,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,2)");
                String token=csrf(student);
                status(student,token+"&action=start&exam=1&previous=0",303);
                long attempt=scalar(c,"SELECT id FROM exam_attempts WHERE exam_id=?",1);
                String heartbeat="student/proctoring/heartbeat", paper="student/attempts?action=take&id="+attempt;
                String form=token+"&attempt="+attempt, a=form+"&client="+UUID.randomUUID(), b=form+"&client="+UUID.randomUUID();
                check(!student.send(paper,null).body().contains("Exam4-private-text"),"unclaimed page cannot read questions");
                try(var pool=Executors.newFixedThreadPool(2)){
                    String firstClient=a;
                    var first=pool.submit(()->student.send(heartbeat,firstClient+"&lease=claim").statusCode());
                    int other=student.send(heartbeat,b+"&lease=claim").statusCode();
                    check(first.get()+other==613,"exactly one simultaneous owner: "+first.get()+"/"+other);
                    if(other==204){String swap=a;a=b;b=swap;}
                }
                check(student.send(heartbeat,b+"&lease=resume").statusCode()==409,"resume waits while another client owns the lease");
                check(student.send(heartbeat,b+"&lease=claim").statusCode()==409,"same-session conflict remains blocked");
                check(student.send(heartbeat,b+"&lease=release").statusCode()==204 && student.send(heartbeat,a).statusCode()==204,"nonowner release cannot revoke");
                String cross=csrf(second)+"&attempt="+attempt+"&client="+UUID.randomUUID();
                for(int i=0;i<3;i++)check(second.send(heartbeat,cross+"&lease=claim").statusCode()==409,"second login blocked");
                check(scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE attempt_id=? AND event_code LIKE 'CONCURRENT%'",attempt)==2,"concurrent events deduplicated");
                check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",attempt)==1,"only official concurrent rule counts");
                String bClient=b.substring(b.lastIndexOf('=')+1);
                check(sendWithClient(student,"student/proctoring/events",form+"&code=KEYBOARD_SHORTCUT&key="+UUID.randomUUID(),bClient).statusCode()==409,"nonowner cannot report warning");
                check(student.send("student/attempts",b.replace("&attempt=","&id=")+"&action=submit").statusCode()==409,"nonowner cannot submit");
                long question=scalar(c,"SELECT id FROM attempt_questions WHERE attempt_id=?",attempt);
                check(student.send("student/attempts",b.replace("&attempt=","&id=")+"&action=save&question="+question+"&revision=1&option=1").statusCode()==409,"nonowner cannot save");
                sql(c,"UPDATE exam_attempts SET client_lease_until=UTC_TIMESTAMP(3)-INTERVAL 1 SECOND WHERE id=?",attempt);
                check(student.send(heartbeat,b+"&lease=claim").statusCode()==204 && student.send(heartbeat,a).statusCode()==409,"expired ownership cannot write");
                check(student.send(heartbeat,b+"&lease=release").statusCode()==204,"owner releases lease");
                check(teacher.send("teacher/proctoring/events?code=CONCURRENT_TAB_DETECTED",null).body().contains("CONCURRENT_TAB_DETECTED"),"teacher history includes tab rule");
                System.out.println("PASS concurrent claim, same/different login, dedup, forced-submit protection and expiry takeover");
                // Acknowledge the fixture's official conflict before the browser tests its own popup.
                check(student.send(heartbeat,b+"&lease=claim").statusCode()==204,"fixture reclaim");
                String claim=sendWithClient(student,"student/proctoring/warnings/claim",form,bClient).headers().firstValue("X-Warning-Claim").orElseThrow();
                check(sendWithClient(student,"student/proctoring/warnings/ack",form+"&token="+claim,bClient).statusCode()==204,"fixture acknowledgement");
                check(student.send(heartbeat,b+"&lease=release").statusCode()==204,"fixture release");
                browser(attempt,0,0,0,student,"--extended-warning");
                check(scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE attempt_id=? AND event_code='PAGE_RELOAD'",attempt)==3,"one event per real reload");
                check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",attempt)==3,"concurrent, shortcut and third reload each count once");
                System.out.println("PASS exact persisted event and warning totals after Edge");
                check(student.send(heartbeat,b+"&lease=claim").statusCode()==204,"browser releases its lease");
                check(sendWithClient(student,"student/proctoring/events",form+"&code=CONNECTION_LOST&key="+UUID.randomUUID(),bClient).statusCode()==201,"technical loss recorded");
                check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",attempt)==3,"technical loss did not cause warning");
                var terminal=sendWithClient(student,"student/proctoring/events",form+"&code=KEYBOARD_SHORTCUT&key="+UUID.randomUUID(),bClient);
                check(terminal.statusCode()==201 && terminal.headers().firstValue("X-Attempt-State").orElse("").equals("FORCED_SUBMITTED"),"official fourth warning forces submit");
                check(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE id=? AND raw_score=2 AND penalty_score=1 AND total_score=1 AND status='FORCED_SUBMITTED'",attempt)==1,"attempt uses saved answer and configured penalty");
                System.out.println("PASS technical loss stays informational; 4th official warning forces submit using saved answers and configured penalty");
                for(String sort:List.of("newest","oldest")){
                    var feed=teacher.send("teacher/proctoring/dashboard/events?examId=1&sort="+sort,null);
                    var matches=java.util.regex.Pattern.compile("\"eventId\"\\s*:\\s*(\\d+)").matcher(feed.body());
                    long previousId=sort.equals("oldest")?0:Long.MAX_VALUE;
                    int items=0;
                    while(matches.find()){
                        long eventId=Long.parseLong(matches.group(1));
                        check(sort.equals("oldest")?eventId>previousId:eventId<previousId,"Dashboard must preserve requested event order");
                        previousId=eventId;
                        items++;
                    }
                    check(feed.statusCode()==200 && items>=8,"ordered Dashboard fixture "+sort+" HTTP "+feed.statusCode());
                }
                System.out.println("PASS Dashboard preserves newest/oldest timestamp sorts after grouped observations");
                sql(c,"INSERT INTO exams(id,subject_id,created_by,title,duration_minutes,pass_percentage) VALUES(80,1,2,'Extended Anti-Cheat',20,50)");
                sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(80,1,2,1)");
                browser(1,80,0,0,teacher,"--extended-teacher");
                String teacherToken="csrf="+AcceptAuth.csrf(teacher.send("teacher/account",null).body());
                var policy=new StringBuilder("&action=enforcement&enforced=on&limit=3&penalty=1&reloadWarningAt=6");
                for(var rule:vn.edu.onlineexam.model.WarningRule.values())
                    policy.append("&mode_").append(rule.name()).append(rule==vn.edu.onlineexam.model.WarningRule.PAGE_RELOAD?"=OFFICIAL":"=OFF");
                check(teacher.send("teacher/exams",VerifyExams.form(teacher,80,teacherToken)+policy).statusCode()==303,"Teacher saves explicit extended rules");
                check(teacher.send("teacher/exams",VerifyExams.form(teacher,80,teacherToken)+"&action=PUBLISHED").statusCode()==303,"Teacher publishes extended rules");
                check(scalar(c,"SELECT COUNT(*) FROM exams WHERE id=? AND policy_snapshot_json->>'$.warning_modes.PAGE_RELOAD'='OFFICIAL' AND policy_snapshot_json->>'$.reload_warning_at'='6'",80)==1,"published extended policy preserved");
                check(teacher.send("teacher/exams",VerifyExams.form(teacher,80,teacherToken)+policy).statusCode()==409,"published rules immutable");
                System.out.println("PASS Teacher config, published snapshot and immutability");
                sql(c,"INSERT INTO exams(id,subject_id,created_by,title,duration_minutes,pass_percentage) VALUES(81,1,2,'Default reload notice',20,50)");
                sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(81,1,2,1)");
                check(teacher.send("teacher/exams",VerifyExams.form(teacher,81,teacherToken)+"&action=PUBLISHED").statusCode()==303,"publish default snapshot");
                sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) VALUES(81,3,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,2)");
                status(student,token+"&action=start&exam=81&previous=0",303);
                long defaultAttempt=scalar(c,"SELECT id FROM exam_attempts WHERE exam_id=?",81);
                String defaults=token+"&attempt="+defaultAttempt;
                var reminder=student.send("student/proctoring/events",defaults+"&code=PAGE_RELOAD&key="+UUID.randomUUID());
                check(reminder.statusCode()==201 && reminder.headers().firstValue("X-Exam-Notice").orElse("").equals("PAGE_RELOAD"),"new exam default reload notice");
                check(student.send("student/proctoring/events",defaults+"&code=KEYBOARD_SHORTCUT&key="+UUID.randomUUID()).statusCode()==409,"keyboard rule off by default");
                check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",defaultAttempt)==0,"default reload notice never counts");
                System.out.println("PASS newly published exam defaults to reload reminder and keyboard OFF");
            }
            return;
        }

        if("1".equals(System.getenv("STUDENT_EXAM_LIST_TEST"))){
            try(var c=factory.open()){verifyStudentExamLists(c);}
            return;
        }

        if("1".equals(System.getenv("EXAM_RUNTIME_TEST"))){
            var student=VerifyRoles.login("student@subject.invalid");
            try(var c=factory.open()){
                sql(c,"UPDATE exams SET status='PUBLISHED',policy_snapshot_json=JSON_OBJECT('warn_on_focus_loss',1,'require_fullscreen',1,'webcam',JSON_OBJECT('version',2,'mode','OPTIONAL','no_face',1,'no_seconds',2)) WHERE id=1");
                for(int pos=1;pos<=24;pos++){
                    if(pos>2){
                        sql(c,"INSERT INTO questions(id,bank_id,author_id,question_type,difficulty,status) VALUES(?,1,2,'SINGLE_CHOICE','EASY','PUBLISHED')",pos);
                        sql(c,"INSERT INTO question_versions(id,question_id,version_no,content,default_points,created_by) VALUES(?,?,1,?,1,2)",pos,pos,"Câu hỏi kiểm tra giao diện "+pos);
                        sql(c,"INSERT INTO question_version_options(question_version_id,option_content,is_correct,display_order) VALUES(?,'Đáp án A',1,1),(?,'Đáp án B',0,2)",pos,pos);
                    }
                    sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(1,?,1,?)",pos,pos);
                }
                sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) VALUES(1,3,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,2)");
                status(student,csrf(student)+"&action=start&exam=1&previous=0",303);
                browser(scalar(c,"SELECT id FROM exam_attempts WHERE exam_id=?",1),0,0,0,student,"--exam-runtime");
            }
            return;
        }
        if(System.getenv("EXAM_VIEWPORT_TEST")!=null){
            var student=VerifyRoles.login("student@subject.invalid");
            String[][] sample={
                {"Phương thức JDBC nào thực thi câu lệnh SELECT và trả về ResultSet?","commit()","executeQuery()","rollback()","close()"},
                {"Ràng buộc nào trong cơ sở dữ liệu quan hệ bảo đảm tính toàn vẹn tham chiếu?","DISTINCT","LIMIT","FOREIGN KEY","ORDER BY"},
                {"Giao thức tầng giao vận nào cung cấp khả năng truyền dữ liệu tin cậy, hướng kết nối?","UDP","TCP","ICMP","ARP"},
                {"Mức cô lập giao dịch nào ngăn chặn đọc bẩn (Dirty Read) trong chuẩn SQL?","READ UNCOMMITTED","READ COMMITTED","NONE","SNAPSHOT HINT"}
            };
            try(var c=factory.open()){
                for(int pos=1;pos<=100;pos++){
                    long qid=100+pos;
                    String[] row=sample[(pos-1)%sample.length];
                    sql(c,"INSERT INTO questions(id,bank_id,author_id,question_type,difficulty,status) VALUES(?,1,2,'SINGLE_CHOICE','EASY','PUBLISHED')",qid);
                    sql(c,"INSERT INTO question_versions(id,question_id,version_no,content,default_points,created_by) VALUES(?,?,1,?,2,2)",qid,qid,row[0]+" (Mã câu "+pos+")");
                    sql(c,"INSERT INTO question_version_options(question_version_id,option_content,is_correct,display_order) VALUES(?,?,0,1),(?,?,1,2),(?,?,0,3),(?,?,0,4)",
                        qid,row[1],qid,row[2],qid,row[3],qid,row[4]);
                }
                for(int size:List.of(1,20,100)){
                    sql(c,"INSERT INTO exams(subject_id,created_by,title,status,duration_minutes,pass_percentage,policy_snapshot_json) VALUES(1,2,?,'PUBLISHED',45,50,JSON_OBJECT('warn_on_focus_loss',1,'require_fullscreen',1,'webcam',JSON_OBJECT('version',2,'mode','OPTIONAL','no_face',1,'no_seconds',3)))",
                        size==20?"Kiểm tra giữa kỳ · Lập trình mạng & CSDL":"Đề kiểm tra bố cục · "+size+" câu");
                    long exam=scalar(c,"SELECT MAX(id) FROM exams WHERE created_by=?",2);
                    for(int pos=1;pos<=size;pos++){
                        sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(?,?,2,?)",exam,100+pos,pos);
                    }
                    sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) VALUES(?,3,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,2)",exam);
                    var token=csrf(student);
                    status(student,token+"&action=start&exam="+exam+"&previous=0&focus=1",303);
                    long attempt=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=?",exam);
                    browser(attempt,size,0,0,student,"--exam-viewport");
                    status(student,token+"&action=submit&id="+attempt+"&focus=1",303);
                    check(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE id=? AND status='SUBMITTED'",attempt)==1,"viewport submit "+size);
                }
            }
            System.out.println("PASS exam viewport check for 1/20/100 questions ("+System.getenv("EXAM_VIEWPORT_TEST")+")");
            return;
        }
        if(System.getenv("EXAM_COMPACT_UI")!=null){
            var student=VerifyRoles.login("student@subject.invalid");
            try(var c=factory.open()){
                for(int size:List.of(1,100)){
                    sql(c,"INSERT INTO exams(subject_id,created_by,title,status,duration_minutes,pass_percentage,policy_snapshot_json) VALUES(1,2,?,'PUBLISHED',20,50,JSON_OBJECT('warn_on_focus_loss',1))","Bài thi mẫu · "+size+" câu");
                    long exam=scalar(c,"SELECT MAX(id) FROM exams WHERE created_by=?",2);
                    for(int pos=1;pos<=size;pos++){
                        if(pos>2){
                            sql(c,"INSERT INTO questions(id,bank_id,author_id,question_type,difficulty,status) VALUES(?,1,2,'SINGLE_CHOICE','EASY','PUBLISHED')",pos);
                            sql(c,"INSERT INTO question_versions(id,question_id,version_no,content,default_points,created_by) VALUES(?,?,1,?,1,2)",pos,pos,"Nội dung câu hỏi mẫu "+pos);
                            sql(c,"INSERT INTO question_version_options(question_version_id,option_content,is_correct,display_order) VALUES(?,'Đáp án A',1,1),(?,'Đáp án B',0,2)",pos,pos);
                        }
                        sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(?,?,1,?)",exam,pos,pos);
                    }
                    sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) VALUES(?,3,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,2)",exam);
                    var token=csrf(student);
                    status(student,token+"&action=start&exam="+exam+"&previous=0",303);
                    long attempt=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=?",exam);
                    browser(attempt,size,0,0,student,"--exam-compact-ui");
                    check(scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE attempt_id=? AND event_code IN ('TAB_HIDDEN','WINDOW_BLUR','FULLSCREEN_EXIT')",attempt)==0,"navigation produced no false violations");
                    status(student,token+"&action=submit&id="+attempt,303);
                    check(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE id=? AND status='SUBMITTED'",attempt)==1,"regular submit");
                }
            }
            System.out.println("PASS normal submit and no false anti-cheat events for 1/100-question exam");
            return;
        }
        if("1".equals(System.getenv("QUESTION_MEDIA_TEST"))){
            boolean s3 = "S3".equals(System.getenv("QUESTION_MEDIA_STORAGE"));
            var teacher=VerifyRoles.login("teacher@attempt.invalid");
            var student=VerifyRoles.login("student@subject.invalid");
            String token=AcceptAuth.csrf(teacher.send("teacher/account",null).body());
            var form=teacher.send("teacher/questions/new",null);
            check(form.statusCode()==200 && form.body().contains("name=\"questionImage\"") && form.body().contains("name=\"questionAudio\""),"question upload inputs");
            var body=new java.io.ByteArrayOutputStream();
            String boundary="question-fixture-"+UUID.randomUUID();
            var fields=Map.of("csrf",token,"bank","1","type","SINGLE_CHOICE","difficulty","EASY","content","Media fixture","points","2","correct","0");
            for(var field:fields.entrySet())body.write(("--"+boundary+"\r\nContent-Disposition: form-data; name=\""+field.getKey()+"\"\r\n\r\n"+field.getValue()+"\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            for(String option:List.of("First","Second"))body.write(("--"+boundary+"\r\nContent-Disposition: form-data; name=\"option\"\r\n\r\n"+option+"\r\n").getBytes());
            var png=new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2,2,java.awt.image.BufferedImage.TYPE_INT_RGB),"png",png);
            var wav=new java.io.ByteArrayOutputStream();
            try(var samples=new javax.sound.sampled.AudioInputStream(new java.io.ByteArrayInputStream(new byte[1600]),new javax.sound.sampled.AudioFormat(8000,8,1,false,false),1600)){
                javax.sound.sampled.AudioSystem.write(samples,javax.sound.sampled.AudioFileFormat.Type.WAVE,wav);
            }
            for(var file:List.of(Map.entry("questionImage",png),Map.entry("questionAudio",wav))){
                body.write(("--"+boundary+"\r\nContent-Disposition: form-data; name=\""+file.getKey()+"\"; filename=\"fixture.bin\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes());
                file.getValue().writeTo(body);body.write("\r\n".getBytes());
            }
            body.write(("--"+boundary+"--\r\n").getBytes());
            var req=java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve("teacher/questions/new"))
                .header("Content-Type","multipart/form-data; boundary="+boundary)
                .POST(java.net.http.HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build();
            if (!s3) {
                var privateMedia=java.nio.file.Path.of("target","tomcat-smoke","private","question-media");
                long before=mediaCount(privateMedia);
                byte[] invalid=body.toByteArray();
                byte[] imageBytes=png.toByteArray();
                int offset=-1;
                for (int i=0; i <= invalid.length-imageBytes.length; i++) {
                    if (invalid[i]==imageBytes[0] && java.util.Arrays.equals(invalid,i,i+imageBytes.length,imageBytes,0,imageBytes.length)) {
                        offset=i;
                        break;
                    }
                }
                check(offset>=0,"multipart image fixture bytes found");
                invalid[offset]=0;
                var broken=java.net.http.HttpRequest.newBuilder(req.uri())
                        .header("Content-Type","multipart/form-data; boundary="+boundary)
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofByteArray(invalid)).build();
                check(teacher.http.send(broken,java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode()==400,
                        "modified image fails signature validation");
                try(var c=factory.open()){
                    sql(c,"CREATE TRIGGER reject_media_fixture BEFORE INSERT ON question_attachments FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='fixture rollback'");
                    try {
                        check(teacher.http.send(req,java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode()==503,
                                "attachment write failure propagates");
                    } finally {sql(c,"DROP TRIGGER reject_media_fixture");}
                    check(mediaCount(c,"SELECT COUNT(*) FROM question_versions WHERE content='Media fixture'")==0
                            && mediaCount(c,"SELECT COUNT(*) FROM question_attachments")==0,"question version and metadata rolled back");
                }
                check(mediaCount(privateMedia)==before,"transaction rollback removes only request's new media");
                System.out.println("PASS file validation and injected metadata rollback with LOCAL cleanup");
            }
            try {
            var saved=teacher.http.send(req,java.net.http.HttpResponse.BodyHandlers.ofString());
            if ("1".equals(System.getenv("QUESTION_MEDIA_FAIL_TEST"))) {
                check(saved.statusCode()==503 && saved.body().contains("Vui lòng thử lại"),"explicit storage failure without fallback");
                try(var c=factory.open()){
                    check(mediaCount(c,"SELECT COUNT(*) FROM question_attachments")==0,"failed upload stores no metadata");
                    check(mediaCount(c,"SELECT COUNT(*) FROM question_versions WHERE content='Media fixture'")==0,"failed upload stores no version");
                }
                System.out.println("PASS unavailable S3 configuration returns 503 with no fallback or metadata");
                return;
            }
            check(saved.statusCode()==303,"multipart question "+saved.statusCode());
            try(var c=factory.open()){
                long question=scalar(c,"SELECT MAX(id) FROM questions WHERE author_id=?",2);
                check(teacher.send("teacher/questions/detail?id="+question,null).body().contains("<audio"),"teacher media detail");
                long version=scalar(c,"SELECT id FROM question_versions WHERE question_id=?",question);
                long image=scalar(c,"SELECT id FROM question_attachments WHERE question_version_id=? AND media_type='image/png'",version);
                long audio=scalar(c,"SELECT id FROM question_attachments WHERE question_version_id=? AND media_type='audio/wav'",version);
                String teacherMedia = "teacher/questions/media?id="+question+"&attachment="+image;
                check(mediaGet(teacher,teacherMedia,null,s3).statusCode()==200,"teacher image read");
                if (s3) {
                    check(mediaCount(c,"SELECT COUNT(*) FROM question_attachments WHERE question_version_id=? AND storage_key LIKE ? AND LENGTH(sha256)=64 AND size_bytes>0",
                            version,"question-media/s3/questions/_validation/"+System.getenv("QUESTION_MEDIA_S3_VALIDATION_ID")+"/%")==2,"S3 metadata only");
                    String legacyId=UUID.randomUUID().toString();
                    var legacyDir=java.nio.file.Path.of("target","tomcat-smoke","private","question-media");
                    java.nio.file.Files.createDirectories(legacyDir);
                    var legacy=legacyDir.resolve(legacyId);
                    try {
                        java.nio.file.Files.write(legacy,png.toByteArray(),java.nio.file.StandardOpenOption.CREATE_NEW);
                        sql(c,"INSERT INTO question_attachments(question_version_id,storage_key,original_filename,media_type,size_bytes,sha256) VALUES(1,?,'legacy.png','image/png',?,SHA2('legacy fixture',256))",
                                "question-media/"+legacyId,png.size());
                        long legacyAttachment=scalar(c,"SELECT MAX(id) FROM question_attachments WHERE question_version_id=?",1);
                        check(teacher.send("teacher/questions/media?id=1&attachment="+legacyAttachment,null).statusCode()==200,"legacy LOCAL media works while S3 writes are enabled");
                    } finally {
                        sql(c,"DELETE FROM question_attachments WHERE storage_key=?","question-media/"+legacyId);
                        java.nio.file.Files.deleteIfExists(legacy);
                    }
                }
                String edit = "csrf="+token+"&bank=1&type=SINGLE_CHOICE&difficulty=EASY&content=Media+fixture+revised&points=2&correct=0"
                        +"&option=First&option=Second&id="+question+"&stamp="+VerifyQuestionCatalog.stamp(teacher,"teacher/questions",question);
                check(teacher.send("teacher/questions/edit",edit).statusCode()==303,"revise draft and retain media");
                long nextVersion=scalar(c,"SELECT MAX(id) FROM question_versions WHERE question_id=?",question);
                check(nextVersion!=version && mediaCount(c,"SELECT COUNT(*) FROM question_attachments old JOIN question_attachments next USING(storage_key) WHERE old.question_version_id=? AND next.question_version_id=?",version,nextVersion)==2,
                        "old version keeps both references and new version carries both keys");
                check(teacher.send(teacherMedia,null).statusCode()==404,"earlier version attachment ID is not accepted by draft endpoint");
                sql(c,"UPDATE questions SET status='PUBLISHED' WHERE id=?",question);
                check(teacher.send("teacher/exams?id=1",null).body().contains("Media fixture"),"media question eligible for exam");
                sql(c,"UPDATE exams SET status='PUBLISHED',policy_snapshot_json=JSON_OBJECT() WHERE id=?",1);
                sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(1,?,2,1)",version);
                sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) VALUES(1,3,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,2)");
                String csrf=csrf(student);
                status(student,csrf+"&action=start&exam=1&previous=0",303);
                long attempt=scalar(c,"SELECT id FROM exam_attempts WHERE exam_id=?",1);
                check(student.send("student/attempts?action=take&id="+attempt,null).body().contains("<audio"),"student media in paper");
                String media="student/attempts?action=media&id="+attempt+"&attachment=";
                check(student.send(media+"999999",null).statusCode()==404,"attachment outside the assigned version is denied");
                if (s3) {
                    var first=student.send(media+image,null);
                    check(first.statusCode()==307 && first.headers().firstValue("Cache-Control").orElse("").contains("no-store"),"authorized signed redirect");
                    Thread.sleep(1200);
                    var renewed=student.send(media+image+"&mediaRefresh=1",null);
                    check(renewed.statusCode()==307 && !first.headers().firstValue("Location").equals(renewed.headers().firstValue("Location")),"media endpoint renews expired or stale URL");
                    String fixturePath=java.net.URI.create(first.headers().firstValue("Location").orElseThrow()).getPath();
                    expiredMediaSignature(fixturePath.substring(fixturePath.indexOf("/questions/")+1));
                    System.out.println("PASS private S3 expiry, signed URL renewal and legacy LOCAL read");
                }
                var imageResponse=mediaGet(student,media+image,null,s3);
                var audioResponse=mediaGet(student,media+audio,null,s3);
                String imageType=imageResponse.headers().firstValue("Content-Type").orElse("");
                String audioType=audioResponse.headers().firstValue("Content-Type").orElse("");
                check(imageResponse.statusCode()==200 && imageType.split(";")[0].equals("image/png"),"student image HTTP "+imageResponse.statusCode()+" "+imageType);
                check(audioResponse.statusCode()==200 && audioType.split(";")[0].equals("audio/wav"),"student audio HTTP "+audioResponse.statusCode()+" "+audioType);
                var range=mediaGet(student,media+audio,"bytes=0-43",s3);
                check(range.statusCode()==206 && range.body().length==44,"audio seek response");
                browser(attempt,0,0,0,student,"--question-media");
                status(student,csrf+"&action=submit&id="+attempt,303);
                check(student.send(media+image,null).statusCode()==403,"terminal media denied");
                check(scalar(c,"SELECT COUNT(*) FROM question_attachments WHERE question_version_id=?",version)==2,"historical version media metadata retained");
                if(!s3){
                    sql(c,"INSERT INTO exams(id,subject_id,created_by,title,status,duration_minutes,pass_percentage,policy_snapshot_json) VALUES(80,1,2,'Guarded media','PUBLISHED',20,50,JSON_OBJECT('warning_modes',JSON_OBJECT('CONCURRENT_TAB_DETECTED','REMIND')))");
                    sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(80,?,2,1)",version);
                    sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) VALUES(80,3,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,2)");
                    status(student,csrf+"&action=start&exam=80&previous=0",303);
                    long guarded=scalar(c,"SELECT id FROM exam_attempts WHERE exam_id=?",80);
                    String endpoint="student/attempts?action=media&id="+guarded+"&attachment=";
                    check(student.send(endpoint+image,null).statusCode()==409,"guarded media requires a ticket");
                    String heartbeat="student/proctoring/heartbeat";
                    String owner=csrf+"&attempt="+guarded+"&client="+UUID.randomUUID();
                    String ticket=student.send(heartbeat,owner+"&lease=claim").headers().firstValue("X-Exam-View").orElseThrow();
                    var secondSession=VerifyRoles.login("student@subject.invalid");
                    check(secondSession.send(endpoint+image+"&view="+ticket,null).statusCode()==409,"media ticket bound to login session");
                    check(mediaGet(student,endpoint+image+"&view="+ticket,null,false).statusCode()==200,"owner image works");
                    check(mediaGet(student,endpoint+audio+"&view="+ticket,"bytes=0-43",false).statusCode()==206,"guarded audio seek works");
                    check(student.send(heartbeat,owner+"&lease=release").statusCode()==204,"media owner release");
                    check(student.send(endpoint+image+"&view="+ticket,null).statusCode()==409,"released media ticket expires");
                    browser(guarded,0,0,0,student,"--question-media");
                    System.out.println("PASS guarded LOCAL media: decoded image/audio, range requests and session-bound view ticket expiry");
                }
                if("1".equals(System.getenv("QUESTION_MEDIA_LIMIT_TEST"))){
                    verifyMediaLimits(teacher,token,png.toByteArray(),c,s3);
                    browser(0,0,0,0,teacher,"--question-media-upload");
                    check(mediaCount(c,"SELECT COUNT(*) FROM question_versions WHERE content='Upload response recovery fixture'")==1,
                          "receipt recovery persisted one question");
                }
            }
            System.out.println("PASS multipart image/audio, teacher preview, exam eligibility, student media and terminal access denial");
            } finally { if(s3 && !"1".equals(System.getenv("QUESTION_MEDIA_FAIL_TEST"))) cleanupS3Media(factory); }
            return;
        }

        if(System.getenv("EXAM_FOCUS_TEST")!=null){
            var student=VerifyRoles.login("student@subject.invalid");
            String token=csrf(student);
            try(var c=factory.open()){
                sql(c,"UPDATE exams SET status='PUBLISHED',policy_snapshot_json=JSON_OBJECT('warn_on_focus_loss',1,'max_tab_switches',0,'require_fullscreen',1,'max_fullscreen_exits',0,'enforcement',JSON_OBJECT('version',1,'enabled',1,'warning_limit',3,'penalty_points',1),'webcam',JSON_OBJECT('version',2,'mode','OPTIONAL','no_face',1,'no_seconds',2)) WHERE id=?",1);
                sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(1,1,2,1)");
                sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) VALUES(1,3,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,2)");
                if("policy-modes".equals(System.getenv("EXAM_FOCUS_TEST"))){
                    status(student,token+"&action=start&exam=1&previous=0",303);
                    long attempt=scalar(c,"SELECT id FROM exam_attempts WHERE exam_id=?",1);
                    var teacher=VerifyRoles.login("teacher@attempt.invalid");
                    var codes=Arrays.stream(vn.edu.onlineexam.model.WarningRule.values()).filter(rule->!rule.extended()).toList();
                    sql(c,"INSERT INTO exams(id,subject_id,created_by,title,duration_minutes,pass_percentage) VALUES(80,1,2,'Mode fixture',20,50)");
                    sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(80,1,2,1)");
                    String teacherToken="csrf="+AcceptAuth.csrf(teacher.send("teacher/account",null).body());
                    StringBuilder settings=new StringBuilder("&action=enforcement&enforced=on&limit=3&penalty=1");
                    for(var rule:codes)settings.append("&mode_").append(rule.name()).append(rule.name().equals("CUT_ATTEMPT")?"=OFFICIAL":"=OFF");
                    check(teacher.send("teacher/exams",VerifyExams.form(teacher,80,teacherToken)+settings).statusCode()==303,"Teacher saves official policy without a template");
                    check(teacher.send("teacher/exams",VerifyExams.form(teacher,80,teacherToken)+"&action=PUBLISHED").statusCode()==303,"Teacher publishes configured policy");
                    check(scalar(c,"SELECT COUNT(*) FROM exams WHERE id=? AND status='PUBLISHED' AND policy_snapshot_json->>'$.warning_modes.CUT_ATTEMPT'='OFFICIAL'",80)==1,"published mode snapshot");
                    System.out.println("PASS Teacher saves and publishes explicit rule modes");
                    sql(c,"UPDATE exams SET policy_snapshot_json=JSON_SET(policy_snapshot_json,'$.warning_modes',JSON_OBJECT(),'$.enforcement.warning_limit',20) WHERE id=1");
                    int expected=0;
                    for(var rule:codes){
                        for(String mode:List.of("OFF","REMIND","OFFICIAL")){
                            sql(c,"UPDATE exams SET policy_snapshot_json=JSON_SET(policy_snapshot_json,?,?) WHERE id=1","$.warning_modes."+rule.name(),mode);
                            String signal=token+"&attempt="+attempt+"&code="+rule.name()+"&key="+UUID.randomUUID();
                            var received=student.send("student/proctoring/events",signal);
                            check(received.statusCode()==("OFF".equals(mode)?409:201),rule+" "+mode+" "+received.statusCode());
                            if("OFFICIAL".equals(mode)){
                                expected++;
                                check(student.send("student/proctoring/events",signal).statusCode()==204,rule+" idempotent retry");
                            }
                            check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",attempt)==expected,rule+" "+mode+" total");
                        }
                        System.out.println("PASS "+rule+" OFF / REMIND / OFFICIAL");
                    }
                    var claim=student.send("student/proctoring/warnings/claim",token+"&attempt="+attempt);
                    check(claim.statusCode()==200 && claim.headers().firstValue("X-Warning-Count").orElse("").equals("6"),"official popup claim");
                    var paper=student.send("student/attempts?action=take&id="+attempt,null);
                    check(paper.statusCode()==200 && paper.body().contains("data-blur=\"true\"")
                        && paper.body().contains("data-cut=\"true\"") && paper.body().contains("data-none=\"false\""),"student policy wiring");
                    check(teacher.send("teacher/proctoring/dashboard/participants?examId=1",null).body().replace(" ","").contains("\"warningCount\":6"),"shared Dashboard count");
                    status(student,token+"&action=submit&id="+attempt,303);
                    sql(c,"UPDATE exams SET policy_snapshot_json=JSON_SET(policy_snapshot_json,'$.enforcement.warning_limit',3) WHERE id=1");
                    status(student,token+"&action=start&exam=1&previous="+attempt,303);
                    long mixed=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=?",1);
                    for(String code:List.of("CAMERA_INTERRUPTED","AI_UNAVAILABLE","CONNECTION_LOST","WINDOW_BLUR","NO_FACE","CUT_ATTEMPT")){
                        var r=student.send("student/proctoring/events",token+"&attempt="+mixed+"&code="+code+"&key="+UUID.randomUUID());
                        check(r.statusCode()==201,code+" mixed "+r.statusCode());
                        check(r.headers().firstValue("X-Attempt-State").isPresent()==code.equals("CUT_ATTEMPT"),code+" terminal");
                    }
                    check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",mixed)==3,"mixed official count");
                    check(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE id=? AND status='FORCED_SUBMITTED' AND penalty_score=1 AND total_score=0",mixed)==1,"mixed forced penalty");
                    check(teacher.send("teacher/proctoring/reviews/detail?attempt="+mixed,null).body().contains("Đã tạo cảnh báo chính thức"),"mixed Review");
                    System.out.println("PASS Browser + AI + Clipboard forced threshold, zero technical warnings");
                }else if("unified".equals(System.getenv("EXAM_FOCUS_TEST"))){
                    status(student,token+"&action=start&exam=1&previous=0",303);
                    long attempt=scalar(c,"SELECT id FROM exam_attempts WHERE exam_id=?",1);
                    String event=token+"&attempt="+attempt+"&key=";
                    String tab=event+UUID.randomUUID()+"&code=TAB_HIDDEN&occurred=2026-12-01T10:00:00.000Z";
                    check(student.send("student/proctoring/events",tab).statusCode()==201,"tab warning");
                    check(student.send("student/proctoring/events",tab).statusCode()==204,"same key idempotent");
                    check(student.send("student/proctoring/events",event+UUID.randomUUID()+"&code=FULLSCREEN_EXIT&occurred=2026-12-01T10:00:00.300Z").statusCode()==201,"overlapping event remains reviewable");
                    for(String signal:List.of("COPY_ATTEMPT","CUT_ATTEMPT","NO_FACE","CAMERA_INTERRUPTED","AI_UNAVAILABLE","WINDOW_BLUR"))
                        check(student.send("student/proctoring/events",event+UUID.randomUUID()+"&code="+signal).statusCode()==201,signal);
                    for(String signal:List.of("PASTE_ATTEMPT","MULTIPLE_FACES"))
                        check(student.send("student/proctoring/events",event+UUID.randomUUID()+"&code="+signal).statusCode()==409,"disabled "+signal);
                    String form=token+"&attempt="+attempt, warning="student/proctoring/warnings";
                    var issued=student.send(warning+"/claim",form);
                    check(issued.statusCode()==200 && issued.headers().firstValue("X-Warning-Count").orElse("").equals("1"),"only one shared warning");
                    String oldToken=issued.headers().firstValue("X-Warning-Claim").orElseThrow();
                    sql(c,"UPDATE proctoring_warnings SET claim_until=UTC_TIMESTAMP(3)-INTERVAL 1 SECOND WHERE attempt_id=?",attempt);
                    check(student.send(warning+"/ack",form+"&token="+oldToken).statusCode()==409,"expired token cannot silently dismiss");
                    String claim=student.send(warning+"/claim",form).headers().firstValue("X-Warning-Claim").orElseThrow();
                    for(int i=0;i<2;i++)check(student.send(warning+"/ack",form+"&token="+claim).statusCode()==204,"ack retry is idempotent");
                    check(student.send("student/proctoring/events",event+UUID.randomUUID()+"&code=FULLSCREEN_EXIT&occurred=2026-12-01T10:00:02.000Z").statusCode()==201,"independent fullscreen");
                    check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",attempt)==2,"independent warning preserved");
                    var force=student.send("student/proctoring/events",event+UUID.randomUUID()+"&code=TAB_HIDDEN&occurred=2026-12-01T10:00:04.000Z");
                    check(force.headers().firstValue("X-Attempt-State").orElse("").equals("FORCED_SUBMITTED")
                        && scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE id=? AND status='FORCED_SUBMITTED' AND penalty_score=1 AND total_score=0",attempt)==1,"mixed warnings hit threshold and penalty floor");
                    check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",attempt)==3,"three warnings persisted");
                    var teacher=VerifyRoles.login("teacher@attempt.invalid");
                    check(teacher.send("teacher/proctoring/dashboard/participants?examId=1",null).body().replace(" ","").contains("\"warningCount\":3"),"Dashboard shares the database count");
                    check(teacher.send("teacher/proctoring/reviews/detail?attempt="+attempt,null).body().contains("CUT_ATTEMPT"),"cut is reviewable");
                    System.out.println("PASS mixed official warnings, overlap/retry dedup, expired and repeated ACK, advisory/off rules, penalty, Dashboard and Review");
                }else if("before".equals(System.getenv("EXAM_FOCUS_TEST"))){
                    status(student,token+"&action=start&exam=1&previous=0",303);
                    long attempt=scalar(c,"SELECT id FROM exam_attempts WHERE exam_id=?",1);
                    check(student.send("student/proctoring/events",token+"&attempt="+attempt+"&code=TAB_HIDDEN&key="+UUID.randomUUID()).statusCode()==201,"baseline warning");
                    browser(attempt,0,0,0,student,"--focus-before");
                }else{
                    var author=VerifyRoles.login("teacher@attempt.invalid");
                    sql(c,"INSERT INTO topics(id,subject_id,topic_code,topic_name,display_order) VALUES(1,1,'HINT','JDBC topic',1)");
                    sql(c,"UPDATE questions SET topic_id=1 WHERE id=?",1);
                    sql(c,"INSERT INTO proctoring_policies(id,policy_name,max_tab_switches,max_fullscreen_exits,max_parallel_sessions,created_by) VALUES(701,'Chính sách thử nghiệm',3,2,1,2)");
                    sql(c,"INSERT INTO exams(subject_id,created_by,title,duration_minutes,pass_percentage,policy_id) VALUES(1,2,'Suggestions fixture',25,50,701)");
                    long suggestionsExam=scalar(c,"SELECT MAX(id) FROM exams WHERE created_by=?",2);
                    var suggestions=author.send("teacher/exams?id="+suggestionsExam+"&bank=absent",null);
                    check(suggestions.statusCode()==200 && suggestions.body().contains("id=\"exam-bank-suggestions\"><option value=\"Fixture\"") &&
                          suggestions.body().contains("id=\"exam-topic-suggestions\"><option value=\"JDBC topic\""),"bank and topic suggestions survive empty filter");
                    check(suggestions.body().contains("Chính sách giảng viên"),"friendly policy label");
                    System.out.println("PASS bank/topic suggestions and policy label");
                    browser(1,0,0,0,student,"--focus-window");
                    check(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE exam_id=?",1)==1,"single attempt despite reopen");
                    check(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE exam_id=? AND status='FORCED_SUBMITTED' AND penalty_score=1 AND total_score=1",1)==1,"server forced grading");
                    check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings w JOIN exam_attempts a ON a.id=w.attempt_id WHERE a.exam_id=?",1)==3,"three server warnings");
                    check(scalar(c,"SELECT COUNT(*) FROM proctoring_events e JOIN exam_attempts a ON a.id=e.attempt_id WHERE a.exam_id=? AND e.event_code='FULLSCREEN_EXIT'",1)==3,"exactly three actual fullscreen exits");
                    System.out.println("PASS one attempt, persisted answer score, exactly three warnings for three exits including forced submission");
                    long previous=scalar(c,"SELECT id FROM exam_attempts WHERE exam_id=?",1);
                    status(student,token+"&action=start&exam=1&previous="+previous+"&focus=1",303);
                    long next=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=?",1);
                    String eventBody=token+"&attempt="+next+"&code=CONNECTION_RESTORED&key="+UUID.randomUUID()+"&occurred=2026-11-30T10%3A27%3A31.018Z";
                    check(student.send("student/proctoring/events",eventBody).statusCode()==201,"timezone event fixture");
                    sql(c,"UPDATE proctoring_events SET server_received_at='2026-11-30 10:27:31.059' WHERE attempt_id=? AND event_code='CONNECTION_RESTORED'",next);
                    var teacher=VerifyRoles.login("teacher@attempt.invalid");
                    var events=teacher.send("teacher/proctoring/events?attempt="+next+"&code=CONNECTION_RESTORED&timeZone=VN&from=2026-11-30T17%3A27&until=2026-11-30T17%3A28",null);
                    check(events.statusCode()==200 && events.body().contains("1 sự kiện phù hợp") &&
                          events.body().contains("30/11/2026 17:27:31.059 (UTC+7)") &&
                          events.body().contains("30/11/2026 17:27:31.018 (UTC+7)") &&
                          events.body().contains("value=\"2026-11-30T17:27\""),"VN event display and filter round trip");
                    var outside=teacher.send("teacher/proctoring/events?attempt="+next+"&code=CONNECTION_RESTORED&timeZone=VN&from=2026-11-30T17%3A28",null);
                    check(outside.statusCode()==200 && outside.body().contains("0 sự kiện phù hợp"),"VN event filter excludes prior minute");
                    check(teacher.send("teacher/proctoring/reviews/detail?attempt="+next,null).body().contains("30/11/2026 17:27:31.059 (UTC+7)"),"VN review event time");
                    check(vn.edu.onlineexam.util.VietnamTime.utc("2026-12-01T01:20").equals(java.time.LocalDateTime.parse("2026-11-30T18:20")),"VN assignment conversion across midnight");
                    System.out.println("PASS UTC+7 event and review display, round-trip filter and schedule conversion");
                    check(student.send("student/proctoring/events",token+"&attempt="+next+"&code=TAB_HIDDEN&key="+UUID.randomUUID()).statusCode()==201,"persist warning before legacy fixture");
                    sql(c,"UPDATE exams SET policy_snapshot_json=JSON_REMOVE(policy_snapshot_json,'$.enforcement') WHERE id=?",1);
                    sql(c,"UPDATE exam_attempts SET started_at=UTC_TIMESTAMP(3)-INTERVAL 1 HOUR WHERE id=?",next);
                    var pendingWarning=student.send("student/proctoring/warnings/claim",token+"&attempt="+next);
                    check(pendingWarning.statusCode()==200 && pendingWarning.headers().firstValue("X-Warning-Id").isPresent(),"existing warning claim survives cutoff");
                    System.out.println("PASS existing official warning remains deliverable outside the legacy creation cutoff");
                    var submitted=student.send(route,token+"&action=submit&id="+next+"&focus=1");
                    check(submitted.statusCode()==303 && submitted.headers().firstValue("Location").orElse("").endsWith("attempts?focus=1"),"focused confirmation redirect");
                    check(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE id=? AND status='SUBMITTED' AND graded_at IS NOT NULL",next)==1,"focused submit graded");
                    var other=VerifyRoles.login("extra@enrollment.invalid");
                    var now=new vn.edu.onlineexam.dao.AttemptDao().now(c).withNano(0);
                    var opens=now.minusHours(1);
                    var closes=now.plusHours(1);
                    sql(c,"INSERT INTO exams(subject_id,created_by,title,status,duration_minutes,pass_percentage,policy_snapshot_json) SELECT subject_id,created_by,'VN Schedule fixture',status,duration_minutes,pass_percentage,policy_snapshot_json FROM exams WHERE id=?",1);
                    long scheduleExam=scalar(c,"SELECT MAX(id) FROM exams WHERE created_by=?",2);
                    sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(?,1,2,1)",scheduleExam);
                    String teacherToken="csrf="+AcceptAuth.csrf(teacher.send("teacher/account",null).body());
                    var assigned=teacher.send("teacher/exams",VerifyExams.form(teacher,scheduleExam,teacherToken)
                        +"&action=assign&scope=PUBLIC&target="+scheduleExam+"&confirmOverlap=yes&timeZone=VN&opens="+vn.edu.onlineexam.util.VietnamTime.input(opens)
                        +"&closes="+vn.edu.onlineexam.util.VietnamTime.input(closes));
                    check(assigned.statusCode()==303,"VN exam assignment POST "+assigned.statusCode());
                    try(var p=c.prepareStatement("SELECT COUNT(*) FROM exam_public_assignments WHERE exam_id=? AND opens_at=? AND closes_at=?")){
                        p.setLong(1,scheduleExam);p.setObject(2,opens);p.setObject(3,closes);
                        try(var rows=p.executeQuery()){check(rows.next() && rows.getInt(1)==1,"VN input stored exact UTC");}
                    }
                    check(other.send("student/schedule",null).body().contains(vn.edu.onlineexam.util.VietnamTime.display(opens)),"VN student schedule");
                    System.out.println("PASS VN assignment form stores UTC and student schedule shows entered time");
                    String otherToken=csrf(other);
                    status(other,otherToken+"&action=start&exam="+scheduleExam+"&previous=0&focus=1",303);
                    long timeout=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=?",scheduleExam);
                    sql(c,"UPDATE exam_attempts SET started_at=UTC_TIMESTAMP(3)-INTERVAL 5 MINUTE,deadline_at=UTC_TIMESTAMP(3)-INTERVAL 1 SECOND WHERE id=?",timeout);
                    var auto=other.send(route,otherToken+"&action=timeout&id="+timeout+"&focus=1");
                    check(auto.statusCode()==303 && auto.headers().firstValue("Location").orElse("").endsWith("attempts?focus=1"),"focused timeout redirect");
                    check(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE id=? AND status='AUTO_SUBMITTED' AND graded_at IS NOT NULL",timeout)==1,"focused timeout graded");
                    System.out.println("PASS focused submit and deadline grade and return to focused history");
                    sql(c,"UPDATE exams SET max_attempts=2,policy_snapshot_json=JSON_SET(policy_snapshot_json,'$.require_fullscreen',0) WHERE id=?",scheduleExam);
                    status(other,otherToken+"&action=start&exam="+scheduleExam+"&previous="+timeout,303);
                    long ordinary=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=?",scheduleExam);
                    check(other.send("student/proctoring/events",otherToken+"&attempt="+ordinary+"&code=TAB_HIDDEN&key="+UUID.randomUUID()).statusCode()==201,"ordinary warning fixture");
                    browser(ordinary,0,0,0,other,"--focus-ordinary-warning");
                }
            }
            return;
        }

        if("1".equals(System.getenv("WEBCAM_UI_ONLY"))){
            var teacher=VerifyRoles.login("teacher@attempt.invalid");
            var student=VerifyRoles.login("student@subject.invalid");
            try(var c=factory.open()){
                sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(1,1,1,1)");
                String cameraPost="csrf="+AcceptAuth.csrf(teacher.send("teacher/account",null).body())+"&id=1&stamp=0&action=webcam&cameraMode=OPTIONAL&noFace=on&manyFaces=on";
                for(String bad : List.of("0","121","abc","-1")){
                    check(teacher.send("teacher/exams",cameraPost+"&noFaceSeconds="+bad+"&manyFaceSeconds=3").statusCode()==400,"invalid no-face threshold");
                    check(teacher.send("teacher/exams",cameraPost+"&noFaceSeconds=5&manyFaceSeconds="+bad).statusCode()==400,"invalid multiple-face threshold");
                }
                browser(1,0,0,0,teacher,"--webcam-policy");
                check(scalar(c,"SELECT COUNT(*) FROM exams WHERE id=? AND status='PUBLISHED' AND JSON_VALUE(policy_snapshot_json,'$.webcam.mode')='REQUIRED' AND JSON_VALUE(policy_snapshot_json,'$.webcam.no_seconds')=5 AND JSON_VALUE(policy_snapshot_json,'$.webcam.many_seconds')=3",1)==1,"immutable webcam setting");
                sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) VALUES(1,3,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,2)");
                check(student.send("student/attempts","csrf="+AcceptAuth.csrf(student.send("student/account",null).body())+"&action=start&exam=1&previous=0").statusCode()==409,"required preflight");
                sql(c,"INSERT INTO exams(subject_id,created_by,title,status,duration_minutes,pass_percentage,policy_snapshot_json) VALUES(1,2,'Historical camera flag','PUBLISHED',15,50,JSON_OBJECT('require_camera',1))");
                long legacy=scalar(c,"SELECT MAX(id) FROM exams WHERE created_by=?",2);
                sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) VALUES(?,3,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,2)",legacy);
                var legacyPage=student.send("student/attempts?action=start&exam="+legacy,null);
                check(legacyPage.statusCode()==200 && !legacyPage.body().contains("webcam.js") && !legacyPage.body().contains("data-webcam"),"old snapshot defaults off");
                long[] dormant=new long[2];
                int index=0;
                for(String mode:List.of("OFF","OPTIONAL")){
                    sql(c,"INSERT INTO exams(subject_id,created_by,title,status,duration_minutes,pass_percentage,policy_snapshot_json) VALUES(1,2,?,'PUBLISHED',15,50,JSON_OBJECT('webcam',JSON_OBJECT('version',2,'mode',?,'no_face',1,'no_seconds',5)))","Dormant "+mode,mode);
                    long exam=scalar(c,"SELECT MAX(id) FROM exams WHERE created_by=?",2);
                    sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(?,1,1,1)",exam);
                    sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) VALUES(?,3,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,2)",exam);
                    check(student.send("student/attempts","csrf="+AcceptAuth.csrf(student.send("student/account",null).body())+"&action=start&exam="+exam+"&previous=0").statusCode()==303,"admission without camera");
                    dormant[index++]=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=?",exam);
                }
                if("1".equals(System.getenv("LIVE_CAMERA_TEST"))){
                    long exam=scalar(c,"SELECT exam_id FROM exam_attempts WHERE id=?",dormant[1]);
                    sql(c,"UPDATE exams SET policy_snapshot_json=JSON_SET(policy_snapshot_json,'$.webcam.live',1,'$.webcam.photo',1,'$.webcam.no_seconds',1) WHERE id=?",exam);
                    boolean guardedLive="1".equals(System.getenv("EXTENDED_GUARDED_LIVE_TEST"));
                    if(guardedLive)sql(c,"UPDATE exams SET policy_snapshot_json=JSON_SET(policy_snapshot_json,'$.warning_modes',JSON_OBJECT('CONCURRENT_TAB_DETECTED','REMIND')) WHERE id=?",exam);
                    var camera=CompletableFuture.runAsync(()->{
                        try{browser(dormant[1],exam,0,0,student,"--live-student");}
                        catch(Exception failure){throw new CompletionException(failure);}
                    });
                    browser(dormant[1],exam,0,0,teacher,"--live-teacher");
                    camera.get(60,TimeUnit.SECONDS);
                    check(scalar(c,"SELECT COUNT(*) FROM proctoring_evidence x JOIN proctoring_events e ON e.id=x.event_id WHERE e.attempt_id=?",dormant[1])>0,"live-enabled paper retained AI evidence");
                    System.out.println("PASS AI event with stored JPEG on live-enabled attempt");
                    if(guardedLive){
                        check(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE id=? AND status='SUBMITTED'",dormant[1])==1,"guarded live attempt submitted");
                        check(scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE attempt_id=? AND event_code='CONCURRENT_TAB_DETECTED'",dormant[1])==1,"guarded live second tab recorded once");
                        return;
                    }
                    verifyMultiCamera7D5B(c,teacher);
                    verifyLiveAccess(c,teacher,student,exam,dormant[1],dormant[0]);
                    check(student.send("student/proctoring/heartbeat",csrf(student)+"&attempt="+dormant[1]).statusCode()==204,
                            "refresh contact before silent signaling test");
                    try(var idleStudent=liveWire(student,"STUDENT",0,dormant[1])){
                        idleStudent.expect("CONFIG");
                        try(var idleViewer=liveWire(VerifyRoles.login("teacher@attempt.invalid"),"TEACHER",exam,dormant[1])){
                            idleViewer.expect("CONFIG");idleViewer.expect("START");
                            check("CLOSED".equals(idleViewer.replies.poll(35,TimeUnit.SECONDS)),"silent pair timed out");
                            idleStudent.expect("CLOSED");
                        }
                    }
                    System.out.println("PASS silent signaling pair timed out on both sides");
                    status(student,csrf(student)+"&action=submit&id="+dormant[1],303);
                    check(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE id=? AND status='SUBMITTED' AND graded_at IS NOT NULL",dormant[1])==1,"live attempt graded");
                    try(var terminal=liveWire(student,"STUDENT",0,dormant[1])){terminal.expect("CLOSED");}
                    System.out.println("PASS submitted and graded live attempt denies further signaling");
                    return;
                }
                String route="student/proctoring/events",token=csrf(student);
                String identity="&key="+UUID.randomUUID()+"&attempt=";
                check(student.send(route,token+"&code=CAMERA_READY"+identity+dormant[0]).statusCode()==409,"webcam disabled");
                check(student.send(route,token+"&code=MULTIPLE_FACES"+identity+dormant[1]).statusCode()==409,"individual rule disabled");
                String episode=token+"&code=NO_FACE"+identity+dormant[1];
                long optionalExam=scalar(c,"SELECT exam_id FROM exam_attempts WHERE id=?",dormant[1]);
                var observer=CompletableFuture.runAsync(()->{
                    try{browser(optionalExam,0,0,0,teacher,"--dashboard-webcam");}
                    catch(Exception error){throw new CompletionException(error);}
                });
                dashboardStep(optionalExam,"webcam-ready");
                check(student.send(route,episode).statusCode()==201 && student.send(route,episode).statusCode()==204,"webcam event retry");
                check(scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE attempt_id=? AND event_code='NO_FACE'",dormant[1])==1,"one face event");
                check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",dormant[1])==0,"AI has no enforcement");
                observer.get(75,TimeUnit.SECONDS);
                var snapshot=teacher.send("teacher/proctoring/dashboard/participants?examId="+optionalExam,null);
                check(snapshot.statusCode()==200 && snapshot.body().replace(" ", "").contains("\"faceEventCount\":1"),"dashboard counts webcam signal");
                evidence(c,student,teacher,dormant[1],identity.substring(5,41),token.substring(5));
                try(var wire=new VerifyDashboardSocket(teacher,VerifyDashboardSocket.origin)){
                    wire.expect("CONNECTED");
                    wire.command("SUBSCRIBE",1,"SUBSCRIBED");
                    browser(1,dormant[0],dormant[1],0,student,"--webcam-device");
                    if("1".equals(System.getenv("FLOATING_WEBCAM_BASELINE")))return;
                    long attempt=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=?",1);
                    long event=scalar(c,"SELECT MAX(v.id) FROM proctoring_evidence x JOIN proctoring_events v ON v.id=x.event_id WHERE v.attempt_id=? AND v.event_code IN ('NO_FACE','MULTIPLE_FACES')",attempt);
                    check(event>0 && wire.replies.stream().anyMatch(msg -> msg.contains("PROCTORING_EVENT_CREATED") && msg.contains("\"attemptId\":"+attempt+",")),"same attempt WebSocket event invalidation");
                    var participants=teacher.send("teacher/proctoring/dashboard/participants?examId=1",null);
                    long episodes=scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE attempt_id=? AND event_code IN ('NO_FACE','MULTIPLE_FACES')",attempt);
                    check(participants.statusCode()==200 && episodes>=2 && participants.body().replace(" ","").matches("(?s).*\"faceEventCount\":" + episodes + "[,}].*"),"real detector dashboard count");
                    var review=teacher.send("teacher/proctoring/reviews/detail?attempt="+attempt,null);
                    check(review.statusCode()==200 && review.body().contains("../evidence?attempt="+attempt+"&amp;event="+event),"same AI episode review link");
                    check(teacher.send("teacher/proctoring/evidence?attempt="+attempt+"&event="+event,null).statusCode()==200,"same episode evidence readable");
                    System.out.println("PASS real AI attempt linked across WS, Dashboard REST, Review and authenticated Evidence");
                }
                long requiredAttempt=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=?",1);
                check(scalar(c,"SELECT COUNT(DISTINCT event_code) FROM proctoring_events WHERE attempt_id=? AND event_code IN ('NO_FACE','MULTIPLE_FACES')",requiredAttempt)==2,"browser delivered both AI codes");
                check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings w JOIN proctoring_events e ON e.id=w.source_event_id WHERE w.attempt_id=? AND e.event_code IN ('NO_FACE','MULTIPLE_FACES')",requiredAttempt)==0,"AI events create no official warning");
                check(student.send(route,token+"&code=NO_FACE&key="+UUID.randomUUID()+"&attempt="+requiredAttempt).statusCode()==409,"closed attempt rejects AI");
                check(scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE attempt_id>? AND event_code='CAMERA_READY'",0)>0,"camera readiness delivered to MySQL");
                for (String terminal : List.of("timeout","force")) {
                    sql(c,"INSERT INTO exams(subject_id,created_by,title,status,duration_minutes,pass_percentage,policy_snapshot_json) SELECT subject_id,created_by,?,'PUBLISHED',15,50,JSON_SET(policy_snapshot_json,'$.webcam.mode','OPTIONAL','$.require_fullscreen',1,'$.max_fullscreen_exits',0,'$.enforcement',JSON_OBJECT('version',1,'enabled',1,'warning_limit',1,'penalty_points',1)) FROM exams WHERE id=1",terminal);
                    long exam=scalar(c,"SELECT MAX(id) FROM exams WHERE created_by=?",2);
                    sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(?,1,1,1)",exam);
                    sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) VALUES(?,3,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,2)",exam);
                    status(student,token+"&action=start&exam="+exam+"&previous=0",303);
                    long attempt=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=?",exam);
                    boolean timed=terminal.equals("timeout");
                    if(timed)sql(c,"UPDATE exam_attempts SET deadline_at=UTC_TIMESTAMP(3)+INTERVAL 40 SECOND WHERE id=?",attempt);
                    browser(attempt,0,timed?1:2,0,student,"--webcam-device");
                    check(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE id=? AND status='"+(timed?"AUTO_SUBMITTED":"FORCED_SUBMITTED")+"'",attempt)==1,"terminal status persisted");
                }
                browser(dormant[1],0,0,0,student,"--webcam-device");
            }
            return;
        }
        if("1".equals(System.getenv("EXAM_UI_ONLY"))){
            var teacher=VerifyRoles.login("teacher@attempt.invalid");
            try(var c=factory.open()){
                browser(0,0,0,0,teacher,"--catalog-ui");
                check(scalar(c,"SELECT COUNT(*) FROM question_versions v JOIN questions q ON q.id=v.question_id WHERE q.author_id=? AND q.status='ARCHIVED' AND v.content LIKE 'UX catalog %'",2)==3,"UX.2 immutable version history");
                browser(0,0,0,0,VerifyRoles.login("admin@attempt.invalid"),"--admin-ui");
                check(scalar(c,"SELECT COUNT(*) FROM users WHERE user_code='UX_ACCOUNT' AND phone='0900001280' AND status='ACTIVE' AND id>?",0)==1,"UX.3 persisted profile and status");
                sql(c,"INSERT INTO classes(id,class_code,class_name,academic_year) VALUES(1,'UX','UX fixture','2026-2027')");
                sql(c,"INSERT INTO course_offerings(id,subject_id,class_id,teacher_id,academic_year,semester) VALUES(1,1,1,2,'2026-2027','1')");
                sql(c,"INSERT INTO course_enrollments(offering_id,student_id,enrolled_at) VALUES(1,3,UTC_TIMESTAMP())");
                sql(c,"INSERT INTO class_students(class_id,student_id,joined_at) VALUES(1,3,UTC_TIMESTAMP())");
                sql(c,"UPDATE users SET user_code='UX_SV4' WHERE id=?",4);
                var admin=VerifyRoles.login("admin@attempt.invalid");
                browser(0,0,0,0,admin,"--academic-ui");
                check(scalar(c,"SELECT COUNT(*) FROM subjects WHERE subject_code='UXSUB4' AND status='ARCHIVED' AND description='Mô tả UX4 recovery' AND id>?",0)==1,"UX.4 persisted subject + archive");
                check(scalar(c,"SELECT COUNT(*) FROM topics WHERE topic_code='UXT_P' AND topic_name='Chủ đề cha UX4 phục hồi' AND id>?",0)==1,"UX.4 persisted topic");
                check(scalar(c,"SELECT COUNT(*) FROM classes WHERE class_code='UXCLS4' AND status='ARCHIVED' AND class_name='Lớp UX4 1280' AND id>?",0)==1,"UX.4 persisted class + archive");
                check(scalar(c,"SELECT COUNT(*) FROM class_students cs JOIN classes k ON k.id=cs.class_id WHERE k.class_code='UXCLS4' AND cs.student_id=? AND cs.status='ACTIVE' AND cs.left_at IS NULL",4)==1,"UX.4 persisted class membership");
                check(scalar(c,"SELECT COUNT(*) FROM course_offerings WHERE semester='2' AND status='CLOSED' AND teacher_id=?",2)==1,"UX.4 persisted offering + close");
                check(scalar(c,"SELECT COUNT(*) FROM course_enrollments ce JOIN course_offerings o ON o.id=ce.offering_id WHERE o.semester='2' AND ce.student_id=? AND ce.status='WITHDRAWN'",3)==1,"UX.4 persisted enrollment withdraw");
                check(scalar(c,"SELECT COUNT(*) FROM audit_logs WHERE action_code IN ('SUBJECT_CREATE','SUBJECT_UPDATE','SUBJECT_ARCHIVE','CLASS_CREATE','CLASS_UPDATE','CLASS_ARCHIVE','OFFERING_CREATE','OFFERING_ASSIGN','OFFERING_CLOSE','WITHDRAWN') AND id>?",0)>=10,"UX.4 audit logs persisted");
                var student=VerifyRoles.login("student@subject.invalid");
                String sCsrf="csrf="+AcceptAuth.csrf(student.send("student/account",null).body());
                String tCsrf="csrf="+AcceptAuth.csrf(teacher.send("teacher/account",null).body());
                check(student.send("admin/subjects/edit",sCsrf+"&id=1&code=X&name=X&version=2026-01-01T00:00:00").statusCode()==403,"UX.4 student blocked from subject write");
                check(teacher.send("admin/classes/archive",tCsrf+"&id=1&version=2026-01-01T00:00:00").statusCode()==403,"UX.4 teacher blocked from class archive");
                check(teacher.send("admin/offerings/close",tCsrf+"&id=1&version=0").statusCode()==403,"UX.4 teacher blocked from offering close");
                check(teacher.send("admin/enrollments/withdraw",tCsrf+"&offering=1&student=3").statusCode()==403,"UX.4 teacher blocked from enrollment withdraw");
                var badCsrf=java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve("admin/subjects/edit"))
                        .header("X-Partial-Update","crud-form").header("Content-Type","application/x-www-form-urlencoded")
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofString("csrf=wrong&id=1&code=A&name=B&version=2026-01-01T00:00:00")).build();
                check(admin.http.send(badCsrf,java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode()==403,"UX.4 partial CSRF enforced");
                long uiExam=verifyExamUi(c,teacher,tCsrf);
                String detailUrl="teacher/exams?id="+uiExam+"&part=edit&expected=0";
                check(student.send(detailUrl,null).statusCode()==403,"student cannot view teacher exam");
                sql(c,"INSERT INTO exams(subject_id,created_by,title,duration_minutes,max_attempts,pass_percentage) VALUES(1,1,'Foreign fixture',20,1,50)");
                long foreign=scalar(c,"SELECT id FROM exams WHERE created_by=? AND title='Foreign fixture'",1);
                var request=java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve("teacher/exams?id="+foreign+"&part=edit&expected=0"))
                        .header("X-Partial-Update","exam-form").build();
                check(teacher.http.send(request,java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode()==403,"fragment owner scope");

                // UX.5 verification: review-detail partial CRUD, validation, toast tones, 409 text/plain, RBAC/CSRF & fallback
                check(student.send("student/attempts",sCsrf+"&action=start&exam="+uiExam+"&previous=0").statusCode()==303,"UX.5 start attempt");
                long ux5Attempt=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=? AND student_id=3",uiExam);
                for(int i=0;i<5;i++) check(student.send("student/proctoring/events",sCsrf+"&attempt="+ux5Attempt+"&code=WINDOW_BLUR&key="+UUID.randomUUID()).statusCode()==201,"UX.5 seed event "+i);
                browser(ux5Attempt,0,0,0,teacher,"--ux5-ui");
                check(scalar(c,"SELECT COUNT(*) FROM violation_reviews WHERE attempt_id=?",ux5Attempt)==4,"UX.5 persisted 4 reviews");
                check(scalar(c,"SELECT COUNT(*) FROM audit_logs l JOIN violation_reviews v ON v.id=l.target_id WHERE l.target_type='violation_reviews' AND l.action_code='REVIEW_CREATED' AND v.attempt_id=?",ux5Attempt)==4,"UX.5 audited 4 reviews");
                long fifthEvent=scalar(c,"SELECT e.id FROM proctoring_events e LEFT JOIN violation_reviews r ON r.related_event_id=e.id AND r.attempt_id=e.attempt_id WHERE e.attempt_id=? AND r.id IS NULL LIMIT 1",ux5Attempt);
                String aCsrf="csrf="+AcceptAuth.csrf(admin.send("admin/account",null).body());
                check(student.send("teacher/proctoring/reviews/submit",sCsrf+"&attempt="+ux5Attempt+"&event="+fifthEvent+"&decision=VALID_EVENT").statusCode()==403,"UX.5 student blocked from review submit");
                check(admin.send("teacher/proctoring/reviews/submit",aCsrf+"&attempt="+ux5Attempt+"&event="+fifthEvent+"&decision=VALID_EVENT").statusCode()==403,"UX.5 admin blocked from review submit");
                var badReviewCsrf=java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve("teacher/proctoring/reviews/submit"))
                        .header("X-Partial-Update","crud-form").header("Content-Type","application/x-www-form-urlencoded")
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofString("csrf=wrong&attempt="+ux5Attempt+"&event="+fifthEvent+"&decision=VALID_EVENT")).build();
                check(teacher.http.send(badReviewCsrf,java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode()==403,"UX.5 review partial CSRF enforced");
                var fallbackReview=teacher.send("teacher/proctoring/reviews/submit",tCsrf+"&attempt="+ux5Attempt+"&event="+fifthEvent+"&decision=FALSE_POSITIVE&reason=fallback");
                check(fallbackReview.statusCode()==302 && fallbackReview.headers().firstValue("Location").orElse("").contains("saved=1"),"UX.5 non-partial PRG fallback preserved");
                check(scalar(c,"SELECT COUNT(*) FROM violation_reviews WHERE attempt_id=?",ux5Attempt)==5,"UX.5 fallback persisted 5th review");
                browser(0,0,0,0,admin,"--ux5-admin");
            }
            return;
        }
        loginWindowStart=System.nanoTime();
        run(VerifyRoles.login("admin@attempt.invalid"),VerifyRoles.login("teacher@attempt.invalid"),VerifyRoles.login("student@subject.invalid"),2,3,factory);
    }
    static void status(AcceptAuth client,String body,int expected)throws Exception{
        var response=client.send(route,body);
        check(response.statusCode()==expected,"attempt POST expected "+expected+" got "+response.statusCode());
    }
    static long scalar(Connection c,String sql,long arg)throws SQLException{return VerifyEnrollments.scalar(c,sql,arg);}
    static void sql(Connection c,String sql,Object... args)throws SQLException{VerifyEnrollments.exec(c,sql,args);}
    static List<Integer> race(AcceptAuth first,String firstBody,AcceptAuth second,String secondBody)throws Exception{
        var gate=new CyclicBarrier(2);
        try(var pool=Executors.newFixedThreadPool(2)){
            var a=pool.submit(()->{gate.await();return first.send(route,firstBody).statusCode();});
            var b=pool.submit(()->{gate.await();return second.send(route,secondBody).statusCode();});
            return List.of(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS));
        }
    }
    static long field(String html,String name){
        var m=Pattern.compile("name=\""+name+"\" value=\"(\\d+)\"").matcher(html);
        check(m.find(),"missing "+name);return Long.parseLong(m.group(1));
    }
    static void fault(Connection c,String table,AcceptAuth client,String body)throws Exception{
        try(var s=c.createStatement()){
            s.execute("CREATE TRIGGER attempt_fixture_fail BEFORE INSERT ON "+table+" FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='fixture'");
            try{status(client,body,503);}finally{s.execute("DROP TRIGGER attempt_fixture_fail");}
        }
    }
    static void revokeDuringStart(Connection c,AcceptAuth student,String begin,String mutation,long id)throws Exception{
        c.setAutoCommit(false);
        try(var pool=Executors.newSingleThreadExecutor()){
            sql(c,mutation,id);
            var request=pool.submit(()->student.send(route,begin).statusCode());
            try{request.get(250,TimeUnit.MILLISECONDS);throw new AssertionError("request did not wait for eligibility lock");}
            catch(TimeoutException expected){c.commit();}
            check(request.get(20,TimeUnit.SECONDS)==403,"revocation wins");
        }finally{c.rollback();c.setAutoCommit(true);}
    }
    static java.net.http.HttpResponse<String> sendWithClient(AcceptAuth auth,String route,String form,String client)throws Exception{
        var builder=java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve(route)).header("X-Exam-Client",client);
        if(form!=null && form.contains("&photoJpeg="))builder.header("X-Exam-Evidence","1");
        if(form!=null) builder.header("Content-Type","application/x-www-form-urlencoded").POST(java.net.http.HttpRequest.BodyPublishers.ofString(form));
        return auth.http.send(builder.build(),java.net.http.HttpResponse.BodyHandlers.ofString());
    }
    static void browser(long id,long question,long correct,long wrong,AcceptAuth existing,String mode)throws Exception{
        if(!"1".equals(System.getenv("ATTEMPT_BROWSER")))return;
        var process=new ProcessBuilder("node","scripts/verify-attempt-browser.mjs",mode).redirectOutput(ProcessBuilder.Redirect.INHERIT).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try(var out=process.outputWriter()){
            String cookie=existing==null?"":",\"fixtureCookie\":\""+existing.id()+"\"";
            out.write("{\"base\":\""+AcceptAuth.base+"\",\"id\":"+id+",\"question\":"+question+",\"correct\":"+correct+",\"wrong\":"+wrong+",\"password\":\""+VerifyRoles.password+"\""+cookie+"}");
        }
        if(!process.waitFor(Set.of("--webcam-device","--exam-runtime").contains(mode)?180:90,TimeUnit.SECONDS)){
            var descendants=process.descendants().toList();
            process.destroyForcibly();
            descendants.forEach(ProcessHandle::destroyForcibly);
            throw new AssertionError("browser timeout "+mode);
        }
        check(process.exitValue()==0,"live browser");
    }
    static void verifyWarnings(Connection c,AcceptAuth client,AcceptAuth other,AcceptAuth teacher,long id)throws Exception{
        String route="student/proctoring/events", warnings="student/proctoring/warnings";
        String form=csrf(client)+"&attempt="+id;
        long exam=scalar(c,"SELECT exam_id FROM exam_attempts WHERE id=?",id);
        String legacy=dashboard(teacher,exam,"participants","&status=IN_PROGRESS");
        browser(exam,0,0,0,teacher,"--dashboard-check-legacy");
        check(legacy.contains("\"warningThreshold\":null"),"legacy snapshot has no forced threshold");
        var started=scalar(c,"SELECT TIMESTAMPDIFF(MICROSECOND,'2000-01-01',started_at) FROM exam_attempts WHERE id=?",id);
        sql(c,"UPDATE exam_attempts SET started_at='2000-01-01' WHERE id=?",id);
        try{
            check(client.send(route,form+"&code=TAB_HIDDEN&key="+UUID.randomUUID()).statusCode()==201,"old attempt still records event");
            check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",id)==0,"old attempt excluded");
        }finally{
            sql(c,"UPDATE exam_attempts SET started_at=TIMESTAMPADD(MICROSECOND,?,'2000-01-01') WHERE id=?",started,id);
        }
        String event=form+"&code=FULLSCREEN_EXIT&key=";
        for(int i=0;i<2;i++)check(client.send(route,event+UUID.randomUUID()).statusCode()==201,"below warning threshold");
        check(client.send(route,form+"&code=WINDOW_BLUR&key="+UUID.randomUUID()).statusCode()==201,"blur accepted");
        check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",id)==0,"no early warning");
        check(client.send(warnings+"/claim","csrf=wrong&attempt="+id).statusCode()==403,"claim requires CSRF");
        String third=event+UUID.randomUUID();
        try(var wire=new VerifyDashboardSocket(teacher,VerifyDashboardSocket.origin)){
            wire.expect("CONNECTED");
            wire.command("SUBSCRIBE",exam,"SUBSCRIBED");
            for(String table:List.of("notifications","proctoring_warnings")){
                long before=scalar(c,"SELECT COUNT(*) FROM notifications WHERE recipient_id=(SELECT student_id FROM exam_attempts WHERE id=?)",id);
                sql(c,"CREATE TRIGGER warn_fault BEFORE INSERT ON "+table+" FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='fixture'");
                try{check(client.send(route,third).statusCode()==503,"warning transaction failure");}
                finally{sql(c,"DROP TRIGGER warn_fault");}
                check(scalar(c,"SELECT COUNT(*) FROM notifications WHERE recipient_id=(SELECT student_id FROM exam_attempts WHERE id=?)",id)==before,"notification rollback");
            }
            try(var pool=Executors.newFixedThreadPool(2)){
                var race=pool.submit(()->client.send(route,third).statusCode());
                check(client.send(route,event+UUID.randomUUID()).statusCode()==201 && race.get()==201,"concurrent crossing");
                check(client.send(route,third).statusCode()==204 && client.send(route,event+UUID.randomUUID()).statusCode()==201,"retry and fifth event");
                wire.awaitTypes(id,Map.of("PROCTORING_EVENT_CREATED",3,"WARNING_CREATED",1));
                wire.quietBusiness();
                check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE observed_count=3 AND applied_limit=2 AND attempt_id=?",id)==1,"one threshold crossing");
                var claim=pool.submit(()->client.send(warnings+"/claim",form));
                var second=client.send(warnings+"/claim",form);
                var first=claim.get();
                check(Set.of(first.statusCode(),second.statusCode()).equals(Set.of(200,204)),"atomic claim");
                sql(c,"UPDATE proctoring_warnings SET claim_until=UTC_TIMESTAMP(3)-INTERVAL 1 SECOND WHERE attempt_id=?",id);
                var recovered=client.send(warnings+"/claim",form);
                check(recovered.statusCode()==200,"expired claim recoverable");
                String token=recovered.headers().firstValue("X-Warning-Claim").orElseThrow();
                check(client.send(warnings+"/ack",form+"&token="+token).statusCode()==204 && client.send(warnings+"/claim",form).statusCode()==204,"ack suppresses replay");
            }
            check(other.send(warnings+"/claim",csrf(other)+"&attempt="+id).statusCode()==404,"foreign attempt");
        }
        check(client.send(route,form+"&code=TAB_HIDDEN&key="+UUID.randomUUID()).statusCode()==201,"independent tab warning");
        check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",id)==2,"two independent rules");
        check(client.send(warnings,null).body().contains("FULLSCREEN_EXIT") && teacher.send("teacher/proctoring/warnings",null).body().contains("FULLSCREEN_EXIT"),"warning history");

        String reviewList="teacher/proctoring/reviews";
        String reviewDetail=reviewList+"/detail?attempt="+id;
        String submit=reviewList+"/submit";
        long eventId=scalar(c,"SELECT MIN(id) FROM proctoring_events WHERE attempt_id=?",id);
        String tokenReview="csrf="+AcceptAuth.csrf(teacher.send("teacher/account",null).body());
        String review=tokenReview+"&attempt="+id+"&event="+eventId+"&decision=FALSE_POSITIVE&reason=fixture";
        check(teacher.send(reviewList+"?status=pending",null).statusCode()==200,"review list JSP");
        var detail=teacher.send(reviewDetail,null);
        check(detail.statusCode()==200 && detail.body().contains("FULLSCREEN_EXIT"),"review detail JSP");
        check(client.send(submit,csrf(client)+"&attempt="+id).statusCode()==403,"student cannot review");
        check(teacher.send(submit,review.replace(tokenReview,"csrf=invalid")).statusCode()==403,"review CSRF");
        check(teacher.send(submit,review.replace("FALSE_POSITIVE","INVALIDATE_ATTEMPT")).statusCode()==400,"invalidation policy pending");
        sql(c,"CREATE TRIGGER review_fault BEFORE INSERT ON audit_logs FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='fixture'");
        try{check(teacher.send(submit,review).statusCode()==503,"review audit failure");}
        finally{sql(c,"DROP TRIGGER review_fault");}
        check(scalar(c,"SELECT COUNT(*) FROM violation_reviews WHERE related_event_id=?",eventId)==0,"review rollback");
        try(var pool=Executors.newFixedThreadPool(2)){
            var parallelReview=pool.submit(()->teacher.send(submit,review).statusCode());
            check(Set.of(teacher.send(submit,review).statusCode(),parallelReview.get()).equals(Set.of(302,409)),"review concurrency");
        }
        check(scalar(c,"SELECT COUNT(*) FROM audit_logs l JOIN violation_reviews v ON v.id=l.target_id WHERE l.target_type='violation_reviews' AND l.action_code='REVIEW_CREATED' AND v.related_event_id=?",eventId)==1,"one audited review");
        check(teacher.send(reviewDetail,null).body().contains("FALSE_POSITIVE"),"read back review");
        String teacherHistory="teacher/proctoring/warnings";
        sql(c,"UPDATE exams SET created_by=1 WHERE id=(SELECT exam_id FROM exam_attempts WHERE id=?)",id);
        try{
            check(teacher.send(reviewDetail,null).statusCode()==404 && teacher.send(submit,review).statusCode()==404,"foreign review denied");
            check(teacher.send(teacherHistory,null).body().contains("Chưa có nhắc nhở"),"other teacher cannot read warnings");}
        finally{sql(c,"UPDATE exams SET created_by=2 WHERE id=(SELECT exam_id FROM exam_attempts WHERE id=?)",id);}
        System.out.println("PASS warning thresholds, rollback, race, claim recovery, ack, ownership and history");
    }
    static AcceptAuth selection(Connection c,AcceptAuth teacher,AcceptAuth a,AcceptAuth parallel,AcceptAuth b,long student,long owner)throws Exception{
        String tc="csrf="+AcceptAuth.csrf(teacher.send("teacher/account",null).body());
        for(int i=100;i<150;i++){
            sql(c,"INSERT INTO questions(id,bank_id,author_id,question_type,difficulty,status) VALUES(?,1,2,'SINGLE_CHOICE','EASY','PUBLISHED')",i);
            sql(c,"INSERT INTO question_versions(id,question_id,version_no,content,explanation,default_points,created_by) VALUES(?,?,1,?,'KEY-5D',1,2)",i,i,"Source item "+i);
            sql(c,"INSERT INTO question_version_options(question_version_id,option_content,is_correct,display_order) VALUES(?,'A',1,1),(?,'B',0,2)",i,i);
        }
        sql(c,"INSERT INTO proctoring_policies(id,policy_name,created_by,warn_on_focus_loss,require_fullscreen,detect_paste,max_tab_switches,max_fullscreen_exits,max_parallel_sessions) VALUES(701,'Policy fixture',?,1,1,1,0,0,2)",owner);
        sql(c,"INSERT INTO proctoring_policies(id,policy_name,created_by,max_tab_switches,max_fullscreen_exits,max_parallel_sessions) VALUES(702,'Other owner',1,1,1,1)");
        String foreign=tc+"&action=create&subject=1&title=InvalidTemplate&duration=30&attempts=1&pass=50&policy=702";
        check(teacher.send("teacher/exams",foreign).statusCode()==404,"foreign policy rejected");
        check(scalar(c,"SELECT COUNT(*) FROM exams WHERE title='InvalidTemplate' AND created_by=?",owner)==0,"foreign policy rollback");
        for(boolean random:List.of(false,true)){
            String settings="&title=Selection&duration=30&attempts=2&pass=50&shuffleQuestions=on&shuffleOptions=on"+(random?"&policy=701":"");
            long exam=VerifyQuestionCatalog.save(teacher,"teacher/exams",tc+"&action=create&subject=1"+settings);
            sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) SELECT ?,id,1,id FROM question_versions WHERE id BETWEEN 100 AND ?",exam,random?148:138);
            int last=random?149:139;
            VerifyQuestionCatalog.save(teacher,"teacher/exams",VerifyExams.form(teacher,exam,tc)+"&action=add&version="+last+"&position="+last+"&points=1");
            if(random){
                String edit=VerifyExams.form(teacher,exam,tc)+"&action=edit"+settings+"&mode=RANDOM_PER_ATTEMPT&count=";
                for(int n:List.of(0,51))check(teacher.send("teacher/exams",edit+n).statusCode()==400,"invalid draw size");
                sql(c,"UPDATE exam_questions SET points=2 WHERE exam_id=? AND fixed_order=100",exam);
                check(teacher.send("teacher/exams",edit+40).statusCode()==400,"mixed weights");
                sql(c,"UPDATE exam_questions SET points=1 WHERE exam_id=?",exam);
                VerifyQuestionCatalog.save(teacher,"teacher/exams",edit+40);
                String custom=VerifyExams.form(teacher,exam,tc)+"&action=customizePolicy&policyName=Policy+fixture+copy&focus=on&fullscreen=on&paste=on&tabs=0&exits=2";
                check(teacher.send("teacher/exams",custom.replace("tabs=0","tabs=-1")).statusCode()==400,"negative policy limit");
                check(teacher.send("teacher/exams",custom.replace(tc,"csrf=bad")).statusCode()==403,"policy CSRF");
                check(a.send("teacher/exams",custom).statusCode()==403,"student cannot configure policies");
                sql(c,"CREATE TRIGGER policy_audit_fixture BEFORE INSERT ON audit_logs FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='fixture'");
                try{check(teacher.send("teacher/exams",custom).statusCode()==503,"policy audit failure");}
                finally{sql(c,"DROP TRIGGER policy_audit_fixture");}
                check(scalar(c,"SELECT COUNT(*) FROM proctoring_policies WHERE created_by=? AND policy_name='Policy fixture copy'",owner)==0,"new policy rolled back");
                VerifyQuestionCatalog.save(teacher,"teacher/exams",custom);
                check(scalar(c,"SELECT policy_id<>701 FROM exams WHERE id=?",exam)==1,"draft uses a new template");
            }
            VerifyQuestionCatalog.save(teacher,"teacher/exams",VerifyExams.form(teacher,exam,tc)+"&action=PUBLISHED");
            // Simulate a V10 publication in the existing regression fixture.
            sql(c,"UPDATE exams SET policy_snapshot_json=JSON_REMOVE(policy_snapshot_json,'$.enforcement') WHERE id=?",exam);
            for(long who:List.of(student,4L))sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) VALUES(?,?,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,?)",exam,who,owner);
            String begin="&action=start&exam="+exam+"&previous=0";
            if(random){fault(c,"attempt_questions",a,csrf(a)+begin);fault(c,"audit_logs",a,csrf(a)+begin);check(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE exam_id=?",exam)==0,"draw rollback");}
            check(race(a,csrf(a)+begin,parallel,csrf(parallel)+begin).equals(List.of(303,303)),"single draw for concurrent starts");
            status(b,csrf(b)+begin,303);
            for(var client:List.of(a,b)){
                long who=client==a?student:4L;
                long id=scalar(c,"SELECT id FROM exam_attempts WHERE student_id="+who+" AND exam_id=?",exam);
                check(scalar(c,"SELECT COUNT(DISTINCT v.question_id) FROM attempt_questions aq JOIN exam_questions x ON x.id=aq.exam_question_id JOIN question_versions v ON v.id=x.question_version_id WHERE x.exam_id="+exam+" AND v.id BETWEEN 100 AND "+(random?149:139)+" AND aq.attempt_id=?",id)==40,"distinct source members");
                if(!random && client==b && System.getenv("ONLINE_EXAM_WARNINGS_FROM_UTC")!=null){
                    check(client.send("student/proctoring/events",csrf(client)+"&attempt="+id+"&code=TAB_HIDDEN&key="+UUID.randomUUID()).statusCode()==409,"disabled signal");
                    check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",id)==0,"disabled rule has no warning");
                }
                if(random && client==b && System.getenv("ONLINE_EXAM_WARNINGS_FROM_UTC")!=null)
                    verifyWarnings(c,client,a,teacher,id);
                String page=route+"?action=take&id="+id;
                var html=client.send(page,null).body();
                check(html.split("Source item ",-1).length==41 && !html.contains("KEY-5D"),"student sees only assigned questions");
                var pattern=Pattern.compile("name=\\\"(?:option|question)\\\" value=\\\"[0-9]+\\\"");
                check(pattern.matcher(html).results().map(m->m.group()).toList().equals(pattern.matcher(client.send(page,null).body()).results().map(m->m.group()).toList()),"durable order");
                long qid=scalar(c,"SELECT MIN(id) FROM attempt_questions WHERE attempt_id=?",id);
                long key=scalar(c,"SELECT ord.option_id FROM attempt_option_orders ord JOIN question_version_options o ON o.id=ord.option_id WHERE ord.attempt_question_id=? AND o.is_correct=1",qid);
                String save=csrf(client)+"&action=save&id="+id+"&question="+qid+"&revision=0&option=";
                status(client,save+key,303);
                if(random){
                    long missing=scalar(c,"SELECT MIN(o.id) FROM question_version_options o JOIN exam_questions x ON x.question_version_id=o.question_version_id WHERE x.exam_id="+exam+" AND NOT EXISTS(SELECT 1 FROM attempt_questions aq WHERE aq.attempt_id=? AND aq.exam_question_id=x.id)",id);
                    status(client,save+missing,400);
                    if(client==a){
                        check(teacher.send("teacher/exams",VerifyExams.form(teacher,exam,tc)+"&action=edit"+settings.replace("&policy=701","")).statusCode()==409,"published policy edit rejected with live attempt");
                        sql(c,"UPDATE proctoring_policies SET max_tab_switches=99,warn_on_focus_loss=0 WHERE id=(SELECT policy_id FROM exams WHERE id=?)",exam);
                        check(scalar(c,"SELECT CAST(policy_snapshot_json->>'$.max_tab_switches' AS UNSIGNED)=0 FROM exams WHERE id=?",exam)==1,"published policy survives template change");
                        long wrong=scalar(c,"SELECT ord.option_id FROM attempt_option_orders ord JOIN question_version_options o ON o.id=ord.option_id WHERE ord.attempt_question_id=? AND o.is_correct=0",qid);
                        browser(id,qid,key,wrong,null,"--paper");
                        if("1".equals(System.getenv("ATTEMPT_BROWSER"))){
                            check(scalar(c,"SELECT COUNT(*) FROM attempt_sessions WHERE attempt_id=?",id)==2,"two profiles, shared tabs");
                            check(scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE attempt_id=? AND event_code='CONCURRENT_SESSION_DETECTED'",id)==1,"browser overlap recorded once");
                            String evaluated=teacher.send("teacher/proctoring/events?attempt="+id+"&code=TAB_HIDDEN",null).body();
                            check(evaluated.contains("vượt giới hạn 0") && evaluated.contains("Policy fixture copy"),"effective policy and threshold in HTTP history");
                            for(String code:List.of("TAB_HIDDEN","WINDOW_BLUR","FULLSCREEN_EXIT","COPY_ATTEMPT","PASTE_ATTEMPT"))
                                check(scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE event_code='"+code+"' AND attempt_id=?",id)>0,"browser event "+code);
                        }
                        check(parallel.send("logout",csrf(parallel)).statusCode()==302,"logout during draw");
                        parallel=VerifyRoles.login("student@subject.invalid");
                        if(System.getenv("ONLINE_EXAM_WARNINGS_FROM_UTC")!=null)
                            check(parallel.send("student/proctoring/warnings",null).body().contains("TAB_HIDDEN"),"history after fresh login");
                        status(parallel,csrf(parallel)+begin,303);
                        check(pattern.matcher(html).results().map(m->m.group()).toList().equals(pattern.matcher(parallel.send(page,null).body()).results().map(m->m.group()).toList()),"resume same subset after login");
                    }
                }
                if(!random && client==b && System.getenv("ONLINE_EXAM_WARNINGS_FROM_UTC")!=null){
                    check(client.send("student/proctoring/events",csrf(client)+"&attempt="+id+"&code=TAB_HIDDEN&key="+UUID.randomUUID()).statusCode()==409,"disabled signal");
                    check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",id)==0,"disabled rule has no warning");
                }
                if(random && client==b){
                    browser(id,qid,key,0,b,"--slow-submit");
                    if("1".equals(System.getenv("ATTEMPT_BROWSER")))check(scalar(c,"SELECT status='SUBMITTED' AND total_score=1 AND max_score=40 FROM exam_attempts WHERE id=?",id)==1,"browser submit during slow heartbeat");
                }
                status(client,csrf(client)+"&action=submit&id="+id,303);
                status(client,csrf(client)+"&action=submit&id="+id,303);
                check(scalar(c,"SELECT max_score=40 AND total_score=1 FROM exam_attempts WHERE id=?",id)==1,"grade only sampled rows");
                if(client==a){
                    status(client,csrf(client)+"&action=start&exam="+exam+"&previous="+id,303);
                    long retry=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=?",exam);
                    check(retry!=id && scalar(c,"SELECT COUNT(DISTINCT exam_question_id) FROM attempt_questions WHERE attempt_id=?",retry)==40,"new attempt samples once");
                    status(client,csrf(client)+"&action=submit&id="+retry,303);
                }
            }
            System.out.println("PASS "+(random?"RANDOM_PER_ATTEMPT":"FIXED")+" 40/50 two students, snapshot and grading");
        }
        verifyEnforcement(c,teacher,a,parallel,b,tc,false);
        verifyEnforcement(c,teacher,a,parallel,b,tc,true);
        if("1".equals(System.getenv("ATTEMPT_BROWSER"))){
            long uiExam=verifyExamUi(c,teacher,tc);
            browser(uiExam,0,0,0,a,"--policy-student");
            check(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE exam_id=? AND status='FORCED_SUBMITTED' AND penalty_score=2 AND total_score=GREATEST(0,raw_score-2)",uiExam)==1,"UI policy forced scoring");
            verifyRealtimeDashboard(c,teacher,a,parallel,b,tc);
        }
        return parallel;
    }
    static void verifyStudentExamLists(Connection c)throws Exception{
        for(int i=1;i<=12;i++){
            String title=String.format(Locale.ROOT,"Đề kiểm tra %02d",i);
            sql(c,"INSERT INTO exams(id,subject_id,created_by,title,status,duration_minutes,pass_percentage) VALUES(?,1,2,?,'PUBLISHED',20,50)",i+10,title);
            sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) VALUES(?,3,TIMESTAMPADD(MINUTE,?,UTC_TIMESTAMP(3)),UTC_TIMESTAMP(3)+INTERVAL 2 HOUR,2)",i+10,-100+i);
            sql(c,"INSERT INTO exam_attempts(exam_id,student_id,attempt_no,started_at,deadline_at,submitted_at,status) VALUES(?,3,1,TIMESTAMPADD(MINUTE,?,UTC_TIMESTAMP(3)),UTC_TIMESTAMP(3),TIMESTAMPADD(MINUTE,?,UTC_TIMESTAMP(3)),?)",
                i+10,-100+i,-50+i,i==1?"AUTO_SUBMITTED":"SUBMITTED");
        }
        sql(c,"INSERT INTO exams(id,subject_id,created_by,title,status,duration_minutes,pass_percentage) VALUES(31,1,2,'Upcoming fixture','PUBLISHED',20,50),(32,1,2,'Ended fixture','PUBLISHED',20,50),(33,1,2,'Other student fixture','PUBLISHED',20,50)");
        sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) VALUES(31,3,UTC_TIMESTAMP()+INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 2 HOUR,2),(32,3,UTC_TIMESTAMP()-INTERVAL 2 HOUR,UTC_TIMESTAMP()-INTERVAL 1 HOUR,2),(33,4,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,2)");
        sql(c,"INSERT INTO exam_attempts(exam_id,student_id,attempt_no,started_at,deadline_at,status) VALUES(33,4,1,UTC_TIMESTAMP(),UTC_TIMESTAMP()+INTERVAL 1 HOUR,'IN_PROGRESS')");
        var student=VerifyRoles.login("student@subject.invalid");
        var schedule=student.send("student/schedule",null);
        var body=schedule.body();
        check(schedule.statusCode()==200 && body.split("<article(?:\\s[^>]*)?>",-1).length==10
            && body.indexOf(">Đề kiểm tra 12</h3>") < body.indexOf(">Đề kiểm tra 04</h3>")
            && body.contains(">Đề kiểm tra 12</h3>") && body.contains("<option value=\"Đề kiểm tra 01\"></option>")
            && !body.contains(">Upcoming fixture</h3>") && !body.contains("<option value=\"Upcoming fixture\">")
            && !body.contains("Ended fixture") && !body.contains("Other student fixture"),
            "schedule defaults to open, newest first, 9 cards, scoped suggestions");
        check(body.contains(">Đang mở</span>") && body.contains("Đóng lúc") && body.contains("Kiểm tra và vào thi")
            && body.contains("<details class=\"schedule-conflict\">"),"localized schedule cards, deadline and collapsible conflicts");
        check(student.send("student/schedule?status=UPCOMING",null).body().contains(">Upcoming fixture</h3>"),"upcoming filter");
        check(student.send("student/schedule?status=ENDED",null).body().contains(">Ended fixture</h3>"),"ended filter");
        check(student.send("student/schedule?status=",null).body().contains(">Upcoming fixture</h3>"),"explicit all");
        check(student.send("student/schedule?status=OPEN&q=de+kiem+tra&page=2",null).body().contains(">Đề kiểm tra 01</h3>"),"accent-insensitive schedule search and page 2");
        var attempts=student.send("student/attempts",null);
        body=attempts.body();
        check(attempts.statusCode()==200 && body.split("<article>",-1).length==10
            && body.contains(">Đề kiểm tra 12</h2>") && body.indexOf(">Đề kiểm tra 12</h2>") < body.indexOf(">Đề kiểm tra 04</h2>")
            && body.contains("<option value=\"Đề kiểm tra 01\"></option>") && !body.contains("Other student fixture"),
            "history newest first, 9 cards, scoped suggestions");
        body=student.send("student/attempts?q=kiem+tra&status=SUBMITTED&page=2&focus=1",null).body();
        check(body.split("<article>",-1).length==3 && body.contains(">Đề kiểm tra 02</h2>") && body.contains("name=\"focus\" value=\"1\""),
            "filtered second page and focused return");
        check(student.send("student/attempts?q=de+kiem+tra&status=AUTO_SUBMITTED",null).body().contains(">Đề kiểm tra 01</h2>"),
            "history accent-insensitive search and auto-submission filter");
        System.out.println("PASS student exam lists default OPEN, newest first, scoped suggestions, status, accent-insensitive search and 9-card pages");
        browser(0,0,0,0,student,"--student-exam-lists");
        sql(c,"UPDATE exams SET result_release_mode='IMMEDIATE',attempt_score_policy='HIGHEST' WHERE id=11");
        sql(c,"UPDATE exam_attempts SET total_score=9,max_score=10,percentage=90,passed=1,graded_at=submitted_at WHERE exam_id=11 AND student_id=3");
        sql(c,"INSERT INTO exam_attempts(exam_id,student_id,attempt_no,started_at,deadline_at,submitted_at,status,total_score,max_score,percentage,passed,graded_at) VALUES(11,3,2,UTC_TIMESTAMP(3)-INTERVAL 15 MINUTE,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3),'SUBMITTED',6,10,60,1,UTC_TIMESTAMP(3))");
        body=student.send("student/attempts?q=kiem+tra+01&status=SUBMITTED",null).body();
        check(body.contains("6.00 / 10.00") && !body.contains("Kết quả được chọn"),"filtered history does not recalculate the chosen grade");
        body=student.send("student/attempts?q=kiem+tra+01&status=AUTO_SUBMITTED",null).body();
        check(body.contains("9.00 / 10.00") && body.contains("Kết quả được chọn"),"published chosen grade remains visible");
        var teacher=VerifyRoles.login("teacher@attempt.invalid");
        body=teacher.send("teacher/attempts",null).body();
        check(body.contains("Xem danh sách sinh viên") && !body.contains("student-exam-filters"),"teacher grouped history preserved");
        System.out.println("PASS filtered student history preserves chosen grade and teacher grouped history");
    }

    static long verifyExamUi(Connection c,AcceptAuth teacher,String tc)throws Exception{
            browser(0,0,0,0,teacher,"--policy-config");
            long uiExam=scalar(c,"SELECT id FROM exams WHERE created_by=? AND title='Policy UI fixture'",2);
            long fallback=scalar(c,"SELECT id FROM exams WHERE created_by=? AND title='Fallback UI fixture'",2);
            String addFixture="&action=add&position=1&points=1&version=1";
            VerifyExams.rollback(ConnectionFactory.fromEnvironment(),teacher,fallback,tc,addFixture,"SELECT COUNT(*) FROM exam_questions WHERE exam_id=?");
            VerifyExams.race(teacher,VerifyRoles.login("teacher@attempt.invalid"),fallback,addFixture);
            check(scalar(c,"SELECT COUNT(*) FROM audit_logs WHERE target_type='exams' AND target_id=? AND action_code='EXAM_ITEM_ADD'",fallback)==1,"one commit after rollback and concurrent writes");
            check(scalar(c,"SELECT COUNT(*) FROM exams WHERE created_by=? AND title='Policy UI fixture'",2)==1,"double click creates one draft");
            check(scalar(c,"SELECT COUNT(*) FROM exam_questions WHERE exam_id=? AND points=10 AND fixed_order=1",uiExam)==1,"UI question persisted");
            check(scalar(c,"SELECT COUNT(*) FROM exams WHERE id=? AND duration_minutes=33 AND status='PUBLISHED'",uiExam)==1,"UI config persisted");
            check(scalar(c,"SELECT COUNT(*) FROM audit_logs WHERE target_type='exams' AND target_id=? AND action_code='EXAM_ITEM_ADD'",uiExam)==2,"two question adds, two audits");
            System.out.println("PASS UX.1 MySQL persistence, double-click create, audit rollback and two independent teacher sessions");
            return uiExam;
    }
    static void realtimeStep(long exam,String step)throws Exception{
        var marker=java.nio.file.Path.of("target","rt-"+exam+"-"+step);
        var ack=marker.resolveSibling(marker.getFileName()+".ok");
        java.nio.file.Files.deleteIfExists(ack);
        java.nio.file.Files.writeString(marker,String.valueOf(System.currentTimeMillis()));
        for(int n=0;n<600 && !java.nio.file.Files.exists(ack);n++) Thread.sleep(100);
        check(java.nio.file.Files.exists(ack),"realtime browser "+step);
    }
    static Process startRealtimeBrowser(long exam,AcceptAuth teacher,String mode)throws Exception{
        var process=new ProcessBuilder("node","scripts/verify-dashboard-realtime.mjs").redirectOutput(ProcessBuilder.Redirect.INHERIT).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try(var out=process.outputWriter()){
            out.write("{\"base\":\""+AcceptAuth.base+"\",\"exam\":"+exam+",\"fixtureCookie\":\""+teacher.id()+"\",\"mode\":\""+mode+"\"}");
        }
        return process;
    }
    static void verifyRealtimeReloadAndLogout(long exam)throws Exception{
        var firstTeacher=VerifyRoles.login("teacher@attempt.invalid");
        String csrf="csrf="+AcceptAuth.csrf(firstTeacher.send("teacher/account",null).body());
        var proc=startRealtimeBrowser(exam,firstTeacher,"reload");
        try{
            realtimeStep(exam,"ready-logout");
            check(firstTeacher.send("logout",csrf).statusCode()==302,"external logout");
            realtimeStep(exam,"loggedout");

            var secondTeacher=VerifyRoles.login("teacher@attempt.invalid");
            java.nio.file.Files.writeString(java.nio.file.Path.of("target","rt-"+exam+"-cookie"),secondTeacher.id());
            realtimeStep(exam,"relogin");

            var vm=com.sun.tools.attach.VirtualMachine.attach(System.getenv("WS_FIXTURE_TOMCAT_PID"));
            String address;
            try{address=vm.startLocalManagementAgent();}finally{vm.detach();}
            try(var jmx=javax.management.remote.JMXConnectorFactory.connect(new javax.management.remote.JMXServiceURL(address))){
                var server=jmx.getMBeanServerConnection();
                var app=server.queryNames(new javax.management.ObjectName("Catalina:j2eeType=WebModule,*"),null).stream()
                    .filter(n->n.getKeyProperty("name").endsWith("/online-exam")).findFirst().orElseThrow();
                server.invoke(app,"reload",new Object[0],new String[0]);
            }
            var postReloadTeacher=VerifyRoles.login("teacher@attempt.invalid");
            java.nio.file.Files.writeString(java.nio.file.Path.of("target","rt-"+exam+"-postcookie"),postReloadTeacher.id());
            realtimeStep(exam,"reloaded");
            check(proc.waitFor(90,TimeUnit.SECONDS) && proc.exitValue()==0,"realtime reload+logout browser");
        }finally{proc.destroyForcibly();}
    }
    static void verifyRealtimeDashboard(Connection c,AcceptAuth teacher,AcceptAuth a,AcceptAuth parallel,AcceptAuth b,String tc)throws Exception{
        String settings="&subject=1&title=%3Cimg%20src%3Dx%20onerror%3Dwindow.__xss%3D1%3E%20RT&duration=30&attempts=3&pass=50&policy=701";
        long exam=VerifyQuestionCatalog.save(teacher,"teacher/exams",tc+"&action=create"+settings);
        sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) SELECT ?,id,1,id FROM question_versions WHERE id BETWEEN 100 AND 149",exam);
        VerifyQuestionCatalog.save(teacher,"teacher/exams",VerifyExams.form(teacher,exam,tc)+"&action=edit"+settings+"&mode=RANDOM_PER_ATTEMPT&count=40");
        VerifyQuestionCatalog.save(teacher,"teacher/exams",VerifyExams.form(teacher,exam,tc)+"&action=customizePolicy&policyName=RealtimePolicy&focus=on&tabs=2&fullscreen=on&exits=0");
        VerifyQuestionCatalog.save(teacher,"teacher/exams",VerifyExams.form(teacher,exam,tc)+"&action=enforcement&enforced=on&limit=3&penalty=5");
        VerifyQuestionCatalog.save(teacher,"teacher/exams",VerifyExams.form(teacher,exam,tc)+"&action=PUBLISHED");
        sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,max_attempts_override,assigned_by) VALUES(?,3,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,3,2),(?,4,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,3,2)",exam,exam);
        var proc=startRealtimeBrowser(exam,teacher,"business");
        try{
            realtimeStep(exam,"ready");
            String pubParams="&scope=PUBLIC&target="+exam+"&confirmOverlap=yes&opens=2090-01-01T09:00&closes=2090-01-01T12:00";
            VerifyQuestionCatalog.save(teacher,"teacher/exams",VerifyExams.form(teacher,exam,tc)+"&action=assign"+pubParams);
            realtimeStep(exam,"public-on");
            VerifyQuestionCatalog.save(teacher,"teacher/exams",VerifyExams.form(teacher,exam,tc)+"&action=cancel"+pubParams);
            realtimeStep(exam,"public-off");

            String ta=csrf(a), tp=csrf(parallel), tb=csrf(b);
            status(a,ta+"&action=start&exam="+exam+"&previous=0",303);
            long aid=scalar(c,"SELECT id FROM exam_attempts WHERE student_id=3 AND exam_id=?",exam);
            realtimeStep(exam,"started");

            long lastQ=0;
            try(var p=c.prepareStatement("SELECT aq.id,o.id FROM attempt_questions aq JOIN attempt_option_orders ord ON ord.attempt_question_id=aq.id JOIN question_version_options o ON o.id=ord.option_id AND o.is_correct=1 WHERE aq.attempt_id=? ORDER BY aq.id LIMIT 5")){
                p.setLong(1,aid);
                try(var r=p.executeQuery()){while(r.next()){
                    long q=r.getLong(1); lastQ=q;
                    long rev=scalar(c,"SELECT COALESCE(MAX(id),0) FROM audit_logs WHERE target_type='attempt_questions' AND target_id=?",q);
                    status(a,ta+"&action=save&id="+aid+"&revision="+rev+"&question="+q+"&option="+r.getLong(2),303);
                }}
            }
            realtimeStep(exam,"saved-burst");

            long clearRev=scalar(c,"SELECT COALESCE(MAX(id),0) FROM audit_logs WHERE target_type='attempt_questions' AND target_id=?",lastQ);
            status(a,ta+"&action=save&id="+aid+"&revision="+clearRev+"&question="+lastQ,303);
            realtimeStep(exam,"cleared-answer");

            check(a.send(heartbeat,ta+"&attempt="+aid).statusCode()==204,"rt heartbeat");
            realtimeStep(exam,"heartbeat");
            check(parallel.send(heartbeat,tp+"&attempt="+aid).statusCode()==204,"rt concurrent heartbeat");
            realtimeStep(exam,"concurrent");
            sql(c,"UPDATE attempt_sessions SET opened_at=UTC_TIMESTAMP(3)-INTERVAL 2 MINUTE,last_seen_at=UTC_TIMESTAMP(3)-INTERVAL 91 SECOND WHERE attempt_id=?",aid);
            realtimeStep(exam,"timeout");
            check(a.send(heartbeat,ta+"&attempt="+aid).statusCode()==204,"rt reconnect heartbeat");
            realtimeStep(exam,"reconnected");

            status(b,tb+"&action=start&exam="+exam+"&previous=0",303);
            long bid=scalar(c,"SELECT id FROM exam_attempts WHERE student_id=4 AND exam_id=?",exam);
            realtimeStep(exam,"second-started");
            status(a,ta+"&action=submit&id="+aid,303);
            realtimeStep(exam,"manual-submitted");

            sql(c,"UPDATE exam_attempts SET started_at=UTC_TIMESTAMP()-INTERVAL 2 MINUTE,deadline_at=UTC_TIMESTAMP()-INTERVAL 1 SECOND WHERE id=?",bid);
            realtimeStep(exam,"auto-submitted");

            status(a,ta+"&action=start&exam="+exam+"&previous="+aid,303);
            long aid2=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE student_id=3 AND exam_id=?",exam);
            realtimeStep(exam,"go-offline");
            // While teacher dashboard is offline: student heartbeat, 2 saves, 3 warnings -> FORCED_SUBMITTED
            check(a.send(heartbeat,ta+"&attempt="+aid2).statusCode()==204,"student heartbeat unaffected by teacher WS offline");
            try(var p=c.prepareStatement("SELECT aq.id,o.id FROM attempt_questions aq JOIN attempt_option_orders ord ON ord.attempt_question_id=aq.id JOIN question_version_options o ON o.id=ord.option_id AND o.is_correct=1 WHERE aq.attempt_id=? ORDER BY aq.id LIMIT 2")){
                p.setLong(1,aid2);
                try(var r=p.executeQuery()){while(r.next()){
                    long q=r.getLong(1);
                    long rev=scalar(c,"SELECT COALESCE(MAX(id),0) FROM audit_logs WHERE target_type='attempt_questions' AND target_id=?",q);
                    status(a,ta+"&action=save&id="+aid2+"&revision="+rev+"&question="+q+"&option="+r.getLong(2),303);
                }}
            }
            for(int i=0;i<3;i++) check(a.send("student/proctoring/events",ta+"&attempt="+aid2+"&code=FULLSCREEN_EXIT&key="+UUID.randomUUID()).statusCode()==201,"offline forced trigger");
            check(scalar(c,"SELECT status='FORCED_SUBMITTED' AND raw_score=2 AND penalty_score=5 AND total_score=0 FROM exam_attempts WHERE id=?",aid2)==1,"offline forced persisted");
            realtimeStep(exam,"go-online");

            try{
                sql(c,"UPDATE exams SET created_by=1 WHERE id=?",exam);
                realtimeStep(exam,"ownership-revoked");
            }finally{
                sql(c,"UPDATE exams SET created_by=2 WHERE id=?",exam);
            }
            realtimeStep(exam,"fault-setup");
            check(proc.waitFor(120,TimeUnit.SECONDS) && proc.exitValue()==0,"realtime business+fault browser");
        }finally{proc.destroyForcibly();}
    }
    static String dashboard(AcceptAuth teacher,long exam,String view,String filters)throws Exception {
        long start=System.nanoTime();
        var reply=teacher.send("teacher/proctoring/dashboard/"+view+"?examId="+exam+filters,null);
        check(reply.statusCode()==200 && reply.headers().firstValue("Cache-Control").orElse("").contains("no-store"),"dashboard "+view+" "+reply.statusCode());
        System.out.printf("Dashboard %s HTTP %d ms%n",view,(System.nanoTime()-start)/1_000_000);
        return reply.body().replace(": ",":");
    }
    // File markers synchronize one open teacher browser with the existing student fixture.
    static void dashboardStep(long exam,String step) throws Exception {
        var marker=java.nio.file.Path.of("target","dashboard-"+exam+"-"+step);
        var ack=marker.resolveSibling(marker.getFileName()+".ok");
        java.nio.file.Files.deleteIfExists(ack);
        java.nio.file.Files.writeString(marker,String.valueOf(System.currentTimeMillis()));
        for(int n=0;n<400 && !java.nio.file.Files.exists(ack);n++) Thread.sleep(100);
        check(java.nio.file.Files.exists(ack),"teacher browser "+step);
    }
    static void verifyEnforcement(Connection c,AcceptAuth teacher,AcceptAuth a,AcceptAuth parallel,AcceptAuth b,String tc,boolean random)throws Exception{
        String settings="&subject=1&title="+(random?"EnforcementRandom":"Enforcement")+"&duration=30&attempts=1&pass=50&policy=701";
        long exam=VerifyQuestionCatalog.save(teacher,"teacher/exams",tc+"&action=create"+settings);
        browser(exam,0,0,0,teacher,"--dashboard-check-empty");
        check(dashboard(teacher,exam,"summary","").contains("\"assignedStudentCount\":0"),"empty dashboard");
        sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) SELECT ?,id,1,id FROM question_versions WHERE id BETWEEN 100 AND ?",exam,random?149:139);
        if(random)VerifyQuestionCatalog.save(teacher,"teacher/exams",VerifyExams.form(teacher,exam,tc)+"&action=edit"+settings+"&mode=RANDOM_PER_ATTEMPT&count=40");
        VerifyQuestionCatalog.save(teacher,"teacher/exams",VerifyExams.form(teacher,exam,tc)+"&action=customizePolicy&policyName=Threshold&focus=on&tabs=2&fullscreen=on&exits=0");
        VerifyQuestionCatalog.save(teacher,"teacher/exams",VerifyExams.form(teacher,exam,tc)+"&action=enforcement&enforced=on&limit=3&penalty=5");
        try(var wire=new VerifyDashboardSocket(teacher,VerifyDashboardSocket.origin)){
            wire.expect("CONNECTED");
            wire.command("SUBSCRIBE",exam,"SUBSCRIBED");
            VerifyQuestionCatalog.save(teacher,"teacher/exams",VerifyExams.form(teacher,exam,tc)+"&action=PUBLISHED");
            wire.expect("EXAM_UPDATED");
            for(String action:List.of("assign","cancel")){
                String params="&scope=PUBLIC&target="+exam+"&confirmOverlap=yes&opens=2090-01-01T09:00&closes=2090-01-01T12:00";
                String body=VerifyExams.form(teacher,exam,tc)+"&action="+action+params;
                if(random && action.equals("cancel")){
                    var marker=java.nio.file.Path.of(System.getenv("WS_FIXTURE_MARKER"));
                    var ready=java.nio.file.Path.of(marker+".full");
                    java.nio.file.Files.writeString(marker,"saturate");
                    long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(6);
                    while(!java.nio.file.Files.exists(ready)){
                        check(System.nanoTime()<until,"delivery queue saturated");Thread.sleep(25);
                    }
                    try{
                        VerifyQuestionCatalog.save(teacher,"teacher/exams",body);
                        wire.expect("CLOSED");
                    }finally{java.nio.file.Files.deleteIfExists(ready);}
                }else{
                    VerifyQuestionCatalog.save(teacher,"teacher/exams",body);
                    wire.expect("EXAM_UPDATED");
                }
                check(scalar(c,"SELECT COUNT(*) FROM exam_public_assignments WHERE exam_id=?",exam)==(action.equals("assign")?1:0),"public change committed");
            }
        }
        for(var client:List.of(a,b)){
            int student=client==a?3:4, correct=client==a?25:3;
            sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) VALUES(?,?,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,2)",exam,student);
            boolean live=!random && client==b && "1".equals(System.getenv("ATTEMPT_BROWSER"));
            var observer=live ? CompletableFuture.runAsync(()->{
                try {browser(exam,0,0,0,teacher,"--dashboard-live");}
                catch(Exception ex){throw new CompletionException(ex);}
            }) : null;
            if(live)dashboardStep(exam,"assigned");
            try(var wire=new VerifyDashboardSocket(teacher,VerifyDashboardSocket.origin)){
                wire.expect("CONNECTED");
                wire.command("SUBSCRIBE",exam,"SUBSCRIBED");
                String token=csrf(client);
                status(client,token+"&action=start&exam="+exam+"&previous=0",303);
                long id=scalar(c,"SELECT id FROM exam_attempts WHERE student_id="+student+" AND exam_id=?",exam);
                wire.expect("ATTEMPT_STARTED");
                if(!random && client==a)verifyContactHints(c,wire,client,parallel,teacher,token,exam,id);
                if(!random && client==a)verifyClearHint(c,wire,client,teacher,token,exam,id);
                int before=wire.progressHints.get();
                try(var p=c.prepareStatement("SELECT aq.id,o.id FROM attempt_questions aq JOIN attempt_option_orders ord ON ord.attempt_question_id=aq.id JOIN question_version_options o ON o.id=ord.option_id AND o.is_correct=1 WHERE aq.attempt_id=? ORDER BY aq.id LIMIT ?")){
                    p.setLong(1,id);p.setInt(2,correct);
                    try(var r=p.executeQuery()){while(r.next()){
                        long q=r.getLong(1);
                        long rev=scalar(c,"SELECT COALESCE(MAX(id),0) FROM audit_logs WHERE target_type='attempt_questions' AND target_id=?",q);
                        status(client,token+"&action=save&id="+id+"&revision="+rev+"&question="+q+"&option="+r.getLong(2),303);
                    }}
                }
                if(random && client==a)browser(exam,0,0,0,teacher,"--dashboard-check-random");
                wire.expect("ATTEMPT_PROGRESS_UPDATED");
                if(live)dashboardStep(exam,"saved");
                String progress=dashboard(teacher,exam,"participants","&status=IN_PROGRESS");
                check(progress.contains("\"progressPercent\":"+(correct==25?"62.5":"7.5")) && progress.contains("\"warningThreshold\":3"),"snapshot percent and V11 threshold");
                check(progress.contains("\"totalQuestionCount\":40") && progress.contains("\"answeredQuestionCount\":"+correct),"dashboard snapshot progress");
                String path="student/proctoring/events", form=token+"&attempt="+id;
                for(int i=1;i<=4;i++){
                    check(client.send(path,form+"&code=TAB_HIDDEN&key="+UUID.randomUUID()).statusCode()==201,"tab event");
                    check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",id)==Math.max(0,i-2),"repeated warning");
                }
                if(live)dashboardStep(exam,"warned");
                wire.awaitTypes(id,Map.of("WARNING_CREATED",2,"PROCTORING_EVENT_CREATED",4));
                System.out.printf("WS exam %d: %d saves, %d progress frames received so far, max post-commit observation to receipt %d ms%n",
                        exam,correct,wire.progressHints.get()-before,wire.maxLatencyMs.get());
                String trigger=form+"&code=FULLSCREEN_EXIT&key="+UUID.randomUUID();
                sql(c,"CREATE TRIGGER force_fault BEFORE INSERT ON audit_logs FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='fixture'");
                try{check(client.send(path,trigger).statusCode()==503,"audit failure");}finally{sql(c,"DROP TRIGGER force_fault");}
                check(scalar(c,"SELECT status='IN_PROGRESS' AND graded_at IS NULL FROM exam_attempts WHERE id=?",id)==1,"grade rollback");
                if(!random && client==a){
                    wire.quietBusiness();
                    for(String table:List.of("proctoring_events","notifications","proctoring_warnings","exam_attempts")){
                        String operation=table.equals("exam_attempts")?"UPDATE":"INSERT";
                        sql(c,"CREATE TRIGGER broadcast_fault BEFORE "+operation+" ON "+table+" FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='fixture'");
                        try{
                            check(client.send(path,trigger).statusCode()==503,"rollback "+table);
                            wire.quietBusiness();
                        }finally{sql(c,"DROP TRIGGER broadcast_fault");}
                    }
                    verifyCommitBarrier(c,wire,client,path,trigger,id);
                }else if(!random && client==b && "1".equals(System.getenv("ATTEMPT_BROWSER"))){
                    long qid=scalar(c,"SELECT MIN(id) FROM attempt_questions WHERE attempt_id=?",id);
                    browser(id,qid,0,0,b,"--force");
                }else try(var pool=Executors.newFixedThreadPool(2)){
                    var first=pool.submit(()->client.send(path,trigger).statusCode());
                    check(Set.of(client.send(path,trigger).statusCode(),first.get()).equals(Set.of(201,204)),"force retry");
                }
                wire.awaitTypes(id,Map.of("WARNING_CREATED",1,"PROCTORING_EVENT_CREATED",1,"ATTEMPT_FORCED_SUBMITTED",1));
                check(scalar(c,"SELECT status='FORCED_SUBMITTED' AND raw_score="+correct+" AND total_score="+Math.max(0,correct-5)+" AND max_score=40 AND penalty_score=5 AND trigger_warning_id IS NOT NULL FROM exam_attempts WHERE id=?",id)==1,"forced score");
                check(dashboard(teacher,exam,"participants","&status=FORCED_SUBMITTED&warned=true").contains("\"warningCount\":3"),"forced dashboard warning count after retry");
                check(dashboard(teacher,exam,"events","&pageSize=1").contains("\"hasMore\":true"),"dashboard event page");
                if(live)dashboardStep(exam,"forced");
                long accepted=scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE attempt_id=?",id);
                long notices=scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",id);
                dashboard(teacher,exam,"summary","");
                dashboard(teacher,exam,"participants","");
                dashboard(teacher,exam,"events","");
                check(scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE attempt_id=?",id)==accepted
                        && scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",id)==notices
                        && scalar(c,"SELECT total_score FROM exam_attempts WHERE id=?",id)==Math.max(0,correct-5),"dashboard preserves events, warnings and score");
                var lateSave=client.send(route,token+"&action=save&id="+id+"&revision=0&question=1");
                check(lateSave.statusCode()==409 && lateSave.headers().firstValue("X-Attempt-State").orElse("").equals("FORCED_SUBMITTED") && lateSave.body().contains("ngưỡng cảnh báo"),"late save returns terminal page");
                status(client,token+"&action=submit&id="+id,303);
                check(client.send(route+"?action=take&id="+id,null).body().contains("ngưỡng cảnh báo"),"terminal page");
                check(teacher.send("teacher/proctoring/reviews/detail?attempt="+id,null).body().contains("Điểm gốc / trừ / cuối"),"teacher forced result");
                if(client==b){
                    if(!random)browser(id,0,0,0,teacher,"--force-review");
                    long event=scalar(c,"SELECT w.source_event_id FROM exam_attempts a JOIN proctoring_warnings w ON w.id=a.trigger_warning_id WHERE a.id=?",id);
                    check(teacher.send("teacher/proctoring/reviews/submit",tc+"&decision=FALSE_POSITIVE&reason=fixture&attempt="+id+"&event="+event).statusCode()==302,"review forced result");
                    check(scalar(c,"SELECT raw_score=3 AND penalty_score=5 AND total_score=0 FROM exam_attempts WHERE id=?",id)==1,"review preserves penalty");
                    wire.awaitTypes(id,Map.of("REVIEW_UPDATED",1));
                    if(live){dashboardStep(exam,"reviewed");observer.get(60,TimeUnit.SECONDS);}
                }
            }
        }
        if(!random)verifyFinishRaces(c,a,parallel,teacher,exam);
        else verifyParallelHints(c,teacher,a,b,exam);
        System.out.println("PASS repeated warnings, forced finish, duplicate race, rollback and penalty floor");
    }
    static void verifyParallelHints(Connection c,AcceptAuth teacher,AcceptAuth a,AcceptAuth b,long exam)throws Exception{
        sql(c,"UPDATE exam_student_assignments SET max_attempts_override=2 WHERE exam_id=?",exam);
        try(var pool=Executors.newFixedThreadPool(2);var wire=new VerifyDashboardSocket(teacher,VerifyDashboardSocket.origin)){
            wire.expect("CONNECTED");
            wire.command("SUBSCRIBE",exam,"SUBSCRIBED");
            var gate=new CyclicBarrier(2);
            var tasks=new ArrayList<Future<?>>();
            for(var student:List.of(a,b)){
                int user=student==a?3:4;
                tasks.add(pool.submit(()->{
                    try(var db=ConnectionFactory.fromEnvironment().open()){
                        String token=csrf(student);
                        long prior=scalar(db,"SELECT MAX(id) FROM exam_attempts WHERE exam_id="+exam+" AND student_id=?",user);
                        status(student,token+"&action=start&exam="+exam+"&previous="+prior,303);
                        long id=scalar(db,"SELECT MAX(id) FROM exam_attempts WHERE exam_id="+exam+" AND student_id=?",user);
                        long q=scalar(db,"SELECT MIN(id) FROM attempt_questions WHERE attempt_id=?",id);
                        long opt=scalar(db,"SELECT MIN(option_id) FROM attempt_option_orders WHERE attempt_question_id=?",q);
                        gate.await(15,TimeUnit.SECONDS);
                        status(student,token+"&action=save&id="+id+"&revision=0&question="+q+"&option="+opt,303);
                        gate.await(15,TimeUnit.SECONDS);
                        check(student.send(heartbeat,token+"&attempt="+id).statusCode()==204,"parallel heartbeat");
                        gate.await(15,TimeUnit.SECONDS);
                        check(student.send("student/proctoring/events",token+"&attempt="+id+"&code=FULLSCREEN_EXIT&key="+UUID.randomUUID()).statusCode()==201,"parallel warning");
                        status(student,token+"&action=submit&id="+id,303);
                    }
                    return null;
                }));
            }
            for(var task:tasks)task.get(40,TimeUnit.SECONDS);
            var ended=new HashSet<Long>();
            for(int i=0;i<20 && ended.size()<2;i++){
                String msg=wire.replies.poll(6,TimeUnit.SECONDS);
                check(msg!=null,"both students delivered terminal hints");
                if(msg.contains("ATTEMPT_SUBMITTED")){
                    var id=Pattern.compile("\"attemptId\":(\\d+)").matcher(msg);
                    check(id.find(),"terminal attempt ID");
                    ended.add(Long.parseLong(id.group(1)));
                }
            }
            check(ended.size()==2,"independent terminal hints");
        }
    }
    static void verifyClearHint(Connection c,VerifyDashboardSocket wire,AcceptAuth client,AcceptAuth teacher,String token,long exam,long id)throws Exception{
        long q=scalar(c,"SELECT MIN(id) FROM attempt_questions WHERE attempt_id=?",id);
        long option=scalar(c,"SELECT MIN(option_id) FROM attempt_option_orders WHERE attempt_question_id=?",q);
        String save=token+"&action=save&id="+id+"&question="+q+"&revision=";
        wire.command("UNSUBSCRIBE",exam,"UNSUBSCRIBED");
        long start=System.nanoTime();
        status(client,save+"0&option="+option,303);
        long without=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
        long baseline=scalar(c,"SELECT MAX(id) FROM audit_logs WHERE target_type='attempt_questions' AND target_id=?",q);
        status(client,save+baseline,303);
        wire.command("SUBSCRIBE",exam,"SUBSCRIBED");
        baseline=scalar(c,"SELECT MAX(id) FROM audit_logs WHERE target_type='attempt_questions' AND target_id=?",q);
        start=System.nanoTime();
        status(client,save+baseline+"&option="+option,303);
        System.out.printf("WS sample autosave HTTP without/with subscriber %d/%d ms%n",without,TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start));
        wire.expect("ATTEMPT_PROGRESS_UPDATED");
        status(client,save+"0&option="+option,303);
        AcceptAuth.require(wire.replies.poll(900,TimeUnit.MILLISECONDS)==null,"unchanged save produced hint");
        long rev=scalar(c,"SELECT MAX(id) FROM audit_logs WHERE target_type='attempt_questions' AND target_id=?",q);
        status(client,save+rev,303);
        wire.expect("ATTEMPT_PROGRESS_UPDATED");
        check(dashboard(teacher,exam,"participants","").contains("\"answeredQuestionCount\":0"),"cleared progress");
    }
    static void verifyContactHints(Connection c,VerifyDashboardSocket wire,AcceptAuth client,AcceptAuth peer,
            AcceptAuth teacher,String token,long exam,long id)throws Exception{
        String body="&attempt="+id;
        check(client.send(heartbeat,token+body).statusCode()==204,"initial contact");
        wire.expect("CONNECTION_STATUS_CHANGED");
        check(client.send(heartbeat,token+body).statusCode()==204,"refresh contact");
        wire.expect("HEARTBEAT_UPDATED");
        check(peer.send(heartbeat,csrf(peer)+body).statusCode()==204,"second contact");
        wire.awaitTypes(id,Map.of("CONCURRENT_SESSION_CHANGED",1,"CONNECTION_STATUS_CHANGED",1));
        sql(c,"UPDATE attempt_sessions SET opened_at=UTC_TIMESTAMP(3)-INTERVAL 2 MINUTE,last_seen_at=UTC_TIMESTAMP(3)-INTERVAL 91 SECOND WHERE attempt_id=?",id);
        long start=System.nanoTime();
        wire.awaitTypes(id,Map.of("CONNECTION_STATUS_CHANGED",2));
        check(dashboard(teacher,exam,"participants","").contains("DISCONNECTED"),"silent timeout REST");
        System.out.println("PASS silent timeout after aging test sessions: "+TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start)+" ms");
        check(client.send(heartbeat,token+body).statusCode()==204,"resume after timeout");
        wire.expect("CONNECTION_STATUS_CHANGED");
    }
    static void verifyTimeoutRace(Connection c,VerifyDashboardSocket wire,AcceptAuth client,
            AcceptAuth teacher,String token,long exam,long id)throws Exception{
        String body="&attempt="+id;
        // Synchronize a real heartbeat with the next 7C sweep inside the session close.
        try(var st=c.createStatement();var pool=Executors.newSingleThreadExecutor()){
            st.execute("SELECT GET_LOCK('contact_gate',2)");
            st.execute("CREATE TRIGGER timeout_barrier BEFORE UPDATE ON attempt_sessions FOR EACH ROW BEGIN IF NEW.attempt_id="+id+" AND OLD.closed_at IS NULL AND NEW.close_reason='TIMEOUT' THEN DO GET_LOCK('timeout_reached',2); DO GET_LOCK('contact_gate',10); DO RELEASE_LOCK('contact_gate'); DO RELEASE_LOCK('timeout_reached'); END IF; END");
            try{
                sql(c,"UPDATE attempt_sessions SET opened_at=UTC_TIMESTAMP(3)-INTERVAL 2 MINUTE,last_seen_at=UTC_TIMESTAMP(3)-INTERVAL 91 SECOND WHERE closed_at IS NULL AND attempt_id=?",id);
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(45);
                while(scalar(c,"SELECT IS_USED_LOCK('timeout_reached') IS NOT NULL AND ?>0",id)==0){
                    check(System.nanoTime()<until,"timeout scanner reached barrier");Thread.sleep(100);
                }
                var beat=pool.submit(()->client.send(heartbeat,token+body).statusCode());
                try{beat.get(200,TimeUnit.MILLISECONDS);throw new AssertionError("heartbeat should wait on timeout");}
                catch(TimeoutException expected){st.execute("SELECT RELEASE_LOCK('contact_gate')");}
                check(beat.get()==204,"heartbeat recovered across timeout lock");
                wire.awaitTypes(id,Map.of("CONNECTION_STATUS_CHANGED",2));
                check(dashboard(teacher,exam,"participants","").contains("\"CONNECTED\""),"REST after timeout race");
            }finally{
                st.execute("SELECT RELEASE_LOCK('contact_gate')");
                st.execute("DROP TRIGGER timeout_barrier");
            }
        }
    }
    static void verifyCommitBarrier(Connection c,VerifyDashboardSocket wire,AcceptAuth client,String path,String trigger,long id)throws Exception{
        try(var st=c.createStatement()){
            st.execute("SELECT GET_LOCK('broadcast_gate',5)");
            st.execute("CREATE TRIGGER broadcast_barrier BEFORE INSERT ON audit_logs FOR EACH ROW BEGIN DO GET_LOCK('broadcast_reached',1); DO GET_LOCK('broadcast_gate',15); DO RELEASE_LOCK('broadcast_gate'); DO RELEASE_LOCK('broadcast_reached'); END");
            try(var pool=Executors.newSingleThreadExecutor()){
                var request=pool.submit(()->client.send(path,trigger).statusCode());
                try{
                    long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
                    while(scalar(c,"SELECT IS_USED_LOCK('broadcast_reached') IS NOT NULL AND ?>0",id)==0){
                        check(System.nanoTime()<until,"transaction reached audit barrier");Thread.sleep(25);
                    }
                    check(scalar(c,"SELECT status='IN_PROGRESS' FROM exam_attempts WHERE id=?",id)==1,"uncommitted grade hidden");
                    wire.quietBusiness();
                }finally{st.execute("SELECT RELEASE_LOCK('broadcast_gate')");}
                check(request.get()==201,"barrier request committed");
            }finally{st.execute("DROP TRIGGER broadcast_barrier");}
        }
    }
    static void verifyFinishRaces(Connection c,AcceptAuth client,AcceptAuth parallel,AcceptAuth teacher,long exam)throws Exception {
        String token=csrf(client), peerToken=csrf(parallel), events="student/proctoring/events";
        long previous=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE student_id=3 AND exam_id=?",exam);
        status(client,token+"&action=start&exam="+exam+"&previous="+previous,409);
        sql(c,"UPDATE exam_student_assignments SET max_attempts_override=8 WHERE student_id=3 AND exam_id=?",exam);
        for(String mode:List.of("save","submit","timeout","distinct","lost","disabled")){
            if(mode.equals("disabled")){
                // Scratch-only versioned policy with enforcement switched off.
                sql(c,"UPDATE exams SET policy_snapshot_json=JSON_SET(policy_snapshot_json,'$.enforcement.enabled',0) WHERE id=?",exam);
            }
            status(client,token+"&action=start&exam="+exam+"&previous="+previous,303);
            long id=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE student_id=3 AND exam_id=?",exam);
            previous=id;
            if(mode.equals("disabled"))browser(exam,0,0,0,teacher,"--dashboard-check-disabled");
            String form=token+"&attempt="+id+"&code=FULLSCREEN_EXIT&key=";
            for(int i=0;i<2;i++)check(client.send(events,form+UUID.randomUUID()).statusCode()==201,"race setup");
            long qid=scalar(c,"SELECT MIN(id) FROM attempt_questions WHERE attempt_id=?",id);
            long key=scalar(c,"SELECT ord.option_id FROM attempt_option_orders ord JOIN question_version_options o ON o.id=ord.option_id WHERE o.is_correct=1 AND ord.attempt_question_id=?",qid);
            String save=token+"&action=save&id="+id+"&revision=0&question="+qid+"&option="+key;
            try(var wire=new VerifyDashboardSocket(teacher,VerifyDashboardSocket.origin)){
                wire.expect("CONNECTED");
                wire.command("SUBSCRIBE",exam,"SUBSCRIBED");
                if(mode.equals("timeout"))sql(c,"UPDATE exam_attempts SET started_at=UTC_TIMESTAMP(3)-INTERVAL 2 MINUTE,deadline_at=UTC_TIMESTAMP(3)-INTERVAL 1 MINUTE WHERE id=?",id);
                if(mode.equals("disabled")){
                    check(client.send(events,form+UUID.randomUUID()).statusCode()==201,"disabled event");
                    check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",id)==3 && scalar(c,"SELECT status='IN_PROGRESS' AND penalty_score IS NULL FROM exam_attempts WHERE id=?",id)==1,"disabled repeated warnings");
                    status(client,token+"&action=submit&id="+id,303);
                    wire.awaitTypes(id,Map.of("ATTEMPT_SUBMITTED",1));
                    continue;
                }
                String third=form+UUID.randomUUID();
                if(mode.equals("lost")){
                    c.setAutoCommit(false);
                    try(var lock=c.prepareStatement("SELECT id FROM exam_attempts WHERE id=? FOR UPDATE")){
                        lock.setLong(1,id);try(var result=lock.executeQuery()){check(result.next(),"held attempt lock");}
                        var req=java.net.http.HttpRequest.newBuilder(AcceptAuth.base.resolve(events)).timeout(java.time.Duration.ofSeconds(1))
                                .header("Content-Type","application/x-www-form-urlencoded").POST(java.net.http.HttpRequest.BodyPublishers.ofString(third)).build();
                        try{client.http.send(req,java.net.http.HttpResponse.BodyHandlers.discarding());throw new AssertionError("expected timeout");}
                        catch(java.net.http.HttpTimeoutException expected){c.commit();}
                    }finally{c.rollback();c.setAutoCommit(true);}
                    for(int n=0;n<50 && scalar(c,"SELECT graded_at IS NULL FROM exam_attempts WHERE id=?",id)==1;n++)Thread.sleep(100);
                    check(client.send(events,third).statusCode()==204 && scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",id)==3,"timeout then replay");
                    continue;
                }
                if(mode.equals("save")){
                    sql(c,"CREATE TRIGGER grade_fault BEFORE INSERT ON attempt_answers FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='fixture'");
                    try{check(client.send(events,third).statusCode()==503,"grading fault");}finally{sql(c,"DROP TRIGGER grade_fault");}
                    check(scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",id)==2,"grade rollback");
                }
                try(var pool=Executors.newFixedThreadPool(2)){
                    var gate=new CyclicBarrier(2);
                    var f=pool.submit(()->{gate.await();return client.send(events,third).statusCode();});
                    gate.await();
                    int response=mode.equals("distinct")?parallel.send(events,form.replace(token,peerToken)+UUID.randomUUID()).statusCode():parallel.send(route,mode.equals("save")?save.replace(token,peerToken):peerToken+"&action="+mode+"&id="+id).statusCode();
                    int event=f.get(20,TimeUnit.SECONDS);
                    switch(mode){
                        case "save" -> check(event==201 && (response==303 || response==409) && scalar(c,"SELECT raw_score FROM exam_attempts WHERE id=?",id)==(response==303?1:0),"save vs force");
                        case "timeout" -> check(event==409 && response==303 && scalar(c,"SELECT status='AUTO_SUBMITTED' AND penalty_score=0 FROM exam_attempts WHERE id=?",id)==1,"deadline vs force");
                        case "submit" -> check(response==303 && (event==201 || event==409) && scalar(c,"SELECT status='"+(event==201?"FORCED_SUBMITTED":"SUBMITTED")+"' FROM exam_attempts WHERE id=?",id)==1,"submit vs force");
                        case "distinct" -> check(Set.of(event,response).equals(Set.of(201,409)) && scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",id)==3,"distinct concurrent events");
                    }
                    if(mode.equals("timeout"))wire.awaitTypes(id,Map.of("ATTEMPT_SUBMITTED",1));
                }
            }
        }
        for(String policy:List.of("FIRST","LATEST","HIGHEST")){
            c.setAutoCommit(false);
            try{
                sql(c,"UPDATE exams SET attempt_score_policy=? WHERE id=?",policy,exam);
                var rows=new vn.edu.onlineexam.dao.AttemptDao().history(c,"TEACHER",2);
                long chosen=rows.stream().filter(r->((Number)r.get("exam_id")).longValue()==exam && ((Number)r.get("student_id")).longValue()==3 && ((Number)r.get("chosen")).intValue()==1)
                        .mapToLong(r->((Number)r.get("id")).longValue()).findFirst().orElseThrow();
                long expected=scalar(c,"SELECT id FROM exam_attempts WHERE student_id=3 AND exam_id=? ORDER BY "+switch(policy){case "FIRST"->"attempt_no";case "LATEST"->"attempt_no DESC";default->"total_score DESC, attempt_no";}+" LIMIT 1",exam);
                check(chosen==expected,"forced result participates in "+policy);
            }finally{c.rollback();c.setAutoCommit(true);}
        }
        System.out.println("PASS forced submit races with save, submit, timeout, distinct events, grading rollback and disabled policy");
    }
    static final String heartbeat="student/proctoring/heartbeat";
    static void contacts(Connection c,long exam,AcceptAuth teacher,long id,AcceptAuth first,String token,AcceptAuth second,String other,AcceptAuth outsider)throws Exception {
        String body="&attempt="+id;
        check(first.send(heartbeat,null).statusCode()==405,"heartbeat POST only");
        check(first.send(heartbeat,body).statusCode()==403,"heartbeat CSRF");
        check(first.send(heartbeat,token+body+"&session_id=1").statusCode()==400,"client session rejected");
        check(outsider.send(heartbeat,csrf(outsider)+body).statusCode()==404,"heartbeat ownership");
        long deadline=scalar(c,"SELECT UNIX_TIMESTAMP(deadline_at)*1000 FROM exam_attempts WHERE id=?",id);
        long lastLogin=scalar(c,"SELECT MAX(UNIX_TIMESTAMP(last_seen_at)*1000) FROM login_sessions WHERE user_id=?",3);
        check(first.send(heartbeat,token+body).statusCode()==204,"first heartbeat");
        try(var pool=Executors.newFixedThreadPool(2)){
            var gate=new CyclicBarrier(2);
            var a=pool.submit(()->{gate.await();return second.send(heartbeat,other+body).statusCode();});
            var b=pool.submit(()->{gate.await();return second.send(heartbeat,other+body).statusCode();});
            check(a.get()==204 && b.get()==204,"concurrent heartbeat retries");
        }
        check(scalar(c,"SELECT COUNT(*) FROM attempt_sessions WHERE attempt_id=?",id)==2,"two login identities");
        check(scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE event_code='CONCURRENT_SESSION_DETECTED' AND attempt_id=?",id)==1,"one overlap");
        check(dashboard(teacher,exam,"summary","").contains("\"concurrentSessionStudentCount\":1"),"dashboard concurrent student");
        check(lastLogin==scalar(c,"SELECT MAX(UNIX_TIMESTAMP(last_seen_at)*1000) FROM login_sessions WHERE user_id=?",3),"idle clock unchanged");
        check(deadline==scalar(c,"SELECT UNIX_TIMESTAMP(deadline_at)*1000 FROM exam_attempts WHERE id=?",id),"deadline unchanged");
        sql(c,"UPDATE attempt_sessions SET opened_at=UTC_TIMESTAMP(3)-INTERVAL 2 MINUTE,last_seen_at=UTC_TIMESTAMP(3)-INTERVAL 100 SECOND WHERE attempt_id=?",id);
        try(var s=c.createStatement()){
            s.execute("CREATE TRIGGER contact_fail BEFORE INSERT ON proctoring_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='fixture'");
            try{check(first.send(heartbeat,token+body).statusCode()==503,"contact rollback");}finally{s.execute("DROP TRIGGER contact_fail");}
        }
        check(scalar(c,"SELECT COUNT(*) FROM attempt_sessions WHERE last_seen_at>UTC_TIMESTAMP()-INTERVAL 90 SECOND AND attempt_id=?",id)==0,"failed contact not committed");
        var service=new vn.edu.onlineexam.service.AttemptContactService(new vn.edu.onlineexam.service.JdbcUnitOfWork(ConnectionFactory.fromEnvironment()));
        check(dashboard(teacher,exam,"summary","").contains("\"disconnectedStudentCount\":1"),"dashboard disconnected");
        service.inspect();service.inspect();
        check(scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE event_code='HEARTBEAT_TIMEOUT' AND attempt_id=?",id)==2,"timeout once per session");
        check(first.send(heartbeat,token+body).statusCode()==204 && first.send(heartbeat,token+body).statusCode()==204,"resumed contact");
        check(dashboard(teacher,exam,"participants","&connection=CONNECTED").contains("\"activeSessionCount\":1"),"dashboard reconnect");
        check(scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE event_code='CONNECTION_RESTORED' AND detail_json->>'$.source'='SERVER' AND attempt_id=?",id)==1,"single server restoration");
        check(scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE attempt_id=? AND attempt_session_id IS NOT NULL AND (JSON_LENGTH(detail_json)<>1 OR detail_json->>'$.source' NOT IN ('SERVER','DERIVED') OR client_event_id IS NOT NULL OR client_occurred_at IS NOT NULL)",id)==0,"minimal backend metadata");
        System.out.println("PASS contact identity, ownership, CSRF, rollback, concurrency, timeout, recovery and clocks");
    }
    static void events(Connection c,long id,AcceptAuth student,AcceptAuth second,AcceptAuth outsider,AcceptAuth teacher,AcceptAuth admin)throws Exception{
        String route="student/proctoring/events",key=UUID.randomUUID().toString(),token=csrf(student);
        String form="&attempt="+id+"&code=CONNECTION_RESTORED&key="+key;
        check(student.send(route,form).statusCode()==403 && student.send(route,"csrf=x"+form).statusCode()==403,"event CSRF");
        check(new AcceptAuth().send(route,form).statusCode()==403,"event guest");
        check(outsider.send(route,csrf(outsider)+form).statusCode()==404,"event ownership");
        check(student.send(route,token+form+"&severity=HIGH").statusCode()==400,"event strict fields");
        check(student.send(route,token+form+"&x="+"a".repeat(1200)).statusCode()==413,"event size");
        check(student.send(route,token+form.replace("CONNECTION_RESTORED","UNKNOWN")).statusCode()==400,"event code");
        check(student.send(route,token).statusCode()==400 && student.send(route,token+form.replace(key,"invalid")).statusCode()==400,"missing event and invalid UUID");
        check(student.send(route,token+form.replace("attempt="+id,"attempt=90000000")).statusCode()==404,"missing attempt");
        check(teacher.send("teacher/proctoring/events?sort=bad",null).statusCode()==400,"order whitelist");
        check(student.send(route,token+form.replace("CONNECTION_RESTORED","PASTE_ATTEMPT")).statusCode()==409,"snapshot disables paste signal");
        check(student.send(route,token+form+"&occurred=bad").statusCode()==400,"client UTC syntax");
        try(var st=c.createStatement()){
            st.execute("CREATE TRIGGER event_fixture BEFORE INSERT ON proctoring_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='fixture'");
            try{check(student.send(route,token+form).statusCode()==503,"event write failure");}finally{st.execute("DROP TRIGGER event_fixture");}
        }
        check(scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE attempt_id=?",id)==0,"event rollback");
        try(var pool=Executors.newFixedThreadPool(2)){
            var gate=new CyclicBarrier(2);String otherToken=csrf(second);
            var a=pool.submit(()->{gate.await();return student.send(route,token+form).statusCode();});
            var b=pool.submit(()->{gate.await();return second.send(route,otherToken+form).statusCode();});
            check(Set.of(a.get(),b.get()).equals(Set.of(201,204)),"parallel duplicate");
        }
        check(student.send(route,token+form).statusCode()==204,"event retry");
        check(student.send(route,token+form.replace("RESTORED","LOST")).statusCode()==409,"event key reused");
        String query="/proctoring/events?attempt="+id+"&code=CONNECTION_RESTORED&size=1";
        var history=teacher.send("teacher"+query,null);
        check(history.statusCode()==200 && history.body().contains("1 sự kiện") && history.body().contains("BROWSER"),"teacher event history");
        check(history.body().contains("1 bản ghi cùng mã và nguồn"),"retry counted once");
        try(var pool=Executors.newFixedThreadPool(2)){
            var one=pool.submit(()->teacher.send("teacher"+query,null).body());
            var two=pool.submit(()->teacher.send("teacher"+query,null).body());
            for(var response:List.of(one.get(),two.get()))check(response.contains("1 bản ghi cùng mã và nguồn"),"repeatable assessment");
        }
        check(scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE attempt_id=?",id)==1,"assessment leaves events immutable");
        VerifyExams.layout("events",history.body());
        check(admin.send("admin"+query,null).body().contains("0 sự kiện"),"admin scope");
        check(teacher.send("teacher"+query+"&page=2",null).body().contains("1 sự kiện") && !teacher.send("teacher"+query+"&page=2",null).body().contains("<article"),"scope count across pages");
        check(teacher.send("teacher"+query+"&from=2099-01-01T00:00:00Z",null).body().contains("0 sự kiện"),"server date filter");
        sql(c,"UPDATE exams SET policy_snapshot_json=JSON_SET(policy_snapshot_json,'$.detect_paste',1) WHERE id=(SELECT exam_id FROM exam_attempts WHERE id=?)",id);
        String enabled=token+form.replace(key,UUID.randomUUID().toString()).replace("CONNECTION_RESTORED","PASTE_ATTEMPT")+"&occurred=2020-01-01T00:00:00.123Z";
        check(student.send(route,enabled).statusCode()==201 && student.send(route,enabled).statusCode()==204,"enabled policy and client timestamp retry");
        sql(c,"UPDATE exams SET created_by=1 WHERE id=(SELECT exam_id FROM exam_attempts WHERE id=?)",id);
        try{
            check(teacher.send("teacher"+query,null).body().contains("0 sự kiện"),"foreign teacher exam");
            long foreign=scalar(c,"SELECT exam_id FROM exam_attempts WHERE id=?",id);
            check(teacher.send("teacher/proctoring/dashboard?examId="+foreign,null).statusCode()==404,"foreign dashboard page");
            for(String view:List.of("summary","participants","events"))
                check(teacher.send("teacher/proctoring/dashboard/"+view+"?examId="+foreign,null).statusCode()==404,"dashboard ownership");
        }
        finally{sql(c,"UPDATE exams SET created_by=2 WHERE id=(SELECT exam_id FROM exam_attempts WHERE id=?)",id);}
        check(student.send("teacher"+query,null).statusCode()==403,"history RBAC");
        for(int i=1;i<=29;i++)check(student.send(route,token+form.replace(key,UUID.randomUUID().toString())).statusCode()==(i==29?429:201),"shared DB quota");
        check(second.send(route,csrf(second)+form.replace(key,UUID.randomUUID().toString())).statusCode()==429,"quota shared by sessions");
        String repeat=csrf(second)+form;
        int response=204;
        for(int i=0;i<121 && response==204;i++)response=second.send(route,repeat).statusCode();
        check(response==429 && scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE attempt_id=?",id)==30,"duplicate traffic bounded");
        System.out.println("PASS event intake, policy, ownership, history, duplicate race, payload limits, database quota and rollback");
    }
    static void run(AcceptAuth admin,AcceptAuth teacher,AcceptAuth student,long teacherId,long studentId,ConnectionFactory factory)throws Exception{
        var second=VerifyRoles.login("student@subject.invalid");var outsider=VerifyRoles.login("extra@enrollment.invalid");
        String token=csrf(student),secondToken=csrf(second),other=csrf(outsider);
        try(var c=factory.open()){
            second=selection(c,teacher,student,second,outsider,studentId,teacherId);
            if(System.getenv("ONLINE_EXAM_WARNINGS_FROM_UTC")!=null){
                long reviewed=scalar(c,"SELECT attempt_id FROM violation_reviews WHERE reviewer_id=? LIMIT 1",teacherId);
                String adminReviews="admin/proctoring/reviews";
                var adminPage=admin.send(adminReviews,null);
                check(adminPage.statusCode()==200 && adminPage.body().contains("0 lượt thi"),"admin list scoped");
                check(admin.send(adminReviews+"/detail?attempt="+reviewed,null).statusCode()==404,"admin cannot read unassigned attempt");
                String adminCsrf=AcceptAuth.csrf(admin.send("admin/account",null).body());
                check(admin.send("teacher/proctoring/reviews/submit","csrf="+adminCsrf+"&attempt="+reviewed).statusCode()==403,"admin cannot post teacher decision");
                System.out.println("PASS 7E.3 review list/detail, scoped roles, CSRF, conflict and atomic audit");
            }
            secondToken=csrf(second);
            sql(c,"INSERT INTO exams(subject_id,created_by,title,duration_minutes,max_attempts,pass_percentage,shuffle_questions,shuffle_options,result_release_mode,policy_snapshot_json,status) SELECT subject_id,created_by,'Attempt5',20,4,50,1,1,'IMMEDIATE',JSON_OBJECT(),'PUBLISHED' FROM exams WHERE title='Exam4' LIMIT 1");
            long exam=scalar(c,"SELECT id FROM exams WHERE title='Attempt5' AND created_by=?",teacherId);
            sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) SELECT ?,v.id,2,1 FROM question_versions v WHERE content='Exam4-private-text' LIMIT 1",exam);
            sql(c,"INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) VALUES(?,2,3,2)",exam);
            String begin="&action=start&exam="+exam+"&previous=0";
            status(student,token+begin,403);
            sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,max_attempts_override,assigned_by) VALUES(?,?,UTC_TIMESTAMP()+INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 2 HOUR,2,?)",exam,studentId,teacherId);
            status(student,token+begin,409);
            sql(c,"UPDATE exam_student_assignments SET opens_at=UTC_TIMESTAMP()-INTERVAL 1 HOUR WHERE exam_id=?",exam);
            revokeDuringStart(c,student,token+begin,"DELETE FROM exam_student_assignments WHERE exam_id=?",exam);
            sql(c,"INSERT INTO classes(id,class_code,class_name,academic_year) VALUES(1,'A','A','2026-2027')");
            sql(c,"INSERT INTO course_offerings(id,subject_id,class_id,teacher_id,academic_year,semester) VALUES(1,1,1,2,'2026-2027','1')");
            sql(c,"INSERT INTO course_enrollments(offering_id,student_id,enrolled_at) VALUES(1,?,UTC_TIMESTAMP())",studentId);
            sql(c,"INSERT INTO exam_course_assignments(exam_id,offering_id,assigned_by,opens_at,closes_at) VALUES(?,1,2,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR)",exam);
            revokeDuringStart(c,student,token+begin,"UPDATE course_enrollments SET status='WITHDRAWN' WHERE student_id=?",studentId);
            sql(c,"UPDATE course_enrollments SET status='ENROLLED' WHERE student_id=?",studentId);
            sql(c,"INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,max_attempts_override,assigned_by) VALUES(?,?,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 1 HOUR,2,?)",exam,studentId,teacherId);
            status(student,token+begin,409);
            check(dashboard(teacher,exam,"summary","").contains("\"assignedStudentCount\":1"),"overlap counts once");
            check(dashboard(teacher,exam,"participants","&status=NOT_STARTED").contains("\"attemptId\":null"),"not started roster");
            sql(c,"INSERT INTO class_students(class_id,student_id,joined_at) VALUES(1,?,UTC_TIMESTAMP(3))",studentId);
            sql(c,"INSERT INTO exam_class_assignments(exam_id,class_id,assigned_by,opens_at,closes_at) VALUES(?,1,2,UTC_TIMESTAMP(),UTC_TIMESTAMP()+INTERVAL 1 DAY)",exam);
            check(dashboard(teacher,exam,"summary","").contains("\"notStartedStudentCount\":1"),"three audiences deduplicated");
            sql(c,"INSERT INTO exam_public_assignments(exam_id,assigned_by,opens_at,closes_at) VALUES(?,2,UTC_TIMESTAMP(),UTC_TIMESTAMP()+INTERVAL 1 DAY)",exam);
            long eligible=scalar(c,"SELECT COUNT(*) FROM users u JOIN user_roles ur ON ur.user_id=u.id JOIN roles r ON r.id=ur.role_id WHERE u.status='ACTIVE' AND r.role_code='STUDENT' AND ?>0",exam);
            check(dashboard(teacher,exam,"summary","").contains("\"assignedStudentCount\":"+eligible),"public audience");
            sql(c,"UPDATE users SET full_name='<b>Fixture</b> & kiểm tra' WHERE id=?",studentId);
            try{browser(exam,0,0,0,teacher,"--dashboard-check-public");}
            finally{sql(c,"UPDATE users SET full_name='Fixture 3' WHERE id=?",studentId);}
            String firstPage=dashboard(teacher,exam,"participants","&pageSize=1");
            String nextPage=dashboard(teacher,exam,"participants","&pageSize=1&page=2");
            var idPattern=Pattern.compile("\"studentId\":([0-9]+)");
            var one=idPattern.matcher(firstPage);var two=idPattern.matcher(nextPage);
            check(one.find() && two.find() && !one.group(1).equals(two.group(1)),"stable participant pages");
            sql(c,"DELETE FROM exam_public_assignments WHERE exam_id=?",exam);
            sql(c,"DELETE FROM exam_class_assignments WHERE exam_id=?",exam);
            sql(c,"DELETE FROM class_students WHERE class_id=1 AND student_id=?",studentId);
            String endpoint="teacher/proctoring/dashboard/participants?examId="+exam;
            for(String bad:List.of("&page=0","&pageSize=101","&sort=bad","&connection=bad","&status=bad","&warned=bad"))
                check(teacher.send(endpoint+bad,null).statusCode()==400,"dashboard validation");
            check(teacher.send("teacher/proctoring/dashboard/summary?examId=-1",null).statusCode()==400,"dashboard id validation");
            String pageRoute="teacher/proctoring/dashboard?examId="+exam;
            check(student.send(pageRoute,null).statusCode()==403 && new AcceptAuth().send(pageRoute,null).statusCode()==302,"dashboard page RBAC");
            check(student.send(endpoint,null).statusCode()==403 && new AcceptAuth().send(endpoint,null).statusCode()==302,"dashboard access");
            sql(c,"UPDATE users SET user_code='DASH-STUDENT' WHERE id=?",studentId);
            check(dashboard(teacher,exam,"participants","&q=DASH-STUDENT").contains("\"studentId\":"+studentId),"student code search");
            check(dashboard(teacher,exam,"participants","&q=%27%20OR%201%3D1").contains("\"items\":[]"),"literal search");
            sql(c,"DELETE FROM exam_course_assignments WHERE exam_id=?",exam);
            sql(c,"UPDATE exams SET status='DRAFT' WHERE id=?",exam);
            status(student,token+begin,409);
            sql(c,"UPDATE exams SET status='PUBLISHED',grading_policy='PARTIAL_CREDIT' WHERE id=?",exam);
            status(student,token+begin,409);
            sql(c,"UPDATE exams SET grading_policy='ALL_OR_NOTHING' WHERE id=?",exam);
            var preview=student.send(route+"?action=start&exam="+exam,null);
            check(preview.statusCode()==200 && preview.body().contains("Mở cửa sổ thi"),"admission page");
            VerifyExams.layout("attempt-start",preview.body());
            fault(c,"audit_logs",student,token+begin);
            fault(c,"attempt_option_orders",student,token+begin);
            check(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE exam_id=?",exam)==0,"atomic start");
            check(race(student,token+begin,second,secondToken+begin).equals(List.of(303,303)),"simultaneous start and resume");
            check(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE exam_id=?",exam)==1,"one attempt");
            long id=scalar(c,"SELECT id FROM exam_attempts WHERE exam_id=?",exam);
            events(c,id,student,second,outsider,teacher,admin);
            String take=route+"?action=take&id="+id,submit="&action=submit&id="+id;
            var paper=student.send(take,null);
            sql(c,"UPDATE exam_student_assignments SET opens_at=UTC_TIMESTAMP()+INTERVAL 5 MINUTE WHERE exam_id=?",exam);
            check(student.send(take,null).statusCode()==403,"eligibility rechecked after start");
            sql(c,"UPDATE exam_student_assignments SET opens_at=UTC_TIMESTAMP()-INTERVAL 1 HOUR WHERE exam_id=?",exam);
            long grant=scalar(c,"SELECT id FROM exam_student_assignments WHERE exam_id=?",exam);
            sql(c,"UPDATE exam_student_assignments SET id=id+10000 WHERE exam_id=?",exam);
            check(student.send(take,null).statusCode()==409,"replacement grant cannot take over existing attempt");
            sql(c,"UPDATE exam_student_assignments SET id=? WHERE exam_id=?",grant,exam);
            check(paper.statusCode()==200 && paper.body().contains("Exam4-private-text") && !paper.body().contains("HIDDEN-KEY-5") && !paper.body().contains("is_correct") && !paper.body().contains("explanation"),"student projection");
            VerifyExams.layout("attempt-take",paper.body());
            var orderPattern=Pattern.compile("name=\"(?:option|question)\" value=\"[0-9]+\"");
            check(orderPattern.matcher(paper.body()).results().map(m->m.group()).toList().equals(
                orderPattern.matcher(student.send(take,null).body()).results().map(m->m.group()).toList()),"stable shuffled question and option order");
            check(second.send(take,null).body().replaceAll("name=\"csrf\" value=\"[^\"]+\"","").contains("Exam4-private-text"),"second session");
            long question=scalar(c,"SELECT aq.id FROM attempt_questions aq JOIN exam_questions x ON x.id=aq.exam_question_id WHERE x.fixed_order=1 AND aq.attempt_id=?",id),correct=scalar(c,"SELECT o.id FROM attempt_option_orders ord JOIN question_version_options o ON o.id=ord.option_id WHERE ord.attempt_question_id=? AND o.is_correct=1",question);
            long multi=scalar(c,"SELECT aq.id FROM attempt_questions aq JOIN exam_questions x ON x.id=aq.exam_question_id WHERE x.fixed_order=2 AND aq.attempt_id=?",id);
            long optC=scalar(c,"SELECT MIN(id) FROM question_version_options WHERE is_correct=1 AND question_version_id=?",2);
            long optD=scalar(c,"SELECT MAX(id) FROM question_version_options WHERE is_correct=1 AND question_version_id=?",2);
            long wrong=scalar(c,"SELECT o.id FROM attempt_option_orders ord JOIN question_version_options o ON o.id=ord.option_id WHERE ord.attempt_question_id=? AND o.is_correct=0",question);
            String save="&action=save&id="+id+"&question="+question+"&revision=0&option=";
            check(outsider.send(take,null).statusCode()==404,"other student read");
            status(outsider,other+save+correct,404);status(outsider,other+submit,404);status(student,"csrf=bad"+submit,403);
            status(student,token+save+"999999999",400);status(student,token+save+optC,400);
            status(student,token+save.replace("question="+question,"question=999999999")+correct,404);
            status(student,token+save+correct,303);status(student,token+save+correct,303);
            String multiSave=save.replace("question="+question,"question="+multi);
            status(student,token+multiSave+optC+"&option="+optD,303);
            status(student,token+save+wrong,409);
            var restored=student.send(take,null).body();
            check(restored.contains("value=\""+correct+"\" checked") && field(restored,"revision")>0,"stored answer after reload");
            browser(id,question,correct,wrong,student,"--paper");
            VerifyExams.layout("attempt-confirm",student.send(route+"?action=confirm&id="+id,null).body());
            fault(c,"audit_logs",student,token+submit);
            fault(c,"attempt_answers",student,token+submit);
            check(scalar(c,"SELECT COUNT(*) FROM exam_attempts WHERE id=? AND status='IN_PROGRESS' AND graded_at IS NULL",id)==1,"submit rollback");
            check(race(student,token+submit,second,secondToken+submit).equals(List.of(303,303)),"concurrent submit");
            check(scalar(c,"SELECT total_score=5 AND max_score=5 AND passed AND percentage=100 FROM exam_attempts WHERE id=?",id)==1,"graded exact match");
            String signal="&code=CONNECTION_LOST&key="+UUID.randomUUID()+"&attempt=";
            String eventsRoute="student/proctoring/events";
            check(student.send(eventsRoute,token+signal+id).statusCode()==409,"submitted attempt rejects new signal");
            status(student,token+save+wrong,409);status(student,token+begin,409);
            check(dashboard(teacher,exam,"summary","").contains("\"submittedStudentCount\":1"),"dashboard submitted");
            var history=student.send(route,null);
            check(history.statusCode()==200 && history.body().contains("Kết quả được chọn"),"immediate results");
            VerifyExams.layout("attempt-history",history.body());
            var administrative=admin.send("admin/attempts",null);
            check(teacher.send("teacher/attempts",null).body().contains("Attempt5") && administrative.statusCode()==200 && !administrative.body().contains("Attempt5"),"staff duty scope");
            status(student,token+begin.replace("previous=0","previous="+id),303);
            long next=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=?",exam);
            long nextMulti=scalar(c,"SELECT aq.id FROM attempt_questions aq JOIN exam_questions x ON x.id=aq.exam_question_id WHERE x.fixed_order=2 AND aq.attempt_id=?",next);
            status(student,token+"&action=save&id="+next+"&question="+nextMulti+"&revision=0&option="+optC,303);
            long nextSingle=scalar(c,"SELECT aq.id FROM attempt_questions aq JOIN exam_questions x ON x.id=aq.exam_question_id WHERE x.fixed_order=1 AND aq.attempt_id=?",next);
            status(student,token+"&action=save&id="+next+"&question="+nextSingle+"&revision=0&option="+wrong,303);
            sql(c,"UPDATE exam_attempts SET started_at=UTC_TIMESTAMP()-INTERVAL 2 MINUTE,deadline_at=UTC_TIMESTAMP()-INTERVAL 1 SECOND WHERE id=?",next);
            check(student.send(heartbeat,token+"&attempt="+next).statusCode()==409,"heartbeat after deadline");
            check(student.send(eventsRoute,token+signal+next).statusCode()==409,"expired attempt rejects new signal");
            status(student,token+save.replace("id="+id,"id="+next)+correct,409);
            status(student,token+"&action=timeout&id="+next,303);
            check(scalar(c,"SELECT total_score=0 AND status='AUTO_SUBMITTED' FROM exam_attempts WHERE id=?",next)==1,"unanswered expiry");
            for(String policy:List.of("FIRST","HIGHEST","LATEST")){
                sql(c,"UPDATE exams SET attempt_score_policy=? WHERE id=?",policy,exam);
                String html=student.send(route,null).body();
                var best=Arrays.stream(html.split("<article>")).filter(section->section.contains("Kết quả được chọn")).findFirst().orElseThrow();
                check(best.contains("Lượt "+(policy.equals("LATEST")?2:1)+" "),"score policy "+policy);
            }
            status(student,token+begin.replace("previous=0","previous="+next),409);
            sql(c,"UPDATE exam_attempts SET status='CANCELLED' WHERE id=?",next);
            check(student.send(route+"?action=start&exam="+exam,null).body().contains("Cần xác nhận cách tính lượt"),"cancelled blocker");
            sql(c,"UPDATE exams SET result_release_mode='MANUAL' WHERE id=?",exam);
            check(!student.send(route,null).body().contains("Kết quả được chọn"),"manual withheld");
            sql(c,"UPDATE exams SET result_release_mode='AFTER_CLOSE' WHERE id=?",exam);
            check(!student.send(route,null).body().contains("Kết quả được chọn"),"window still open");
            sql(c,"UPDATE exam_student_assignments SET opens_at=UTC_TIMESTAMP()-INTERVAL 2 HOUR,closes_at=UTC_TIMESTAMP()-INTERVAL 1 HOUR WHERE exam_id=?",exam);
            check(student.send(route,null).body().contains("Kết quả được chọn"),"after-close release");
            sql(c,"UPDATE exam_attempts SET status='AUTO_SUBMITTED' WHERE id=?",next);
            sql(c,"UPDATE exam_student_assignments SET closes_at=UTC_TIMESTAMP()+INTERVAL 5 MINUTE,max_attempts_override=4 WHERE exam_id=?",exam);
            check(race(student,token+begin.replace("previous=0","previous="+next),second,secondToken+begin.replace("previous=0","previous="+next)).equals(List.of(303,303)),"resume under limit");
            long third=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=?",exam);
            check(scalar(c,"SELECT deadline_at=(SELECT closes_at FROM exam_student_assignments p WHERE p.exam_id=a.exam_id AND p.student_id=a.student_id) FROM exam_attempts a WHERE a.id=?",third)==1,"deadline capped by assignment");
            check(dashboard(teacher,exam,"summary","").contains("\"inProgressStudentCount\":1"),"active attempt wins over prior submitted");
            browser(exam,0,0,0,teacher,"--dashboard-check-multiple");
            contacts(c,exam,teacher,third,student,token,second,secondToken,outsider);
            check(teacher.send("teacher/proctoring/events?attempt="+third+"&source=DERIVED&code=HEARTBEAT_TIMEOUT",null).body().contains("2 sự kiện"),"teacher source filter");
            long thirdQ=scalar(c,"SELECT aq.id FROM attempt_questions aq JOIN exam_questions x ON x.id=aq.exam_question_id WHERE x.fixed_order=1 AND aq.attempt_id=?",third);
            List<Integer> competition;
            try(var pool=Executors.newFixedThreadPool(2)){
                var dash=pool.submit(()->dashboard(teacher,exam,"summary",""));
                var beat=pool.submit(()->student.send(heartbeat,token+"&attempt="+third).statusCode());
                var reporting=pool.submit(()->student.send(eventsRoute,token+signal+third).statusCode());
                competition=race(student,token+"&action=save&id="+third+"&question="+thirdQ+"&revision=0&option="+correct,second,secondToken+"&action=submit&id="+third);
                check(dash.get(20,TimeUnit.SECONDS).contains("\"examId\":"+exam),"dashboard concurrent read");
                check(Set.of(204,409).contains(beat.get(20,TimeUnit.SECONDS)),"heartbeat vs submit");
                check(Set.of(201,409).contains(reporting.get(20,TimeUnit.SECONDS)),"event vs submit");
            }
            check(competition.get(1)==303 && Set.of(303,409).contains(competition.get(0)),"save/submit serialization");
            check(scalar(c,"SELECT total_score FROM exam_attempts WHERE id=?",third)==(competition.get(0)==303?2:0),"grade reflects winning write");
            check(student.send(heartbeat,token+"&attempt="+third).statusCode()==409,"heartbeat after submit");
            String last=begin.replace("previous=0","previous="+third);
            check(race(student,token+last,second,secondToken+last).equals(List.of(303,303)),"one slot remains");
            long fourth=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=?",exam);
            String fourthPage=route+"?action=take&id="+fourth;
            long forceExam=scalar(c,"SELECT id FROM exams WHERE title='Enforcement' AND created_by=?",teacherId);
            long old=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=? AND student_id=4",forceExam);
            sql(c,"UPDATE exams SET policy_snapshot_json=JSON_SET(policy_snapshot_json,'$.enforcement.enabled',1) WHERE id=?",forceExam);
            sql(c,"UPDATE exam_student_assignments SET max_attempts_override=2 WHERE exam_id=? AND student_id=4",forceExam);
            status(outsider,other+"&action=start&exam="+forceExam+"&previous="+old,303);
            long pendingForce=scalar(c,"SELECT MAX(id) FROM exam_attempts WHERE exam_id=? AND student_id=4",forceExam);
            String pendingSignal=other+"&attempt="+pendingForce+"&code=FULLSCREEN_EXIT&key=";
            for(int i=0;i<2;i++)check(outsider.send(eventsRoute,pendingSignal+UUID.randomUUID()).statusCode()==201,"revocation setup");

            c.setAutoCommit(false);
            try(var pool=Executors.newSingleThreadExecutor()){
                sql(c,"UPDATE login_sessions SET revoked_at=UTC_TIMESTAMP(3) WHERE user_id=? AND revoked_at IS NULL",4L);
                var pending=pool.submit(()->outsider.send(eventsRoute,pendingSignal+UUID.randomUUID()).statusCode());
                try{pending.get(250,TimeUnit.MILLISECONDS);throw new AssertionError("event should wait on session lock");}
                catch(TimeoutException expected){c.commit();}
                check(pending.get(20,TimeUnit.SECONDS)==302 && scalar(c,"SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=?",pendingForce)==2,"revocation wins pending enforcement");
            }finally{c.rollback();c.setAutoCommit(true);}
            check(student.send(heartbeat,token+"&attempt="+fourth).statusCode()==204,"owner contact for role change");
            check(second.send(heartbeat,secondToken+"&attempt="+fourth).statusCode()==204,"open watched session");
            c.setAutoCommit(false);
            try(var pool=Executors.newSingleThreadExecutor()){
                sql(c,"UPDATE login_sessions l JOIN attempt_sessions s ON s.session_token_hash=SHA2(CONCAT(s.attempt_id,':',l.session_hash),256) SET l.revoked_at=UTC_TIMESTAMP(3) WHERE s.attempt_id=? AND s.id=(SELECT watched.id FROM (SELECT MAX(id) id FROM attempt_sessions WHERE attempt_id=?) watched)",fourth,fourth);
                var sessionClient=second;String sessionCsrf=secondToken;
                var pending=pool.submit(()->sessionClient.send(heartbeat,sessionCsrf+"&attempt="+fourth).statusCode());
                try{pending.get(250,TimeUnit.MILLISECONDS);throw new AssertionError("heartbeat did not wait for session");}
                catch(TimeoutException waiting){c.commit();}
                check(pending.get(20,TimeUnit.SECONDS)==401,"revocation wins heartbeat");
            }finally{c.rollback();c.setAutoCommit(true);}
            new vn.edu.onlineexam.service.AttemptContactService(new vn.edu.onlineexam.service.JdbcUnitOfWork(factory)).inspect();
            check(scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE event_code='SESSION_REVOKED' AND attempt_id=?",fourth)==1,"server revocation event");
            check(second.send("logout",secondToken).statusCode()==302 && second.send(fourthPage,null).statusCode()==302,"logout during paper");
            sql(c,"DELETE FROM user_roles WHERE role_id=3 AND user_id=?",studentId);
            new vn.edu.onlineexam.service.AttemptContactService(new vn.edu.onlineexam.service.JdbcUnitOfWork(factory)).inspect();
            check(scalar(c,"SELECT COUNT(*) FROM proctoring_events WHERE event_code='SESSION_ACCESS_CHANGED' AND attempt_id=?",fourth)==1,"role change event");
            check(student.send(heartbeat,token+"&attempt="+fourth).statusCode()==403,"heartbeat role revoked");
            check(student.send(eventsRoute,token+signal+fourth).statusCode()==302,"revoked role cannot report");
            check(student.send(fourthPage,null).statusCode()==302,"revoked last role invalidates session");
            sql(c,"INSERT INTO user_roles(user_id,role_id,assigned_at) VALUES(?,3,UTC_TIMESTAMP())",studentId);
            var restoredStudent=VerifyRoles.login("student@subject.invalid");
            String reportingToken=csrf(restoredStudent);
            sql(c,"UPDATE login_sessions SET created_at=UTC_TIMESTAMP()-INTERVAL 1 HOUR,last_seen_at=UTC_TIMESTAMP()-INTERVAL 31 MINUTE WHERE user_id=? AND revoked_at IS NULL",studentId);
            check(restoredStudent.send(heartbeat,reportingToken+"&attempt="+fourth).statusCode()==401,"idle heartbeat rejected");
            check(restoredStudent.send(eventsRoute,reportingToken+signal+fourth).statusCode()==302,"expired session cannot report");
            check(restoredStudent.send(fourthPage,null).statusCode()==302,"idle session expires");
            long waitMs=301_000L-(System.nanoTime()-loginWindowStart)/1_000_000L;
            if(waitMs>0)Thread.sleep(waitMs);
            restoredStudent=VerifyRoles.login("student@subject.invalid");
            reportingToken=csrf(restoredStudent);
            sql(c,"UPDATE users SET status='LOCKED' WHERE id=?",studentId);
            check(restoredStudent.send(heartbeat,reportingToken+"&attempt="+fourth).statusCode()==401,"heartbeat locked");
            check(restoredStudent.send(eventsRoute,reportingToken+signal+fourth).statusCode()==302,"locked account cannot report");
            check(restoredStudent.send(fourthPage,null).statusCode()==302,"locked student");
            sql(c,"UPDATE exam_attempts SET started_at=UTC_TIMESTAMP()-INTERVAL 2 MINUTE,deadline_at=UTC_TIMESTAMP()-INTERVAL 1 SECOND WHERE id=?",fourth);
            for(int i=0;i<45 && scalar(c,"SELECT graded_at IS NULL FROM exam_attempts WHERE id=?",fourth)==1;i++)Thread.sleep(500);
            check(scalar(c,"SELECT status='AUTO_SUBMITTED' AND total_score=0 FROM exam_attempts WHERE id=?",fourth)==1,"disconnected deadline worker");
        }
        System.out.println("PASS attempts: admission, independent sessions, snapshot, save/retry, ownership, deadlines, grading, result visibility and rollback");
    }
}
