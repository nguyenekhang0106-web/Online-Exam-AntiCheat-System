package vn.edu.onlineexam.controller;

import jakarta.servlet.*;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.SQLException;
import java.util.*;
import vn.edu.onlineexam.service.*;
import vn.edu.onlineexam.util.ConnectionFactory;

@WebServlet({"/student/proctoring/warnings","/teacher/proctoring/warnings","/student/proctoring/warnings/claim","/student/proctoring/warnings/ack"})
public final class ProctoringWarningServlet extends HttpServlet {
    private final ProctoringService service=new ProctoringService(new JdbcUnitOfWork(()->ConnectionFactory.fromEnvironment().open()));
    @Override protected void doPost(HttpServletRequest r,HttpServletResponse s)throws IOException {
        s.setHeader("Cache-Control","no-store");
        boolean ack=r.getServletPath().endsWith("/ack");
        if(!ack && !r.getServletPath().endsWith("/claim")){s.sendError(405);return;}
        try {
            String token=ack?UUID.fromString(Objects.requireNonNullElse(r.getParameter("token"),"")).toString():null;
            var row=service.delivery(ProctoringEventServlet.access(r),Long.parseLong(r.getParameter("attempt")),token,r.getHeader("X-Exam-Client"));
            if(row.containsKey("terminal")){s.setHeader("X-Attempt-State","FORCED_SUBMITTED");s.setStatus(204);return;}
            if(row.containsKey("expiredClaim")){s.setStatus(409);return;}
            if(row.containsKey("warningInactive"))s.setHeader("X-Warning-Availability","LEGACY_INACTIVE");
            if(row.containsKey("count"))s.setHeader("X-Warning-Count",row.get("count").toString());
            if(row.get("limit")!=null)s.setHeader("X-Warning-Limit",row.get("limit").toString());
            if(row.get("penalty")!=null)s.setHeader("X-Warning-Penalty",row.get("penalty").toString());
            if(!row.containsKey("token")){s.setStatus(204);return;}
            s.setHeader("X-Warning-Claim",row.get("token").toString());
            s.setHeader("X-Warning-Id",row.get("id").toString());
            s.setHeader("X-Warning-Rule",row.get("rule_code").toString());
            s.setContentType("text/plain;charset=UTF-8");
            s.getWriter().print(row.get("body"));
        }catch(ExamClientLease.Denied lost){s.setStatus(409);}
        catch(IllegalArgumentException ex){s.sendError(400);}
        catch(SecurityException ex){s.sendError(403);}
        catch(NoSuchElementException ex){s.sendError(404);}
        catch(SQLException ex){s.sendError(503);}
    }
    @Override protected void doGet(HttpServletRequest r,HttpServletResponse s)throws IOException,ServletException {
        s.setHeader("Cache-Control","no-store");
        if(!r.getServletPath().endsWith("/warnings")){s.sendError(405);return;}
        try {
            int page=Integer.parseInt(Objects.requireNonNullElse(r.getParameter("page"),"1"));
            if(page<1)throw new IllegalArgumentException();
            var rows=service.warningHistory(ProctoringEventServlet.access(r),page);
            r.setAttribute("warnings",rows.subList(0,Math.min(20,rows.size())));
            r.setAttribute("more",rows.size()>20);
            r.setAttribute("pageNumber",page);
            r.getRequestDispatcher("/WEB-INF/views/proctoring/warnings.jsp").forward(r,s);
        }catch(IllegalArgumentException ex){s.sendError(400);}
        catch(SecurityException ex){s.sendError(403);}
        catch(SQLException ex){s.sendError(503);}
    }
}
