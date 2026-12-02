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

public final class EvidenceService implements AutoCloseable {
    public static final int MAX_BYTES=200*1024;
    public static final int MAX_ENCODED_BYTES=4*((MAX_BYTES+2)/3);
    private final JdbcUnitOfWork jdbc;
    private final EvidenceDao evidence=new EvidenceDao();
    private static final System.Logger LOG=System.getLogger(EvidenceService.class.getName());
    private final EvidenceFiles files;
    private final EvidenceS3 s3;
    private final String environment;
    private final boolean writeS3;
    private long expiryCursor;

    public EvidenceService(JdbcUnitOfWork jdbc,Path root){this(jdbc,root,null,null,false);}

    EvidenceService(JdbcUnitOfWork jdbc,Path root,EvidenceS3 s3,String environment,boolean writeS3){
        this.jdbc=jdbc;
        this.files=new EvidenceFiles(root);
        this.s3=s3;
        this.environment=environment;
        this.writeS3=writeS3;
    }

    public static EvidenceService configured(JdbcUnitOfWork jdbc,Path root){
        String mode=Objects.requireNonNullElse(System.getenv("EVIDENCE_STORAGE"),"LOCAL").strip();
        if(!Set.of("LOCAL","S3").contains(mode))throw new IllegalArgumentException("EVIDENCE_STORAGE must be LOCAL or S3");
        String environment=Objects.requireNonNullElse(System.getenv("EVIDENCE_S3_ENV"),"").strip();
        var s3=environment.isEmpty() && "LOCAL".equals(mode)?null:EvidenceS3.configured(environment);
        return new EvidenceService(jdbc,root,s3,environment,"S3".equals(mode));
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

    private Target target(Connection c,Access actor,long attempt,String key,String client,boolean fromEvent,boolean forced)throws SQLException{
        c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
        actor(c,actor,Set.of("STUDENT"),false);
        var row=new ProctoringEventDao().lock(c,attempt,actor.actor().id());
        var now=new AttemptDao().now(c);
        ExamClientLease.require(row,actor.sessionRef(),client,now);
        if(!"1".equals(String.valueOf(row.get("photo"))) || !Set.of("OPTIONAL","REQUIRED").contains(String.valueOf(row.get("camera_mode"))))throw new IllegalStateException();
        boolean inProgress="IN_PROGRESS".equals(row.get("status")) && now.isBefore((LocalDateTime)row.get("deadline_at"));
        boolean justForced=forced && "FORCED_SUBMITTED".equals(row.get("status"));
        if(!inProgress && !justForced)throw new IllegalStateException();
        var event=evidence.event(c,attempt,key);
        boolean triggeringPhoto=justForced && AttemptDao.num(event,"forced_trigger")==1;
        if(!(inProgress || triggeringPhoto) || (fromEvent && !"PENDING".equals(event.get("photo"))))throw new IllegalStateException();
        String flag="NO_FACE".equals(event.get("event_code"))?"no_face":"many_faces";
        if(!ProctoringService.enabled(row,vn.edu.onlineexam.model.WarningRule.forCode((String)event.get("event_code")),flag))throw new IllegalStateException();
        long id=((Number)event.get("id")).longValue();
        return new Target(AttemptDao.num(row,"exam_id"),id,evidence.present(c,id));
    }

    public void upload(Access a,long attempt,String key,byte[] image)throws SQLException{
        upload(a,attempt,key,image,null);
    }
    public void upload(Access a,long attempt,String key,byte[] image,String client)throws SQLException{
        publish(a,attempt,key,image,client,false,false);
    }

    /** The bytes arrived with this event, before the server decided whether to force submission. */
    public void publishEventPhoto(Access a,long attempt,String key,byte[] image,String client,ProctoringService.Receipt receipt)throws SQLException{
        if(!receipt.created())return;
        publish(a,attempt,key,image,client,true,receipt.forced());
    }

    private void publish(Access a,long attempt,String key,byte[] image,String client,boolean fromEvent,boolean forced)throws SQLException{
        if(!UUID.fromString(key).toString().equals(key))throw new IllegalArgumentException();
        // Reject unauthorized, duplicate and limited requests before spending CPU or disk.
        var initial=jdbc.transaction(c->{
            var t=target(c,a,attempt,key,client,fromEvent,forced);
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
        String checksum=EvidenceFiles.sha256(jpeg);
        String name=initial.event()+"-"+UUID.randomUUID()+".jpg";
        String storageKey=writeS3?s3.key(name):name;
        JdbcUnitOfWork.Work<Boolean> publish=c->{
            var t=target(c,a,attempt,key,client,fromEvent,forced);
            if(t.event()!=initial.event())throw new IllegalStateException();
            if(t.present())return false;
            if(evidence.limited(c,attempt))throw new ProctoringService.Limited();
            evidence.lockEvent(c,t.event());
            if(!writeS3 && !Files.isRegularFile(files.file(name),LinkOption.NOFOLLOW_LINKS))
                throw new SQLException("Staged evidence unavailable");
            evidence.save(c,t.event(),storageKey,jpeg.length,checksum);
            jdbc.changed(c,Kind.PROCTORING_EVENT_CREATED,t.exam(),attempt);
            return true;
        };
        try{
            if(writeS3)publishS3(initial.event(),name,jpeg,checksum,false,publish);
            else publishLocal(initial.event(),name,jpeg,publish);
        }catch(IOException failed){throw new SQLException("Evidence storage unavailable",failed);}
    }

    private void publishLocal(long event,String name,byte[] jpeg,JdbcUnitOfWork.Work<Boolean> publish)throws SQLException,IOException{
        Path path=files.file(name);
        boolean created=false,retained=false;
        try{
            Files.createDirectories(files.root);
            try(var channel=java.nio.channels.FileChannel.open(path,StandardOpenOption.WRITE,StandardOpenOption.CREATE_NEW,LinkOption.NOFOLLOW_LINKS)){
                created=true;
                var buffer=java.nio.ByteBuffer.wrap(jpeg);
                while(buffer.hasRemaining())channel.write(buffer);
                channel.force(true);
            }
            retained=jdbc.transaction(publish);
        }finally{
            if(created && !retained){
                try{removeLocalOrphan(event,name);}
                catch(SQLException deferred){ /* The next sweep checks the file. */ }
            }
        }
    }

    private boolean publishS3(long event,String name,byte[] jpeg,String checksum,boolean verify,JdbcUnitOfWork.Work<Boolean> publish)throws IOException,SQLException{
        Path dir=files.journal(environment);
        Files.createDirectories(dir);
        Path marker=dir.resolve(name);
        var pending=EvidenceFiles.pending(marker,true);
        if(pending==null)throw new IOException("Evidence publication is already active");
        boolean settled=false;
        boolean acknowledged=false;
        try(pending){
            String key=s3.key(name);
            Files.setLastModifiedTime(marker,java.nio.file.attribute.FileTime.from(Instant.now()));
            try{
                if(verify && jdbc.read(c->evidence.knownKey(c,event,key))){
                    settled=true;
                    return false;
                }
                s3.put(key,jpeg,checksum);
                acknowledged=true;
                if(verify && !EvidenceFiles.matches(s3.read(key),jpeg.length,checksum))
                    throw new IOException("Uploaded evidence checksum differs");
                settled=jdbc.transaction(publish);
                return settled;
            }finally{
                // A timed-out PUT may still arrive after a DELETE. Reconcile it only after the grace period.
                if(acknowledged && !settled){
                    try{reconcileS3(event,key);settled=true;}
                    catch(SQLException | IOException deferred){ /* Keep the durable marker. */ }
                }
            }
        }finally{
            if(settled)clearMarker(marker);
        }
    }

    private static void clearMarker(Path marker){
        try{Files.deleteIfExists(marker);}
        catch(IOException ignored){ /* An obsolete marker is safe to reconcile later. */ }
    }

    private void removeLocalOrphan(long event,String name)throws SQLException{
        jdbc.transaction(c->{
            evidence.lockEvent(c,event);
            if(!evidence.referenced(c,event,name) && !evidence.migratedSource(c,event,name)){
                try{Files.deleteIfExists(files.file(name));}
                catch(IOException failure){throw new SQLException("Evidence removal deferred",failure);}
            }
            return null;
        });
    }

    private void reconcileS3(long event,String key)throws IOException,SQLException{
        boolean referenced=jdbc.transaction(c->{
            evidence.lockEvent(c,event);
            return evidence.referenced(c,event,key);
        });
        // The journal lock prevents publication of this key during reconciliation.
        if(!referenced)s3.delete(key);
    }

    public byte[] read(Access a,long attempt,long event)throws SQLException{
        var row=jdbc.read(c->{
            actor(c,a,Set.of("ADMIN","TEACHER"),true);
            new ViolationReviewDao().attemptForReview(c,attempt,a.actor().id(),false);
            return evidence.readable(c,attempt,event);
        });
        String key=(String)row.get("storage_key");
        try{
            byte[] jpeg=EvidenceFiles.isFilename(key)?files.read(key):remote(key).read(key);
            if(!EvidenceFiles.matches(jpeg,AttemptDao.num(row,"size_bytes"),(String)row.get("sha256")))
                throw new IOException("Evidence checksum or size differs");
            return jpeg;
        }catch(IOException unavailable){throw new SQLException("Evidence read failed",unavailable);}
    }

    private EvidenceS3 remote(String key)throws IOException{
        if(s3==null || !s3.owns(key))throw new IOException("Evidence key is outside the configured S3 environment");
        return s3;
    }

    public synchronized void sweep()throws SQLException,IOException{
        boolean deferred=false;
        long stopAt=System.nanoTime()+Duration.ofSeconds(20).toNanos();
        var expired=jdbc.read(c->evidence.expired(c,expiryCursor));
        int processed=0;
        for(var item:expired){
            expiryCursor=AttemptDao.num(item,"id");
            processed++;
            String key=(String)item.get("storage_key");
            try{
                if(jdbc.read(c->evidence.unexpiredReference(c,AttemptDao.num(item,"event_id"),key)))continue;
                if(EvidenceFiles.isFilename(key))Files.deleteIfExists(files.file(key));
                else remote(key).delete(key);
                jdbc.transaction(c->{evidence.deleted(c,item.get("id"),key);return null;});
            }catch(IOException | SecurityException unavailable){deferred=true;}
            if(System.nanoTime()>=stopAt)break;
        }
        if(expired.size()<200 && processed==expired.size())expiryCursor=0;
        if(deferred)LOG.log(System.Logger.Level.WARNING,"Some expired evidence files will be retried");
        Instant cutoff=Instant.now().minus(Duration.ofHours(1));
        if(Files.isDirectory(files.root,LinkOption.NOFOLLOW_LINKS)){
            try(var candidates=Files.newDirectoryStream(files.root,"*.jpg")){
                for(Path path:candidates)if(stale(path,cutoff)){
                    String name=path.getFileName().toString();
                    removeLocalOrphan(eventId(name),name);
                }
            }
        }
        if(s3!=null){
            Path dir=files.journal(environment);
            if(!Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS))return;
            int visited=0;
            long orphanStop=System.nanoTime()+Duration.ofSeconds(20).toNanos();
            try(var candidates=Files.newDirectoryStream(dir,"*.jpg")){
                for(Path marker:candidates)if(stale(marker,cutoff)){
                    if(++visited>200 || System.nanoTime()>=orphanStop)break;
                    var pending=EvidenceFiles.pending(marker,false);
                    if(pending==null)continue;
                    try(pending){
                        if(!stale(marker,cutoff))continue;
                        String name=marker.getFileName().toString();
                        reconcileS3(eventId(name),s3.key(name));
                    }catch(IOException unavailable){continue;}
                    clearMarker(marker);
                }
            }
        }
    }

    private static long eventId(String name){return Long.parseLong(name.substring(0,name.indexOf('-')));}

    boolean migrate(long id,long event,String name,byte[] jpeg,String checksum)throws SQLException,IOException{
        if(eventId(name)!=event)throw new IllegalArgumentException("Legacy evidence filename does not match its event");
        return publishS3(event,name,jpeg,checksum,true,c->{
            evidence.lockEvent(c,event);
            return evidence.migrated(c,id,name,s3.key(name),checksum,jpeg.length);
        });
    }

    private static boolean stale(Path path,Instant cutoff)throws IOException{
        try{
            return EvidenceFiles.isFilename(path.getFileName().toString()) && Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)
                && Files.getLastModifiedTime(path,LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(cutoff);
        }catch(NoSuchFileException gone){return false;}
    }

    @Override public void close(){if(s3!=null)s3.close();}
}
