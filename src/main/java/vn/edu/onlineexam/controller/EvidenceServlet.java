package vn.edu.onlineexam.controller;

import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.*;
import java.nio.file.*;
import java.sql.SQLException;
import java.util.NoSuchElementException;
import java.util.concurrent.*;
import vn.edu.onlineexam.service.*;
import vn.edu.onlineexam.util.ConnectionFactory;

@WebServlet(urlPatterns={"/student/proctoring/evidence","/teacher/proctoring/evidence","/admin/proctoring/evidence"},loadOnStartup=1)
public final class EvidenceServlet extends HttpServlet {
    private EvidenceService service;
    private ScheduledExecutorService cleaner;
    public void init(){
        String configured=System.getenv("ONLINE_EXAM_EVIDENCE_DIR");
        Path root=(configured!=null && !configured.isBlank())
            ? Path.of(configured.strip()).toAbsolutePath().normalize()
            : Path.of(System.getProperty("catalina.base"),"private","online-exam-evidence").toAbsolutePath().normalize();
        String webroot=getServletContext()!=null ? getServletContext().getRealPath("/") : null;
        if(webroot!=null && root.startsWith(Path.of(webroot).toAbsolutePath().normalize())){
            throw new IllegalStateException("Evidence storage directory must be outside webroot");
        }
        service=EvidenceService.configured(new JdbcUnitOfWork(ConnectionFactory.lazyFromEnvironment()),root);
        getServletContext().setAttribute(EvidenceService.class.getName(),service);
        cleaner=Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon(true).name("exam-evidence-cleanup").factory());
        cleaner.scheduleWithFixedDelay(()->{
            try{service.sweep();}catch(Exception unavailable){getServletContext().log("Evidence cleanup will retry.");}
        },1,10,TimeUnit.MINUTES);
    }
    public void destroy(){
        if(cleaner!=null)cleaner.shutdownNow();
        if(service!=null)service.close();
    }
    protected void doPost(HttpServletRequest r,HttpServletResponse s)throws IOException{
        s.setHeader("Cache-Control","no-store");
        if(!"/student/proctoring/evidence".equals(r.getServletPath())){s.sendError(403);return;}
        try{
            boolean failed="failed".equals(r.getHeader("X-Evidence-Result"));
            if(!failed && !"image/jpeg".equalsIgnoreCase(r.getContentType())){s.sendError(415);return;}
            if(r.getContentLengthLong()>EvidenceService.MAX_BYTES){s.sendError(413);return;}
            byte[] data=r.getInputStream().readNBytes(failed?1:EvidenceService.MAX_BYTES+1);
            if(data.length>EvidenceService.MAX_BYTES){s.sendError(413);return;}
            if(failed && data.length>0)throw new IllegalArgumentException();
            String key=r.getParameter("key");if(key==null)throw new IllegalArgumentException();
            service.upload(ProctoringEventServlet.access(r),Long.parseLong(r.getParameter("attempt")),key,failed?null:data,r.getHeader("X-Exam-Client"));
            s.setStatus(204);
        }catch(ProctoringService.Limited limit){s.setHeader("Retry-After","60");s.sendError(429);}
        catch(SecurityException denied){s.sendError(403);}catch(NoSuchElementException missing){s.sendError(404);}
        catch(IllegalStateException closed){s.sendError(409);}catch(IllegalArgumentException invalid){s.sendError(400);}
        catch(SQLException unavailable){s.sendError(503);}
    }
    protected void doGet(HttpServletRequest r,HttpServletResponse s)throws IOException{
        s.setHeader("Cache-Control","private, no-store");s.setHeader("X-Content-Type-Options","nosniff");
        if(r.getServletPath().startsWith("/student/")){s.sendError(403);return;}
        try{
            var data=service.read(ProctoringEventServlet.access(r),Long.parseLong(r.getParameter("attempt")),Long.parseLong(r.getParameter("event")));
            s.setHeader("Content-Disposition","inline");
            s.setContentType("image/jpeg");s.setContentLength(data.length);s.getOutputStream().write(data);
        }catch(SecurityException denied){s.sendError(403);}catch(NoSuchElementException missing){s.sendError(404);}
        catch(IllegalArgumentException invalid){s.sendError(400);}catch(SQLException unavailable){s.sendError(503);}
    }
}
