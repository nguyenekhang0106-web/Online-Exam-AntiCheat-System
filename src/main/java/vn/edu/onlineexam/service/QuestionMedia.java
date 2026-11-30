package vn.edu.onlineexam.service;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import jakarta.servlet.http.Part;

public final class QuestionMedia {
    public static final int MAX_FILE = 5 * 1024 * 1024;
    public record Upload(String filename,String type,byte[] bytes) {}
    public record Stored(String key,String filename,String type,long size,String hash) {}
    private QuestionMedia() {}

    public static Upload upload(Part part,boolean image)throws IOException{
        if(part==null || part.getSize()==0)return null;
        if(part.getSize()>MAX_FILE)throw new IllegalArgumentException("Mỗi tệp tối đa 5 MB.");
        byte[] b;
        try(var stream=part.getInputStream()){b=stream.readNBytes(MAX_FILE+1);}
        if(b.length>MAX_FILE)throw new IllegalArgumentException("Mỗi tệp tối đa 5 MB.");
        String type=null;
        if(image){
            if(prefix(b,0,255,216,255))type="image/jpeg";
            else if(prefix(b,0,137,80,78,71,13,10,26,10))type="image/png";
        }else{
            if(prefix(b,0,73,68,51) || b.length>=4 && (b[0]&255)==255 && (b[1]&0xe6)==0xe2)type="audio/mpeg";
            else if(prefix(b,0,82,73,70,70) && prefix(b,8,87,65,86,69))type="audio/wav";
        }
        if(type==null)throw new IllegalArgumentException(image?"Chọn ảnh PNG hoặc JPEG.":"Chọn âm thanh MP3 hoặc WAV.");
        String name=Objects.toString(part.getSubmittedFileName(),"").replace('\\','/');
        name=name.substring(name.lastIndexOf('/')+1).replaceAll("[\\p{Cntrl}]","");
        if(name.isBlank())name=image?"image":"audio";
        if(name.length()>255)name=name.substring(0,255);
        return new Upload(name,type,b);
    }
    private static boolean prefix(byte[] b,int offset,int... bytes){
        if(b.length<offset+bytes.length)return false;
        for(int i=0;i<bytes.length;i++)if((b[offset+i]&255)!=bytes[i])return false;
        return true;
    }
    private static Path path(String key){
        if(!key.matches("question-media/[0-9a-f-]{36}"))throw new NoSuchElementException();
        Path base=Path.of(System.getProperty("catalina.base"),"private","question-media");
        if(Files.isSymbolicLink(base) || Files.isSymbolicLink(base.getParent()))throw new SecurityException();
        return base.resolve(key.substring("question-media/".length()));
    }
    public static Stored store(Upload upload)throws IOException{
        String key="question-media/"+UUID.randomUUID();
        Path target=path(key);
        Files.createDirectories(target.getParent());
        try{
            Files.write(target,upload.bytes(),StandardOpenOption.CREATE_NEW,LinkOption.NOFOLLOW_LINKS);
            return new Stored(key,upload.filename(),upload.type(),upload.bytes().length,
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(upload.bytes())));
        }catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
        catch(IOException fail){delete(key);throw fail;}
    }
    public static void delete(String key){
        try{Files.deleteIfExists(path(key));}catch(IOException ignored){}
    }
    public static InputStream open(String key)throws IOException{
        return Files.newInputStream(path(key),LinkOption.NOFOLLOW_LINKS);
    }
}
