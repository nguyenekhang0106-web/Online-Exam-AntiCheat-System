package vn.edu.onlineexam.controller;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import vn.edu.onlineexam.service.QuestionMedia;

final class QuestionMediaResponse {
    private static final Pattern RANGE=Pattern.compile("bytes=([0-9]*)-([0-9]*)");
    private QuestionMediaResponse() {}
    static void send(HttpServletRequest request,HttpServletResponse response,Map<String,Object> media)throws IOException{
        String type=(String)media.get("media_type");
        if(!Set.of("image/png","image/jpeg","audio/mpeg","audio/wav").contains(type)){
            response.sendError(404);return;
        }
        long size=((Number)media.get("size_bytes")).longValue();
        String key = (String) media.get("storage_key");
        if (QuestionMedia.isRemote(key)) {
            response.setHeader("Cache-Control","private, no-store");
            response.setHeader("Referrer-Policy","no-referrer");
            response.setHeader("X-Content-Type-Options","nosniff");
            if ("HEAD".equals(request.getMethod())) {
                response.setContentType(type);
                response.setContentLengthLong(size);
                if (type.startsWith("audio/")) response.setHeader("Accept-Ranges","bytes");
                return;
            }
            long seconds = 120;
            if (media.get("media_deadline") instanceof Instant deadline) {
                seconds = Math.min(seconds, Duration.between(Instant.now(), deadline).toSeconds());
            }
            if (seconds <= 0) { response.sendError(403); return; }
            try {
                String url = QuestionMedia.redirect(key, Duration.ofSeconds(seconds));
                response.setStatus(307);
                response.setHeader("Location",url);
            } catch (QuestionMedia.Unavailable unavailable) { response.sendError(503, unavailable.getMessage()); }
            return;
        }
        long first=0,last=size-1;
        String range=request.getHeader("Range");
        boolean partial=range!=null && type.startsWith("audio/");
        if(type.startsWith("audio/"))response.setHeader("Accept-Ranges","bytes");
        if(partial){
            try{
                var match=RANGE.matcher(range);
                if(!match.matches() || match.group(1).isEmpty() && match.group(2).isEmpty())throw new IllegalArgumentException();
                if(match.group(1).isEmpty())first=Math.max(0,size-Long.parseLong(match.group(2)));
                else{
                    first=Long.parseLong(match.group(1));
                    if(!match.group(2).isEmpty())last=Math.min(last,Long.parseLong(match.group(2)));
                }
                if(first>last)throw new IllegalArgumentException();
            }catch(IllegalArgumentException invalid){
                response.setHeader("Content-Range","bytes */"+size);
                response.setStatus(416);
                return;
            }
        }
        try(var source=QuestionMedia.open(key)){
            long length=last-first+1;
            if(partial){
                source.skipNBytes(first);
                response.setStatus(206);
                response.setHeader("Content-Range","bytes "+first+"-"+last+"/"+size);
            }
            response.setContentType(type);
            response.setContentLengthLong(length);
            response.setHeader("Cache-Control","private, no-store");
            response.setHeader("X-Content-Type-Options","nosniff");
            response.setHeader("Content-Security-Policy","sandbox");
            if(!"HEAD".equals(request.getMethod())){
                if(partial){
                    var output=response.getOutputStream();
                    byte[] buffer=new byte[64*1024];
                    long remaining=length;
                    while(remaining>0){
                        int read=source.read(buffer,0,(int)Math.min(buffer.length,remaining));
                        if(read<0)break;
                        output.write(buffer,0,read);
                        remaining-=read;
                    }
                }else source.transferTo(response.getOutputStream());
            }
        }catch(NoSuchFileException missing){response.sendError(404);}
    }
}
