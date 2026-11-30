package vn.edu.onlineexam.controller;

import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.SQLException;
import java.util.*;
import vn.edu.onlineexam.model.*;
import vn.edu.onlineexam.service.DashboardService;
import vn.edu.onlineexam.util.ConnectionFactory;

@WebServlet({"/teacher/proctoring/dashboard/summary","/teacher/proctoring/dashboard/participants","/teacher/proctoring/dashboard/events"})
public final class DashboardServlet extends HttpServlet {
    private final DashboardService service=new DashboardService(ConnectionFactory.lazyFromEnvironment());
    private static String param(HttpServletRequest r,String name,String fallback) {
        return Objects.requireNonNullElse(r.getParameter(name),fallback);
    }
    protected void doGet(HttpServletRequest req,HttpServletResponse res) throws IOException {
        res.setContentType("application/json;charset=UTF-8");
        res.setHeader("Cache-Control","no-store");
        String path=req.getServletPath();
        String view=path.substring(path.lastIndexOf('/')+1);
        try {
            var allowed=switch(view) {
                case "summary" -> Set.of("examId");
                case "participants" -> Set.of("examId","page","pageSize","q","status","connection","warned","sort","camera");
                default -> Set.of("examId","page","pageSize","q","status","connection","warned","sort");
            };
            for(var entry:req.getParameterMap().entrySet())
                if(!allowed.contains(entry.getKey()) || entry.getValue().length!=1) throw new IllegalArgumentException();
            Boolean warned=switch(param(req,"warned","")) {
                case "" -> null; case "true" -> true; case "false" -> false; default -> throw new IllegalArgumentException();
            };
            String sort=param(req,"sort","newest");
            if(view.equals("events") && sort.equals("ai")) throw new IllegalArgumentException();
            var query=new DashboardQuery(Long.parseLong(req.getParameter("examId")),Integer.parseInt(param(req,"page","1")),
                    Integer.parseInt(param(req,"pageSize","20")),param(req,"q","").strip(),param(req,"status",""),
                    param(req,"connection",""),warned,sort,param(req,"camera",""));
            res.getWriter().write(service.read((AuthUser)req.getAttribute("authenticatedUser"),view,query).json());
        } catch (IllegalArgumentException e) { error(res,400,"invalid_parameters"); }
          catch (NoSuchElementException e) { error(res,404,"exam_not_found"); }
          catch (SecurityException e) { error(res,403,"forbidden"); }
          catch (SQLException | IllegalStateException e) { error(res,503,"dashboard_unavailable"); }
    }
    private static void error(HttpServletResponse res,int status,String code) throws IOException {
        res.setStatus(status);
        res.getWriter().write("{\"error\":\""+code+"\"}");
    }
}
