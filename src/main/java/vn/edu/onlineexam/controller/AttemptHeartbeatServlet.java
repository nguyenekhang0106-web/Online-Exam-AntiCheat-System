package vn.edu.onlineexam.controller;

import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.SQLException;
import java.util.*;
import vn.edu.onlineexam.service.*;
import vn.edu.onlineexam.util.ConnectionFactory;

@WebServlet("/student/proctoring/heartbeat")
public final class AttemptHeartbeatServlet extends HttpServlet {
    private final AttemptContactService service=new AttemptContactService(new JdbcUnitOfWork(()->ConnectionFactory.fromEnvironment().open()));
    @Override protected void doPost(HttpServletRequest request,HttpServletResponse response)throws IOException {
        response.setHeader("Cache-Control","no-store");
        try{
            var params=request.getParameterMap();
            if(!params.keySet().containsAll(Set.of("attempt","csrf")) || !Set.of("attempt","csrf","client","lease").containsAll(params.keySet())
                || params.values().stream().anyMatch(v->v.length!=1))throw new IllegalArgumentException();
            long id=Long.parseLong(request.getParameter("attempt"));
            if(id<1)throw new IllegalArgumentException();
            var session=request.getSession(false);
            String ref=session==null?null:(String)session.getAttribute("sessionRef");
            if(ref==null){response.setStatus(401);return;}
            String operation=Objects.requireNonNullElse(request.getParameter("lease"),"");
            if(!Set.of("","claim","resume","release").contains(operation))throw new IllegalArgumentException();
            var contact=service.heartbeat(id,ref,request.getParameter("client"),operation);
            if(contact.ticket()!=null)response.setHeader("X-Exam-View",contact.ticket());
            if(contact.notice()!=null)response.setHeader("X-Exam-Notice",contact.notice());
            if(contact.forced())response.setHeader("X-Attempt-State","FORCED_SUBMITTED");
            if(contact.blocked())response.setHeader("X-Exam-Client-State","BLOCKED");
            response.setStatus(contact.blocked()?409:204);
        }catch(AttemptContactService.InvalidSession expired){response.setStatus(401);}
        catch(SecurityException denied){response.setStatus(403);}
        catch(NoSuchElementException missing){response.setStatus(404);}
        catch(IllegalArgumentException invalid){response.setStatus(400);}
        catch(ExamClientLease.Denied lost){response.setHeader("X-Exam-Client-State","LOST");response.setStatus(409);}
        catch(IllegalStateException closed){response.setStatus(409);}
        catch(SQLException unavailable){response.setStatus(503);}
    }
}
