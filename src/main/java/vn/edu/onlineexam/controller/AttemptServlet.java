package vn.edu.onlineexam.controller;

import jakarta.servlet.*;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.SQLException;
import java.util.*;
import vn.edu.onlineexam.model.AuthUser;
import vn.edu.onlineexam.model.StudentExamList;
import vn.edu.onlineexam.service.*;
import vn.edu.onlineexam.service.QuestionBankService.Access;
import vn.edu.onlineexam.util.ConnectionFactory;

@WebServlet({"/student/attempts","/teacher/attempts","/admin/attempts"})
public final class AttemptServlet extends HttpServlet {
    private final AttemptService service=new AttemptService(new JdbcUnitOfWork(()->ConnectionFactory.fromEnvironment().open()));
    private static final com.fasterxml.jackson.core.JsonFactory JSON=new com.fasterxml.jackson.core.JsonFactory();
    private static long number(HttpServletRequest r,String name){return Long.parseLong(r.getParameter(name));}
    private static String takeLocation(HttpServletRequest r,long id,boolean focused){
        return r.getContextPath()+r.getServletPath()+"?action=take&id="+id+(focused?"&focus=1":"");
    }
    private static void startResult(HttpServletResponse s,String location)throws IOException{
        s.setContentType("application/json");
        s.getWriter().printf("{\"location\":\"%s\"}",location);
    }
    @Override protected void doGet(HttpServletRequest r,HttpServletResponse s)throws ServletException,IOException{handle(r,s,false);}
    @Override protected void doPost(HttpServletRequest r,HttpServletResponse s)throws ServletException,IOException{handle(r,s,true);}
    private void handle(HttpServletRequest r,HttpServletResponse s,boolean post)throws ServletException,IOException{
        r.setCharacterEncoding("UTF-8");s.setHeader("Cache-Control","no-store");
        var a=new Access((AuthUser)r.getAttribute("authenticatedUser"),(String)r.getAttribute("roleLabel"),(String)r.getSession(false).getAttribute("sessionRef"));
        boolean focused="STUDENT".equals(a.role()) && "1".equals(r.getParameter("focus"));
        r.setAttribute("focusedExam",focused);
        if(focused)s.setHeader("Content-Security-Policy","frame-ancestors 'self'");
        String action=Objects.requireNonNullElse(r.getParameter("action"),"history");
        try{
            if(!post){
                switch(action){
                    case "media" -> {s.setHeader("Referrer-Policy","no-referrer");QuestionMediaResponse.send(r,s,service.questionMedia(a,number(r,"id"),number(r,"attachment"),r.getParameter("view"),r.getParameter("play")));return;}
                    case "review" -> {
                        s.setHeader("Cache-Control","private, no-store");
                        r.setAttribute("review",service.review(a,number(r,"id")));
                    }
                    case "review-media" -> {
                        s.setHeader("Cache-Control","private, no-store");
                        s.setHeader("Referrer-Policy","no-referrer");
                        QuestionMediaResponse.send(r,s,service.reviewMedia(a,number(r,"id"),number(r,"attachment")));return;
                    }
                    case "history" -> {
                        if("STUDENT".equals(a.role())){
                            var query=StudentExamList.Query.history(r.getParameter("q"),r.getParameter("status"),r.getParameter("page"));
                            var history=service.studentHistory(a,query);
                            r.setAttribute("studentExamList",history);
                            r.setAttribute("history",history.rows());
                        }else r.setAttribute("history",service.history(a));
                    }
                    case "start" -> {long exam=number(r,"exam");r.setAttribute("admission",service.preview(a,exam));r.setAttribute("exam",exam);}
                    case "start-status" -> {
                        var admission=service.preview(a,number(r,"exam"));
                        if(admission.open()==0 || !admission.message().isEmpty())s.setStatus(204);
                        else startResult(s,takeLocation(r,admission.open(),focused));
                        return;
                    }
                    case "workspace" -> {
                        long exam=number(r,"exam");
                        r.setAttribute("admission",service.preview(a,exam));
                        r.setAttribute("exam",exam);
                        s.setHeader("Content-Security-Policy","frame-ancestors 'none'");
                    }
                    case "take","confirm" -> {
                        String client=r.getHeader("X-Exam-Client");
                        r.setAttribute("paper",service.paper(a,number(r,"id"),client));
                        if(client!=null)r.setAttribute("leaseDocument",true);
                    }
                    default -> {s.sendError(404);return;}
                }
                r.getRequestDispatcher("/WEB-INF/views/attempt/"+action+".jsp").forward(r,s);return;
            }
            String location=r.getContextPath()+r.getServletPath();long id;
            switch(action){
                case "audio-play" -> {
                    var result=service.audioPlay(a,number(r,"id"),number(r,"attachment"),r.getParameter("client"),
                        Objects.requireNonNullElse(r.getParameter("operation"),""),r.getParameter("request"),
                        r.getParameter("token"),r.getParameter("reference"),
                        Integer.parseInt(Objects.requireNonNullElse(r.getParameter("progress"),"0")));
                    s.setContentType("application/json");
                    try(var out=JSON.createGenerator(s.getOutputStream())){
                        out.writeStartObject();
                        out.writeNumberField("used",result.used());
                        out.writeNumberField("limit",result.limit());
                        out.writeStringField("state",result.state());
                        out.writeStringField("token",result.token());
                        out.writeStringField("reference",result.reference());
                        out.writeNumberField("resumeMs",result.resumeMs());
                        out.writeEndObject();
                    }
                    return;
                }
                case "start" -> {
                    id=service.start(a,number(r,"exam"),number(r,"previous"),"ready".equals(r.getParameter("cameraReady")));
                    location=takeLocation(r,id,focused);
                    if("application/json".equals(r.getHeader("Accept"))){startResult(s,location);return;}
                }
                case "save","advance" -> {
                    id=number(r,"id");long question=number(r,"question");var selected=new HashSet<Long>();
                    for(String value:Objects.requireNonNullElse(r.getParameterValues("option"),new String[0]))if(!selected.add(Long.valueOf(value)))throw new IllegalArgumentException();
                    long version=service.save(a,id,question,number(r,"revision"),selected,r.getParameter("client"),action.equals("advance"),"yes".equals(r.getParameter("skip")));
                    if("application/json".equals(r.getHeader("Accept"))){
                        s.setContentType("application/json");s.getWriter().print("{\"revision\":\""+version+"\"}");return;
                    }
                    location+="?action=take&id="+id+(focused?"&focus=1":"")+"#q"+question;
                }
                case "timeout","submit" -> {
                    service.submit(a,number(r,"id"),action.equals("timeout"),r.getParameter("client"));
                    if(focused)location+="?focus=1";
                }
                default -> {s.sendError(405);return;}
            }
            s.setStatus(303);s.setHeader("Location",location);
        }catch(NoSuchElementException e){s.sendError(404);}catch(SecurityException e){s.sendError(403);}
        catch(IllegalArgumentException e){s.sendError(400,"Dữ liệu không hợp lệ.");}
        catch(AttemptService.ForcedSubmission closed){
            s.setStatus(409);
            s.setHeader("X-Attempt-State","FORCED_SUBMITTED");
            if("application/json".equals(r.getHeader("Accept"))){
                s.setContentType("application/json");s.getWriter().print("{\"state\":\"FORCED_SUBMITTED\"}");
            }else{
                r.setAttribute("paper",closed.paper);
                r.getRequestDispatcher("/WEB-INF/views/attempt/take.jsp").forward(r,s);
            }
        }
        catch(ExamClientLease.Denied denied){s.setHeader("X-Exam-Client-State","LOST");s.sendError(409,"Lượt thi đang hoạt động trên cửa sổ hoặc phiên khác.");}
        catch(IllegalStateException e){s.sendError(409,"Thao tác chưa thể thực hiện. Hãy kiểm tra lịch và tải lại lượt thi.");}
        catch(SQLException e){
            if(post && "start".equals(action) && e.getErrorCode()==30001 && "45000".equals(e.getSQLState())
                && "ONLINE_EXAM_ADMISSION_CLOSED".equals(e.getMessage())){
                s.setStatus(503);
                s.setContentType("text/plain;charset=UTF-8");
                s.getWriter().print("Hệ thống đang bảo trì. Vui lòng thử bắt đầu lượt thi sau.");
            }else s.sendError(503);
        }
    }
}
