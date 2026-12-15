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
            Objects.requireNonNullElse(r.getParameter("mode"),"FIXED"),p(r,"count").isBlank()?null:Integer.valueOf(p(r,"count")),
            experience(r));
    }
    private static vn.edu.onlineexam.model.ExamExperience experience(HttpServletRequest r){
        if(r.getParameter("pageSize")==null && r.getParameter("listenLimit")==null)return null;
        return new vn.edu.onlineexam.model.ExamExperience(
            experienceCount(r,"pageSize",Set.of("0","1","5","10","20")),
            choiceValue(r,"audioPaging","GROUP","FIXED"),
            experienceCount(r,"listenLimit",Set.of("0","1","2","3")),
            choiceValue(r,"audioPause","ALLOW","DENY"),choiceValue(r,"audioSeek","ALLOW","DENY"),
            choiceValue(r,"audioSpeed","ALLOW","DENY"),
            "SEQUENTIAL".equals(p(r,"navigation")),"on".equals(p(r,"review")),"on".equals(p(r,"explanations")));
    }
    private static boolean choiceValue(HttpServletRequest r,String name,String yes,String no){
        String value=p(r,name);
        if(!Set.of(yes,no).contains(value))throw new IllegalArgumentException();
        return yes.equals(value);
    }
    private static int experienceCount(HttpServletRequest r,String name,Set<String> presets){
        String value=p(r,name);
        if(presets.contains(value))return Integer.parseInt(value);
        if(!"CUSTOM".equals(value))throw new IllegalArgumentException();
        int count=Integer.parseInt(p(r,name+"Custom"));
        if(count<1 || count>100)throw new IllegalArgumentException();
        return count;
    }
    private static void integerField(HttpServletRequest r,Map<String,String> errors,String field,int max,String message){
        try{int value=Integer.parseInt(p(r,field));if(value<1 || value>max)errors.put(field,message);}
        catch(NumberFormatException invalid){errors.put(field,message);}
    }
    private static Map<String,String> createErrors(HttpServletRequest r){
        var errors=new LinkedHashMap<String,String>();
        try{if(number(r,"subject")<1)throw new NumberFormatException();}
        catch(NumberFormatException invalid){errors.put("subject","Hãy chọn môn học.");}
        String title=p(r,"title").strip();
        if(title.isEmpty())errors.put("title","Hãy nhập tên đề.");
        else if(title.codePointCount(0,title.length())>200)errors.put("title","Tên đề tối đa 200 ký tự.");
        if(!p(r,"policy").isEmpty()){
            try{if(number(r,"policy")<1)throw new NumberFormatException();}
            catch(NumberFormatException invalid){errors.put("policy","Hãy chọn một mẫu quy định hợp lệ.");}
        }
        String mode=Objects.requireNonNullElse(r.getParameter("mode"),"FIXED");
        if("RANDOM_PER_ATTEMPT".equals(mode))
            integerField(r,errors,"count",Integer.MAX_VALUE,"Hãy nhập số câu cần rút là số nguyên dương.");
        else if(!"FIXED".equals(mode))errors.put("mode","Hãy chọn cách chọn câu hỏi hợp lệ.");
        else if(!p(r,"count").isBlank())errors.put("count","Để trống số câu cần rút khi chọn Cố định.");
        integerField(r,errors,"duration",Short.MAX_VALUE,"Thời lượng phải là số nguyên từ 1 đến 32767 phút.");
        integerField(r,errors,"attempts",Short.MAX_VALUE,"Số lượt tối đa phải là số nguyên từ 1 đến 32767.");
        String passMessage="Điểm đạt phải từ 0 đến 100 và có tối đa 2 chữ số thập phân.";
        try{
            var pass=new BigDecimal(p(r,"pass"));
            if(pass.signum()<0 || pass.compareTo(BigDecimal.valueOf(100))>0 || pass.scale()>2)errors.put("pass",passMessage);
        }catch(NumberFormatException invalid){errors.put("pass",passMessage);}
        if(p(r,"instructions").getBytes(java.nio.charset.StandardCharsets.UTF_8).length>65535)
            errors.put("instructions","Hướng dẫn vượt giới hạn 65.535 byte. Hãy rút ngắn nội dung.");
        choice(r,errors,"scorePolicy","Hãy chọn cách tính điểm hợp lệ.","HIGHEST","LATEST","FIRST");
        choice(r,errors,"resultRelease","Hãy chọn cách công bố kết quả hợp lệ.","MANUAL","IMMEDIATE","AFTER_CLOSE");
        choice(r,errors,"answerRelease","Hãy chọn cách công bố đáp án hợp lệ.","NEVER","AFTER_CLOSE","MANUAL","AFTER_SUBMIT","AFTER_ATTEMPTS_EXHAUSTED","AFTER_ATTEMPTS_EXHAUSTED_OR_CLOSE");
        for(String field:List.of("pageSize","listenLimit")){
            String value=r.getParameter(field);
            if("CUSTOM".equals(value))integerField(r,errors,field+"Custom",100,"Hãy nhập số nguyên từ 1 đến 100.");
            else if("pageSize".equals(field))choice(r,errors,field,"Hãy chọn bố cục hợp lệ.","0","1","5","10","20","CUSTOM");
            else choice(r,errors,field,"Hãy chọn giới hạn hợp lệ.","0","1","2","3","CUSTOM");
        }
        return errors;
    }
    private static void choice(HttpServletRequest r,Map<String,String> errors,String field,String message,String... options){
        String value=r.getParameter(field);
        if(value!=null && !Set.of(options).contains(value))errors.put(field,message);
    }
    private void examList(HttpServletRequest r,Access access,int page,String term,String status,String sort)throws SQLException{
        r.setAttribute("pageNumber",page);
        r.setAttribute("rows",service.list(access,term,status,sort,page));
        r.setAttribute("titleSuggestions",service.titles(access,status));
        if("TEACHER".equals(access.role()))r.setAttribute("subjects",service.subjects(access));
    }
    private void invalidCreate(HttpServletRequest r,HttpServletResponse s,Access access,boolean async,Map<String,String> errors)
        throws SQLException,ServletException,IOException{
        s.setStatus(400);
        r.setAttribute("createErrors",errors);
        if(async){
            s.setHeader("X-Exam-Validation","create");
            r.getRequestDispatcher("/WEB-INF/views/exam/create-errors.jsp").forward(r,s);
        }else{
            examList(r,access,1,"","","latest");
            r.setAttribute("policies",service.policies(access));
            r.getRequestDispatcher("/WEB-INF/views/exam/list.jsp").forward(r,s);
        }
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
                if(action.equals("create")){
                    var errors=createErrors(r);
                    if(!errors.isEmpty()){invalidCreate(r,s,access,async,errors);return;}
                    try{id=service.create(access,number(r,"subject"),config(r));}
                    catch(ExamService.CreateFieldError invalid){
                        invalidCreate(r,s,access,async,Map.of(invalid.field,invalid.getMessage()));return;
                    }
                }
                else {
                    id=number(r,"id");long stamp=number(r,"stamp");
                    switch(action){
                        case "publishAnswers" -> nextStamp=service.publishAnswers(access,id,stamp,"yes".equals(p(r,"confirmRelease")));
                        case "explain" -> nextStamp=service.explain(access,id,stamp,number(r,"version"),p(r,"explanation"));
                        case "webcam" -> nextStamp=service.webcam(access,id,stamp,p(r,"cameraMode"), "on".equals(p(r,"noFace")), Integer.parseInt(Objects.requireNonNullElse(r.getParameter("noFaceSeconds"),"5")), "on".equals(p(r,"manyFaces")), Integer.parseInt(Objects.requireNonNullElse(r.getParameter("manyFaceSeconds"),"3")), "on".equals(p(r,"photo")), "on".equals(p(r,"live")));
                        case "enforcement" -> {
                            boolean enabled="on".equals(p(r,"enforced"));
                            try{
                                var modes=new EnumMap<WarningRule,WarningRule.Mode>(WarningRule.class);
                                for(var rule:WarningRule.values()){
                                    String mode=r.getParameter("mode_"+rule.name());
                                    if(mode!=null)modes.put(rule,WarningRule.Mode.valueOf(mode));
                                }
                                if(!modes.isEmpty() && Arrays.stream(WarningRule.values()).filter(rule->!rule.extended()).anyMatch(rule->!modes.containsKey(rule)))throw new IllegalArgumentException();
                                nextStamp=service.enforcement(access,id,stamp,enabled,enabled?Integer.valueOf(p(r,"limit")):null,
                                        enabled?new BigDecimal(p(r,"penalty")):null,modes,p(r,"reloadWarningAt").isBlank()?null:Integer.valueOf(p(r,"reloadWarningAt")));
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
                examList(r,access,page,p(r,"q"),p(r,"status"),p(r,"sort").isEmpty()?"latest":p(r,"sort"));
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
