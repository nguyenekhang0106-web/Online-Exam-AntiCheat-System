package vn.edu.onlineexam.controller;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.SQLException;
import vn.edu.onlineexam.model.AuthUser;
import vn.edu.onlineexam.service.DashboardService;
import vn.edu.onlineexam.util.ConnectionFactory;

@WebServlet("/teacher/proctoring/dashboard")
public final class DashboardPageServlet extends HttpServlet {
    private final DashboardService service=new DashboardService(()->ConnectionFactory.fromEnvironment().open());

    protected void doGet(HttpServletRequest req,HttpServletResponse res) throws IOException,ServletException {
        res.setHeader("Cache-Control","no-store");
        try {
            String param=req.getParameter("examId");
            long id=param==null ? 0 : Long.parseLong(param);
            if(param!=null && id<=0) throw new NumberFormatException();
            var choices=service.choices((AuthUser)req.getAttribute("authenticatedUser"));
            if(id!=0 && choices.stream().noneMatch(e->e.id()==id)){res.sendError(404);return;}
            req.setAttribute("exams",choices);
            req.setAttribute("selectedExam",id);
            req.getRequestDispatcher("/WEB-INF/views/proctoring/dashboard.jsp").forward(req,res);
        } catch(NumberFormatException e){res.sendError(400);}
          catch(SecurityException e){res.sendError(403);}
          catch(SQLException e){res.sendError(503);}
    }
}
