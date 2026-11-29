package vn.edu.onlineexam.controller;

import jakarta.servlet.*;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.*;
import vn.edu.onlineexam.model.AuthUser;
import vn.edu.onlineexam.model.ClassDirectory.Query;
import vn.edu.onlineexam.model.SubjectPage.Scope;
import vn.edu.onlineexam.service.*;
import vn.edu.onlineexam.util.ConnectionFactory;

@WebServlet({"/admin/classes","/teacher/classes","/student/classes","/admin/classes/detail","/teacher/classes/detail",
        "/student/classes/detail","/admin/classes/new","/admin/classes/edit","/admin/classes/archive","/admin/classes/membership"})
public final class SchoolClassServlet extends HttpServlet {
    private final ClassManagementService service=new ClassManagementService(new JdbcUnitOfWork(()->ConnectionFactory.fromEnvironment().open()));
    private Query query(HttpServletRequest req){
        String dir=Objects.requireNonNullElse(req.getParameter("direction"),"ASC");
        if(!Set.of("ASC","DESC").contains(dir))throw new IllegalArgumentException();
        return new Query(Objects.requireNonNullElse(req.getParameter("q"),"").strip(),Objects.requireNonNullElse(req.getParameter("status"),""),
                Integer.parseInt(Objects.requireNonNullElse(req.getParameter("page"),"1")),Integer.parseInt(Objects.requireNonNullElse(req.getParameter("size"),"20")),dir.equals("DESC"));
    }
    private void view(HttpServletRequest req,HttpServletResponse res,String name) throws IOException,ServletException {
        req.getRequestDispatcher("/WEB-INF/views/academic/class-"+name+".jsp").forward(req,res);
    }
    private static boolean partial(HttpServletRequest req){
        return "crud-form".equals(req.getHeader("X-Partial-Update"));
    }
    private static void plainError(HttpServletResponse res,int status,String message) throws IOException {
        res.setStatus(status);
        res.setContentType("text/plain;charset=UTF-8");
        res.getWriter().print(message==null?"Yêu cầu không hợp lệ.":message);
    }
    @Override protected void doGet(HttpServletRequest req,HttpServletResponse res) throws IOException,ServletException {
        res.setHeader("Cache-Control","no-store");
        String path=req.getServletPath();
        if(partial(req) && (path.endsWith("/edit") || path.endsWith("/detail"))){
            res.setHeader("X-CRUD-Region",path.endsWith("/edit")?"class-form":"class-detail");
        }
        Scope role=Scope.valueOf(path.split("/")[1].toUpperCase(Locale.ROOT));
        var actor=(AuthUser)req.getAttribute("authenticatedUser");
        try{
            if(path.endsWith("/classes")){req.setAttribute("result",service.list(actor,role,query(req)));view(req,res,"list");return;}
            if(path.endsWith("/new")){UserManagementService.requireAdmin(actor);view(req,res,"form");return;}
            if(!path.endsWith("/detail") && !path.endsWith("/edit")){res.setHeader("Allow","POST");res.sendError(405);return;}
            long id=Long.parseLong(req.getParameter("id"));
            var schoolClass=service.detail(actor,role,id);req.setAttribute("schoolClass",schoolClass);
            if(path.endsWith("/edit")){view(req,res,"form");return;}
            if(role==Scope.ADMIN && "ACTIVE".equals(schoolClass.getStatus()))req.setAttribute("candidates",service.candidates(actor,id));
            req.setAttribute("result",service.roster(actor,role,id,query(req)));
            var session=req.getSession(false);
            String errorKey="classJoinError:"+id;
            var joinError=(String[])session.getAttribute(errorKey);
            if(joinError!=null){
                req.setAttribute("joinError",joinError[0]);
                req.setAttribute("submittedCode",joinError[1]);
                session.removeAttribute(errorKey);
            }
            req.setAttribute("notice",session.getAttribute("classNotice"));session.removeAttribute("classNotice");
            view(req,res,"detail");
        }catch(SecurityException e){res.sendError(403);}
        catch(NoSuchElementException e){res.sendError(404);}
        catch(IllegalArgumentException e){res.sendError(400,"Tham số không hợp lệ.");}
        catch(SQLException|IllegalStateException e){res.sendError(503);}
    }
    @Override protected void doPost(HttpServletRequest req,HttpServletResponse res) throws IOException {
        res.setHeader("Cache-Control","no-store");
        String path=req.getServletPath();
        if(!Set.of("/admin/classes/new","/admin/classes/edit","/admin/classes/archive","/admin/classes/membership").contains(path)){
            res.setHeader("Allow","GET");res.sendError(405);return;
        }
        try{
            var actor=(AuthUser)req.getAttribute("authenticatedUser");
            UserManagementService.requireAdmin(actor);
            var session=req.getSession(false);String ref=(String)session.getAttribute("sessionRef");
            boolean create=path.endsWith("/new");
            Long id=create?null:Long.valueOf(req.getParameter("id"));
            LocalDateTime version=create?null:LocalDateTime.parse(Objects.requireNonNullElse(req.getParameter("version"),""));
            if(create || path.endsWith("/edit"))id=service.save(actor,ref,id,version,req.getParameter("code"),req.getParameter("name"),req.getParameter("year"));
            else if(path.endsWith("/archive"))service.archive(actor,ref,id,version);
            else if("join".equals(req.getParameter("action")) && req.getParameter("studentCode")!=null){
                String code=req.getParameter("studentCode");
                try{service.joinByCode(actor,ref,id,version,code);}
                catch(IllegalArgumentException | ClassManagementService.Conflict e){
                    if(partial(req)){
                        plainError(res,e instanceof ClassManagementService.Conflict?409:400,e.getMessage());
                        return;
                    }
                    session.setAttribute("classJoinError:"+id,new String[]{e.getMessage(),code.length()<=30?code:""});
                    session.removeAttribute("classNotice");
                    res.setStatus(303);
                    res.setHeader("Location",req.getContextPath()+"/admin/classes/detail?id="+id+"#student-code");
                    return;
                }
            }
            else service.membership(actor,ref,id,version,Long.parseLong(req.getParameter("student")),Objects.requireNonNullElse(req.getParameter("action"),""));
            if(partial(req)){
                if(create) res.setHeader("X-CRUD-Location",req.getContextPath()+"/admin/classes/detail?id="+id);
                res.setStatus(204); return;
            }
            session.setAttribute("classNotice","Đã lưu thay đổi.");
            res.setStatus(303);res.setHeader("Location",req.getContextPath()+"/admin/classes/detail?id="+id);
        }catch(SecurityException e){res.sendError(403);}
        catch(NoSuchElementException e){res.sendError(404);}
        catch(NumberFormatException|java.time.format.DateTimeParseException e){
            if(partial(req)){plainError(res,400,"ID hoặc phiên bản không hợp lệ.");return;}
            res.sendError(400,"ID hoặc phiên bản không hợp lệ.");
        }
        catch(IllegalArgumentException e){
            if(partial(req)){plainError(res,400,e.getMessage());return;}
            res.sendError(400,e.getMessage());
        }
        catch(ClassManagementService.Conflict e){
            if(partial(req)){plainError(res,409,e.getMessage());return;}
            res.sendError(409,e.getMessage());
        }
        catch(SQLException|IllegalStateException e){res.sendError(503);}
    }
}
