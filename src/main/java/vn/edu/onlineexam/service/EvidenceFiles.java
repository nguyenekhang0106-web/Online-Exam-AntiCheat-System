package vn.edu.onlineexam.service;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.NoSuchElementException;
import java.util.regex.Pattern;

final class EvidenceFiles {
    private static final Pattern FILENAME=Pattern.compile("[1-9][0-9]{0,17}-[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.jpg");
    final Path root;

    EvidenceFiles(Path root){this.root=root.toAbsolutePath().normalize();}

    static boolean isFilename(String key){return key!=null && FILENAME.matcher(key).matches();}

    Path file(String key){
        if(!isFilename(key) || Files.isSymbolicLink(root))throw new SecurityException();
        Path file=root.resolve(key);
        if(Files.isSymbolicLink(file))throw new SecurityException();
        return file;
    }

    byte[] read(String key)throws IOException{
        try(var input=Files.newInputStream(file(key),LinkOption.NOFOLLOW_LINKS)){
            return input.readNBytes(EvidenceService.MAX_BYTES+1);
        }catch(NoSuchFileException missing){throw new NoSuchElementException();}
    }

    static String sha256(byte[] jpeg){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(jpeg));}
        catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }

    static boolean matches(byte[] jpeg,long size,String sha256){
        return jpeg.length<=EvidenceService.MAX_BYTES && jpeg.length==size && sha256(jpeg).equals(sha256);
    }

    Path journal(String environment){
        Path dir=root.resolve("pending-s3-"+environment);
        if(Files.isSymbolicLink(root) || Files.isSymbolicLink(dir))throw new SecurityException();
        return dir;
    }

    // A persistent filename records the object before PUT. Keep the OS lock through publication.
    record Pending(Path marker,FileChannel channel,FileLock lock) implements AutoCloseable {
        @Override public void close()throws IOException{channel.close();}
    }

    static Pending pending(Path marker,boolean create)throws IOException{
        FileChannel channel=null;
        boolean taken=false;
        try{
            channel=create
                ? FileChannel.open(marker,StandardOpenOption.CREATE,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)
                : FileChannel.open(marker,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
            var lock=channel.tryLock();
            if(lock==null)return null;
            if(create)channel.force(true);
            taken=true;
            return new Pending(marker,channel,lock);
        }catch(OverlappingFileLockException | NoSuchFileException busy){return null;}
        finally{if(!taken && channel!=null)channel.close();}
    }
}
