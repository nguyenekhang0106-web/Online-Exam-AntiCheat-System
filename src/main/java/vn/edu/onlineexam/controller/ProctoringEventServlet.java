package vn.edu.onlineexam.controller;

import jakarta.servlet.*;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.SQLException;
import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.*;
import vn.edu.onlineexam.dao.ProctoringEventDao.Filter;
import vn.edu.onlineexam.model.AuthUser;
import vn.edu.onlineexam.service.*;
import vn.edu.onlineexam.service.QuestionBankService.Access;
import vn.edu.onlineexam.util.ConnectionFactory;

@WebServlet({"/student/proctoring/events","/teacher/proctoring/events","/admin/proctoring/events"})
public final class ProctoringEventServlet extends HttpServlet {
    private final ProctoringService service=new ProctoringService(new JdbcUnitOfWork(()->ConnectionFactory.fromEnvironment().open()));
    static Access access(HttpServletRequest r){
        return new Access((AuthUser)r.getAttribute("authenticatedUser"),(String)r.getAttribute("roleLabel"),(String)r.getSession(false).getAttribute("sessionRef"));
    }
    private static String blank(HttpServletRequest r,String key){String v=r.getParameter(key);return v==null || v.isBlank()?null:v;}
    private static Long id(HttpServletRequest r,String key){
        String value=r.getParameter(key);if(value==null || value.isBlank())return null;
        long n=Long.parseLong(value);if(n<1)throw new IllegalArgumentException();return n;
    }
    private static LocalDateTime time(String value){
        if(value==null || value.isBlank())return null;
        if(!value.endsWith("Z"))throw new IllegalArgumentException();
        return LocalDateTime.ofInstant(Instant.parse(value),ZoneOffset.UTC);
    }
    private static LocalDateTime filterTime(String value,boolean vietnam){
        if(value==null || value.endsWith("Z"))return time(value);
        return vietnam?vn.edu.onlineexam.util.VietnamTime.utc(value):LocalDateTime.parse(value);
    }
    @Override protected void doPost(HttpServletRequest r,HttpServletResponse s)throws IOException{
        s.setHeader("Cache-Control","no-store");
        if(!r.getServletPath().startsWith("/student/")){s.sendError(403);return;}
        try{
            var allowed=Set.of("csrf","attempt","key","code","occurred","photoExpected");
            for(var field:r.getParameterMap().entrySet())if(!allowed.contains(field.getKey()) || field.getValue().length!=1)throw new IllegalArgumentException();
            Long attempt=id(r,"attempt");if(attempt==null)throw new IllegalArgumentException();
            var receipt=service.receive(access(r),attempt,r.getParameter("key"),r.getParameter("code"),time(r.getParameter("occurred")),"1".equals(r.getParameter("photoExpected")),r.getHeader("X-Exam-Client"));
            if(receipt.forced())s.setHeader("X-Attempt-State","FORCED_SUBMITTED");
            if(receipt.remind())s.setHeader("X-Exam-Notice",r.getParameter("code"));
            s.setStatus(receipt.created()?201:204);
        }catch(ProctoringService.Limited e){s.setHeader("Retry-After","60");s.sendError(429);}
        catch(IllegalArgumentException|DateTimeParseException e){s.sendError(400);}
        catch(NoSuchElementException e){s.sendError(404);}catch(SecurityException e){s.sendError(403);}
        catch(IllegalStateException e){s.sendError(409);}catch(SQLException e){s.sendError(503);}
    }
    @Override protected void doGet(HttpServletRequest r,HttpServletResponse s)throws ServletException,IOException{
        s.setHeader("Cache-Control","no-store");
        if(r.getServletPath().startsWith("/student/")){s.sendError(403);return;}
        try{
            String sort=Objects.requireNonNullElse(r.getParameter("sort"),"newest");
            if(!Set.of("oldest","newest").contains(sort))throw new IllegalArgumentException();
            boolean vietnam="VN".equals(r.getParameter("timeZone"));
            var f=new Filter(id(r,"id"),id(r,"attempt"),id(r,"student"),blank(r,"code"),blank(r,"source"),filterTime(blank(r,"from"),vietnam),filterTime(blank(r,"until"),vietnam),
                    Integer.parseInt(Objects.requireNonNullElse(r.getParameter("page"),"1")),Integer.parseInt(Objects.requireNonNullElse(r.getParameter("size"),"20")),sort.equals("oldest"),blank(r,"q"),blank(r,"studentCode"));
            r.setAttribute("filter",f);
            r.setAttribute("result",service.history(access(r),f));
            r.getRequestDispatcher("/WEB-INF/views/proctoring/events.jsp").forward(r,s);
        }catch(IllegalArgumentException|DateTimeParseException e){s.sendError(400);}catch(SecurityException e){s.sendError(403);}catch(SQLException e){
            getServletContext().log("Không thể đọc dữ liệu đánh giá giám sát.");
            s.sendError(503);
        }
    }
}
