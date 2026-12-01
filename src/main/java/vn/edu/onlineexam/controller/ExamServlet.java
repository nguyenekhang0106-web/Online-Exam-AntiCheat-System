package vn.edu.onlineexam.controller;

import jakarta.servlet.*;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.*;
import vn.edu.onlineexam.dao.ExamAssignmentDao.Scope;
import vn.edu.onlineexam.model.AuthUser;
import vn.edu.onlineexam.model.StudentExamList;
import vn.edu.onlineexam.model.WarningRule;
import vn.edu.onlineexam.service.*;
import vn.edu.onlineexam.service.QuestionBankService.Access;
import vn.edu.onlineexam.util.ConnectionFactory;
import vn.edu.onlineexam.util.VietnamTime;

@WebServlet({"/admin/exams","/teacher/exams","/student/schedule"})
public final class ExamServlet extends HttpServlet {
    private final ExamService service=new ExamService(new JdbcUnitOfWork(()->ConnectionFactory.fromEnvironment().open()));
    private static String p(HttpServletRequest r,String key){return Objects.requireNonNullElse(r.getParameter(key),"");}
    private static LocalDateTime assignmentTime(HttpServletRequest r,String key){
        return "VN".equals(r.getParameter("timeZone"))?VietnamTime.utc(p(r,key)):LocalDateTime.parse(p(r,key));
    }
    private static long number(HttpServletRequest r,String key){return Long.parseLong(p(r,key));}
    private static ExamService.Config config(HttpServletRequest r){
        return new ExamService.Config(p(r,"title"),Integer.parseInt(p(r,"duration")),Integer.parseInt(p(r,"attempts")),new BigDecimal(p(r,"pass")),
            p(r,"instructions"),"on".equals(p(r,"shuffleQuestions")),"on".equals(p(r,"shuffleOptions")),
            Objects.requireNonNullElse(r.getParameter("scorePolicy"),"HIGHEST"),Objects.requireNonNullElse(r.getParameter("resultRelease"),"MANUAL"),
            Objects.requireNonNullElse(r.getParameter("answerRelease"),"NEVER"),p(r,"policy").isEmpty()?null:number(r,"policy"),
            Objects.requireNonNullElse(r.getParameter("mode"),"FIXED"),p(r,"count").isBlank()?null:Integer.valueOf(p(r,"count")));
    }
    @Override protected void doGet(HttpServletRequest r,HttpServletResponse s)throws ServletException,IOException{handle(r,s,false);}
    @Override protected void doPost(HttpServletRequest r,HttpServletResponse s)throws ServletException,IOException{handle(r,s,true);}
    private void handle(HttpServletRequest r,HttpServletResponse s,boolean post)throws ServletException,IOException{
        r.setCharacterEncoding("UTF-8");s.setHeader("Cache-Control","no-store");
        var access=new Access((AuthUser)r.getAttribute("authenticatedUser"),(String)r.getAttribute("roleLabel"),(String)r.getSession(false).getAttribute("sessionRef"));
        String view="list",action=p(r,"action");
        boolean async="exam-form".equals(r.getHeader("X-Partial-Update"));
        try{
            if(post){
                if(!"TEACHER".equals(access.role()))throw new SecurityException();
                long id, nextStamp=0;
                if(action.equals("create"))id=service.create(access,number(r,"subject"),config(r));
                else {
                    id=number(r,"id");long stamp=number(r,"stamp");
                    switch(action){
                        case "webcam" -> nextStamp=service.webcam(access,id,stamp,p(r,"cameraMode"), "on".equals(p(r,"noFace")), Integer.parseInt(Objects.requireNonNullElse(r.getParameter("noFaceSeconds"),"5")), "on".equals(p(r,"manyFaces")), Integer.parseInt(Objects.requireNonNullElse(r.getParameter("manyFaceSeconds"),"3")), "on".equals(p(r,"photo")), "on".equals(p(r,"live")));
                        case "enforcement" -> {
                            boolean enabled="on".equals(p(r,"enforced"));
                            try{
                                var modes=new EnumMap<WarningRule,WarningRule.Mode>(WarningRule.class);
                                for(var rule:WarningRule.values()){
                                    String mode=r.getParameter("mode_"+rule.name());
                                    if(mode!=null)modes.put(rule,WarningRule.Mode.valueOf(mode));
                                }
                                if(!modes.isEmpty() && modes.size()!=WarningRule.values().length)throw new IllegalArgumentException();
                                nextStamp=service.enforcement(access,id,stamp,enabled,enabled?Integer.valueOf(p(r,"limit")):null,
                                        enabled?new BigDecimal(p(r,"penalty")):null,modes);
                            }catch(IllegalStateException conflict){
                                s.setStatus(409);
                                r.setAttribute("policyError","Quy định chưa được lưu. Hãy kiểm tra trạng thái và cấu hình mới nhất của đề bên dưới.");
                            }catch(IllegalArgumentException invalid){
                                s.setStatus(400);
                                r.setAttribute("policyError",invalid instanceof ExamService.SelectionError ? invalid.getMessage() :
                                        "Kiểm tra lại tổng số cảnh báo và điểm trừ.");
                            }
                        }
                        case "customizePolicy" -> nextStamp=service.customizePolicy(access,id,stamp,p(r,"policyName"),"on".equals(p(r,"focus")),
                            Integer.parseInt(p(r,"tabs")),"on".equals(p(r,"fullscreen")),Integer.parseInt(p(r,"exits")),"on".equals(p(r,"paste")));
                        case "edit" -> nextStamp=service.edit(access,id,stamp,config(r));
                        case "PUBLISHED" -> nextStamp=service.transition(access,id,stamp,action);
                        case "CLOSED","ARCHIVED" -> {
                            try{nextStamp=service.transition(access,id,stamp,action);}
                            catch(IllegalStateException conflict){
                                r.setAttribute("transitionConflict",true);
                                s.setStatus(HttpServletResponse.SC_CONFLICT);
                            }
                        }
                        case "add","revise","remove" -> nextStamp=service.item(access,id,stamp,action,number(r,"version"),
                            action.equals("remove") || p(r,"position").isBlank()?null:Integer.valueOf(p(r,"position")),
                            action.equals("remove") || p(r,"points").isBlank()?null:new BigDecimal(p(r,"points")));
                        case "assign","reschedule","cancel" -> nextStamp=service.assign(access,id,stamp,action,Scope.valueOf(p(r,"scope")),number(r,"target"),
                            action.equals("cancel")?null:assignmentTime(r,"opens"),action.equals("cancel")?null:assignmentTime(r,"closes"),
                            p(r,"limit").isBlank()?null:Integer.valueOf(p(r,"limit")),"yes".equals(p(r,"confirmOverlap")));
                        default -> {s.sendError(404);return;}
                    }
                }
                if(r.getAttribute("transitionConflict")==null && r.getAttribute("policyError")==null){
                    if(async){
                        s.setContentType("application/json");
                        s.getWriter().printf("{\"examId\":\"%d\",\"stamp\":\"%d\"}",id,nextStamp);
                        return;
                    }
                    s.setStatus(303);s.setHeader("Location",r.getContextPath()+"/teacher/exams?id="+id);return;
                }
            }
            if(async && post){
                s.setContentType("text/plain;charset=UTF-8");
                s.getWriter().print(Objects.toString(r.getAttribute("policyError"),"Trạng thái đề đã thay đổi."));
                return;
            }
            if("STUDENT".equals(access.role())){
                var query=StudentExamList.Query.schedule(r.getParameter("q"),r.getParameter("status"),r.getParameter("page"));
                var calendar=service.calendar(access,query);
                r.setAttribute("studentExamList",calendar);
                r.setAttribute("schedule",calendar.rows());view="schedule";
            }else if(!p(r,"id").isEmpty()){
                var detail=service.detail(access,number(r,"id"),p(r,"difficulty"),p(r,"bank"),p(r,"topic"));
                if(async){
                    if(!"TEACHER".equals(access.role()))throw new SecurityException();
                    String part=p(r,"part");
                    if(!Set.of("edit","webcam","enforcement","customizePolicy","add","remove","revise","assign","reschedule","cancel","filterQuestions").contains(part))throw new IllegalArgumentException();
                    if(!part.equals("filterQuestions") && number(r,"expected")!=((Number)detail.exam().get("stamp")).longValue())throw new IllegalStateException();
                    r.setAttribute("part",part);
                    s.setHeader("X-Exam-Fragment",part);
                }
                r.setAttribute("detail",detail);r.setAttribute("schedule",detail.schedule());view="detail";
            }else{
                int page=p(r,"page").isBlank()?1:Integer.parseInt(p(r,"page"));
                r.setAttribute("pageNumber",page);
                r.setAttribute("rows",service.list(access,p(r,"q"),p(r,"status"),p(r,"sort").isEmpty()?"latest":p(r,"sort"),page));
                r.setAttribute("titleSuggestions",service.titles(access,p(r,"status")));
                if("TEACHER".equals(access.role()))r.setAttribute("subjects",service.subjects(access));
            }
            if("TEACHER".equals(access.role()))r.setAttribute("policies",service.policies(access));
            r.getRequestDispatcher("/WEB-INF/views/exam/"+view+".jsp").forward(r,s);
        }catch(ExamService.ScheduleWarning warning){
            if(async){r.setAttribute("fragmentWarning",true);s.setHeader("X-Exam-Warning","overlap");}
            r.setAttribute("conflicts",warning.conflicts);
            r.setAttribute("conflictOpens",assignmentTime(r,"opens"));
            r.setAttribute("conflictCloses",assignmentTime(r,"closes"));
            r.getRequestDispatcher("/WEB-INF/views/exam/schedule-warning.jsp").forward(r,s);
        }catch(SecurityException e){s.sendError(403);}catch(NoSuchElementException e){s.sendError(404);}
        catch(ExamService.SelectionError e){
            if(async){
                s.setStatus(400);
                s.setContentType("text/plain;charset=UTF-8");
                s.getWriter().print(e.getMessage());
            }else s.sendError(400,e.getMessage());
        }
        catch(IllegalArgumentException|DateTimeParseException e){s.sendError(400,"Dữ liệu không hợp lệ.");}
        catch(IllegalStateException e){s.sendError(409,"Thao tác xung đột với trạng thái hiện tại. Hãy tải lại trang.");}
        catch(SQLException e){s.sendError(503);}
    }
}
