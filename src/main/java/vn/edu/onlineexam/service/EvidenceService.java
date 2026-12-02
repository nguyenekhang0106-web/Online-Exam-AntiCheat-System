package vn.edu.onlineexam.service;

import vn.edu.onlineexam.dao.*;
import vn.edu.onlineexam.service.QuestionBankService.Access;
import vn.edu.onlineexam.websocket.DashboardSockets.Kind;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import javax.imageio.*;
import javax.imageio.stream.MemoryCacheImageInputStream;

public final class EvidenceService {
    public static final int MAX_BYTES=200*1024;
    private final JdbcUnitOfWork jdbc;
    private final EvidenceDao evidence=new EvidenceDao();
    private final Path root;

    public EvidenceService(JdbcUnitOfWork jdbc,Path root){this.jdbc=jdbc;this.root=root.toAbsolutePath().normalize();}
    private Path file(String key){
        if(key==null || !key.matches("[1-9][0-9]{0,17}-[0-9a-f-]{36}\\.jpg") || Files.isSymbolicLink(root))throw new SecurityException();
        Path path=root.resolve(key).normalize();
        if(!path.startsWith(root) || Files.isSymbolicLink(path))throw new SecurityException();
        return path;
    }
    private static byte[] sanitize(byte[] data){
        if(data.length<4 || data.length>MAX_BYTES)throw new IllegalArgumentException();
        try(var stream=new MemoryCacheImageInputStream(new ByteArrayInputStream(data))){
            var readers=ImageIO.getImageReaders(stream);
            if(!readers.hasNext())throw new IllegalArgumentException();
            var reader=readers.next();
            try{
                if(!"JPEG".equalsIgnoreCase(reader.getFormatName()))throw new IllegalArgumentException();
                reader.setInput(stream,true,true);
                int width=reader.getWidth(0),height=reader.getHeight(0);
                if(width>1280 || height>1280 || (long)width*height>1280*720)throw new IllegalArgumentException();
                var image=reader.read(0);
                var clean=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
                var g=clean.createGraphics();try{g.drawImage(image,0,0,null);}finally{g.dispose();}
                var out=new ByteArrayOutputStream();
                if(!ImageIO.write(clean,"jpeg",out) || out.size()>MAX_BYTES)throw new IllegalArgumentException();
                return out.toByteArray();
            }finally{reader.dispose();}
        }catch(IOException invalid){throw new IllegalArgumentException();}
    }
    private void actor(Connection c,Access a,Set<String> roles,boolean readOnly)throws SQLException{
        var auth=new AuthDao();
        Long active=null;
        if(a!=null && a.sessionRef()!=null){
            if(readOnly){
                var session=auth.activeReadOnly(c,a.sessionRef());
                active=session==null?null:session.userId();
            }else active=auth.active(c,a.sessionRef());
        }
        if(a==null || a.actor()==null || !roles.contains(a.role()) || !a.actor().roles().contains(a.role())
            || !Long.valueOf(a.actor().id()).equals(active) || !auth.roles(c,a.actor().id()).contains(a.role()))throw new SecurityException();
    }
    private record Target(long exam,long event,boolean present) {}

    private Target target(Connection c,Access actor,long attempt,String key,String client)throws SQLException{
        c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
        actor(c,actor,Set.of("STUDENT"),false);
        var row=new ProctoringEventDao().lock(c,attempt,actor.actor().id());
        var now=new AttemptDao().now(c);
        ExamClientLease.require(row,actor.sessionRef(),client,now);
        if(!"IN_PROGRESS".equals(row.get("status")) || !now.isBefore((LocalDateTime)row.get("deadline_at"))
            || !"1".equals(String.valueOf(row.get("photo"))) || !Set.of("OPTIONAL","REQUIRED").contains(String.valueOf(row.get("camera_mode"))))throw new IllegalStateException();
        var event=evidence.event(c,attempt,key);
        String flag="NO_FACE".equals(event.get("event_code"))?"no_face":"many_faces";
        if(!ProctoringService.enabled(row,vn.edu.onlineexam.model.WarningRule.forCode((String)event.get("event_code")),flag))throw new IllegalStateException();
        long id=((Number)event.get("id")).longValue();
        return new Target(AttemptDao.num(row,"exam_id"),id,evidence.present(c,id));
    }

    public void upload(Access a,long attempt,String key,byte[] image)throws SQLException{
        upload(a,attempt,key,image,null);
    }
    public void upload(Access a,long attempt,String key,byte[] image,String client)throws SQLException{
        if(!UUID.fromString(key).toString().equals(key))throw new IllegalArgumentException();
        // Reject unauthorized, duplicate and limited requests before spending CPU or disk.
        var initial=jdbc.transaction(c->{
            var t=target(c,a,attempt,key,client);
            if(!t.present()){
                if(image==null){
                    evidence.failed(c,t.event());
                    jdbc.changed(c,Kind.PROCTORING_EVENT_CREATED,t.exam(),attempt);
                }else if(evidence.limited(c,attempt))throw new ProctoringService.Limited();
            }
            return t;
        });
        if(initial.present() || image==null)return;
        byte[] jpeg=sanitize(image);
        String name=initial.event()+"-"+UUID.randomUUID()+".jpg";
        Path path=file(name);
        boolean created=false;
        boolean retained=false;
        try{
            Files.createDirectories(root);
            try(var channel=java.nio.channels.FileChannel.open(path,StandardOpenOption.WRITE,StandardOpenOption.CREATE_NEW,LinkOption.NOFOLLOW_LINKS)){
                created=true;
                var buffer=java.nio.ByteBuffer.wrap(jpeg);
                while(buffer.hasRemaining())channel.write(buffer);
                channel.force(true);
            }
            // The file is private and unaddressable via HTTP until this transaction commits.
            retained=jdbc.transaction(c->{
                var t=target(c,a,attempt,key,client);
                if(t.event()!=initial.event())throw new IllegalStateException();
                if(t.present())return false;
                if(evidence.limited(c,attempt))throw new ProctoringService.Limited();
                evidence.lockEvent(c,t.event());
                if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))throw new SQLException("Staged evidence unavailable");
                evidence.save(c,t.event(),name,jpeg);
                jdbc.changed(c,Kind.PROCTORING_EVENT_CREATED,t.exam(),attempt);
                return true;
            });
        }catch(IOException failure){throw new SQLException("Evidence storage unavailable",failure);}
        finally{
            if(created && !retained){
                // An ambiguous commit must never remove a file referenced by committed metadata.
                try{removeUnreferenced(initial.event(),name);}
                catch(SQLException deferred){ /* orphan reconciliation retries later */ }
            }
        }
    }
    private void removeUnreferenced(long event,String name)throws SQLException{
        jdbc.transaction(c->{
            // Wait for an in-flight publication, including a commit whose reply was lost.
            evidence.lockEvent(c,event);
            if(!evidence.referenced(c,event,name)){
                try{Files.deleteIfExists(file(name));}
                catch(IOException failure){throw new SQLException("Evidence removal deferred",failure);}
            }
            return null;
        });
    }
    public byte[] read(Access a,long attempt,long event)throws SQLException{
        return jdbc.read(c->{
            actor(c,a,Set.of("ADMIN","TEACHER"),true);
            new ViolationReviewDao().attemptForReview(c,attempt,a.actor().id(),false);
            Path path=file(evidence.readable(c,attempt,event));
            try{return Files.readAllBytes(path);}catch(NoSuchFileException absent){throw new NoSuchElementException();}
            catch(IOException failure){throw new SQLException("Evidence read failed",failure);}
        });
    }
    public void sweep()throws SQLException,IOException{
        jdbc.transaction(c->{
            for(var item:evidence.expired(c)){
                try{
                    Files.deleteIfExists(file((String)item.get("storage_key")));
                    evidence.deleted(c,item.get("id"));
                }catch(IOException | SecurityException failure){
                    // Leave deleted_at NULL so a transient file lock or storage error is retried on the next sweep.
                    System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,"Evidence removal deferred for retry");
                }
            }
            return null;
        });
        if(!Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS))return;
        Instant cutoff=Instant.now().minus(Duration.ofHours(1));
        try(var files=Files.newDirectoryStream(root,"*.jpg")){
            for(Path path:files){
                String key=path.getFileName().toString();
                if(!key.matches("[1-9][0-9]{0,17}-[0-9a-f-]{36}\\.jpg") || !Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) || !Files.getLastModifiedTime(path).toInstant().isBefore(cutoff))continue;
                removeUnreferenced(Long.parseLong(key.substring(0,key.indexOf('-'))),key);
            }
        }
    }
}
