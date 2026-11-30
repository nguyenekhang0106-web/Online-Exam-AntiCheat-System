package vn.edu.onlineexam.controller;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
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
        try(var source=QuestionMedia.open((String)media.get("storage_key"))){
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
                if(partial)response.getOutputStream().write(source.readNBytes(Math.toIntExact(length)));
                else source.transferTo(response.getOutputStream());
            }
        }catch(NoSuchFileException missing){response.sendError(404);}
    }
}
