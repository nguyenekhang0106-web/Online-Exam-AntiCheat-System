package vn.edu.onlineexam.service;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import jakarta.servlet.http.Part;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;
import javax.imageio.ImageIO;
import javax.imageio.stream.FileImageInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;
import java.time.Duration;

public final class QuestionMedia {
    public static final int MAX_IMAGE_MB = 5;
    public static final int MAX_AUDIO_MB = 20;
    public static final int MAX_IMAGE_BYTES = MAX_IMAGE_MB * 1024 * 1024;
    public static final int MAX_AUDIO_BYTES = MAX_AUDIO_MB * 1024 * 1024;
    public static final long MAX_REQUEST_BYTES = 30L * 1024 * 1024;
    public static final String REQUEST_TOO_LARGE = "Tổng dung lượng yêu cầu tải lên tối đa 30 MB. Ảnh tối đa 5 MB và âm thanh tối đa 20 MB.";
    public static final class TooLarge extends IllegalArgumentException {
        TooLarge(String message) { super(message); }
    }
    public record Upload(String filename,String type,Path file,long size,String hash) implements AutoCloseable {
        @Override public void close() { deleteTemporary(file); }
    }
    public record Stored(String key,String filename,String type,long size,String hash) {}
    public static final class Unavailable extends IOException {
        public Unavailable() { super("Kho tệp câu hỏi tạm thời không khả dụng. Vui lòng thử lại."); }
    }
    private interface Storage {
        String key(String id) throws IOException;
        void write(String key, Upload upload) throws IOException;
        void delete(String key) throws IOException;
    }
    private static final System.Logger LOG = System.getLogger(QuestionMedia.class.getName());
    private static final String S3_PREFIX = "question-media/s3/";
    private static final String UUID_PATTERN = "[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}";
    private static QuestionMediaS3 s3;
    private QuestionMedia() {}

    public static Upload upload(Part part,boolean image)throws IOException{
        if(part==null || part.getSize()==0)return null;
        int limit=image?MAX_IMAGE_BYTES:MAX_AUDIO_BYTES;
        String tooLarge=image?"Ảnh câu hỏi tối đa 5 MB.":"Âm thanh câu hỏi tối đa 20 MB.";
        if(part.getSize()>limit)throw new TooLarge(tooLarge);
        Path file=Files.createTempFile("question-media-", ".upload");
        boolean accepted=false;
        try{
            var digest=sha256();
            long size=0;
            try(var source=new DigestInputStream(part.getInputStream(),digest);var output=Files.newOutputStream(file)){
                byte[] buffer=new byte[64*1024];
                for(int read;(read=source.read(buffer))!=-1;){
                    size+=read;
                    if(size>limit)throw new TooLarge(tooLarge);
                    output.write(buffer,0,read);
                }
            }
            byte[] header;
            try(var source=Files.newInputStream(file)){header=source.readNBytes(12);}
            String type=null;
            if(image){
                if(prefix(header,0,255,216,255) && imageHeader(file))type="image/jpeg";
                else if(prefix(header,0,137,80,78,71,13,10,26,10) && imageHeader(file))type="image/png";
            }else{
                if(mp3(file,header,size))type="audio/mpeg";
                else if(prefix(header,0,82,73,70,70) && prefix(header,8,87,65,86,69) && wave(file,header,size))type="audio/wav";
            }
            if(type==null)throw new IllegalArgumentException(image?"Chọn ảnh PNG hoặc JPEG.":"Chọn âm thanh MP3 hoặc WAV.");
            String name=Objects.toString(part.getSubmittedFileName(),"").replace('\\','/');
            name=name.substring(name.lastIndexOf('/')+1).replaceAll("[\\p{Cntrl}]","");
            if(name.isBlank())name=image?"image":"audio";
            if(name.length()>255)name=name.substring(0,255);
            accepted=true;
            return new Upload(name,type,file,size,HexFormat.of().formatHex(digest.digest()));
        }finally{
            if(!accepted)deleteTemporary(file);
        }
    }
    private static MessageDigest sha256() {
        try{return MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    private static void deleteTemporary(Path file) {
        try{Files.deleteIfExists(file);}
        catch(IOException failure){LOG.log(System.Logger.Level.WARNING,"Cannot remove question upload temp file {0}",file.getFileName());}
    }
    private static boolean imageHeader(Path file) {
        try (var stream = new FileImageInputStream(file.toFile())) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) return false;
            var reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                return reader.getWidth(0) > 0 && reader.getHeight(0) > 0;
            } finally { reader.dispose(); }
        } catch (IOException | RuntimeException invalid) { return false; }
    }
    private static boolean wave(Path file,byte[] header,long size) {
        long declared = Integer.toUnsignedLong(java.nio.ByteBuffer.wrap(header, 4, 4)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt());
        if (declared + 8 > size) return false;
        try (var audio = AudioSystem.getAudioInputStream(file.toFile())) {
            return audio.getFrameLength() > 0 && audio.getFormat().getFrameSize() > 0
                    && audio.getFrameLength() <= size / audio.getFormat().getFrameSize();
        } catch (IOException | UnsupportedAudioFileException invalid) { return false; }
    }
    private static boolean mp3(Path file,byte[] bytes,long size)throws IOException {
        int start = 0;
        if (prefix(bytes, 0, 73, 68, 51)) {
            if (bytes.length < 10) return false;
            for (int i = 6; i < 10; i++) {
                if (bytes[i] < 0) return false;
                start = (start << 7) | bytes[i];
            }
            start += (bytes[3] == 4 && (bytes[5] & 16) != 0) ? 20 : 10;
        }
        if(size-start<4)return false;
        if(start!=0){
            try(var source=Files.newInputStream(file)){source.skipNBytes(start);bytes=source.readNBytes(4);}
        }
        if (!prefix(bytes, 0, 255) || bytes.length < 4) return false;
        int flags = bytes[1] & 255, meta = bytes[2] & 255;
        int version = (flags >> 3) & 3, bitrate = meta >> 4, sample = (meta >> 2) & 3;
        if ((flags & 0xe6) != 0xe2 || version == 1 || bitrate == 0 || bitrate == 15 || sample == 3) return false;
        int[] rates = version == 3 ? new int[]{0,32,40,48,56,64,80,96,112,128,160,192,224,256,320}
                : new int[]{0,8,16,24,32,40,48,56,64,80,96,112,128,144,160};
        int frequency = new int[]{44100,48000,32000}[sample] / (version == 3 ? 1 : version == 2 ? 2 : 4);
        int frame = (version == 3 ? 144000 : 72000) * rates[bitrate] / frequency + ((meta >> 1) & 1);
        return size - start >= frame;
    }
    private static boolean prefix(byte[] b,int offset,int... bytes){
        if(b.length<offset+bytes.length)return false;
        for(int i=0;i<bytes.length;i++)if((b[offset+i]&255)!=bytes[i])return false;
        return true;
    }
    private static Path path(String key){
        if(!key.matches("question-media/"+UUID_PATTERN))throw new NoSuchElementException();
        Path base=Path.of(System.getProperty("catalina.base"),"private","question-media");
        if(Files.isSymbolicLink(base) || Files.isSymbolicLink(base.getParent()))throw new SecurityException();
        return base.resolve(key.substring("question-media/".length()));
    }
    private static final Storage LOCAL = new Storage() {
        public String key(String id) { return "question-media/" + id; }
        public void write(String key, Upload upload) throws IOException {
            Path target = path(key);
            Files.createDirectories(target.getParent());
            try(var source=Files.newInputStream(upload.file())){Files.copy(source,target);}
        }
        public void delete(String key) throws IOException { Files.deleteIfExists(path(key)); }
    };
    private static final Storage S3 = new Storage() {
        public String key(String id) throws IOException { return S3_PREFIX + QuestionMediaS3.newObjectKey(id); }
        public void write(String key, Upload upload) throws IOException { remote().put(objectKey(key), upload); }
        public void delete(String key) throws IOException { remote().delete(objectKey(key)); }
    };
    private static Storage writer() throws IOException {
        String mode = System.getenv("QUESTION_MEDIA_STORAGE");
        if (mode == null || "LOCAL".equalsIgnoreCase(mode.strip())) return LOCAL;
        if ("S3".equalsIgnoreCase(mode.strip())) return S3;
        throw new Unavailable();
    }
    private static synchronized QuestionMediaS3 remote() throws IOException {
        if (s3 == null) s3 = QuestionMediaS3.configured();
        return s3;
    }
    public static boolean isRemote(String key) { return key.startsWith(S3_PREFIX); }
    private static String objectKey(String ref) {
        String key = ref.substring(S3_PREFIX.length());
        if (!key.matches("questions/(_validation/"+UUID_PATTERN+"/)?"+UUID_PATTERN)) throw new NoSuchElementException();
        return key;
    }
    public static String redirect(String key, Duration validity) throws IOException {
        return remote().sign(objectKey(key), validity);
    }
    public static Stored store(Upload upload)throws IOException{
        Storage storage = writer();
        String key = storage.key(UUID.randomUUID().toString());
        try{
            storage.write(key,upload);
            return new Stored(key,upload.filename(),upload.type(),upload.size(),upload.hash());
        }
        catch(FileAlreadyExistsException collision){throw new Unavailable();}
        catch(IOException fail){discard(key);throw new Unavailable();}
    }
    static void discard(String key){
        try { (isRemote(key) ? S3 : LOCAL).delete(key); }
        catch(IOException | RuntimeException failure) { pendingCleanup(key); }
    }
    static void pendingCleanup(String key) {
        LOG.log(System.Logger.Level.WARNING, "Question media cleanup needs reconciliation for {0}", key);
    }
    public static InputStream open(String key)throws IOException{
        return Files.newInputStream(path(key),LinkOption.NOFOLLOW_LINKS);
    }
    @WebListener
    public static final class Lifecycle implements ServletContextListener {
        @Override public void contextDestroyed(ServletContextEvent event) {
            synchronized (QuestionMedia.class) {
                if (s3 != null) { s3.close(); s3 = null; }
            }
        }
    }
}
