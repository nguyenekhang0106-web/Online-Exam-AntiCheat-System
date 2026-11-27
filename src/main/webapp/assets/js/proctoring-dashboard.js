(() => {
  "use strict";
  const byId = id => document.getElementById(id);
  const base = byId("monitor").dataset.base;
  const exam = byId("exam-choice"), filters = byId("filters");
  const panels = ["summary", "participants", "events"];
  const pages = {participants: 1, events: 1}, pending = new Map();
  const states = {NOT_STARTED:"Chưa bắt đầu", IN_PROGRESS:"Đang làm bài", SUBMITTED:"Đã nộp", AUTO_SUBMITTED:"Nộp khi hết giờ", FORCED_SUBMITTED:"Buộc kết thúc", CANCELLED:"Đã hủy", INVALIDATED:"Vô hiệu"};
  const connections = {CONNECTED:"Đang kết nối", DISCONNECTED:"Heartbeat quá hạn / mất kết nối", UNKNOWN:"Chưa xác định", NOT_APPLICABLE:"Không áp dụng"};
  const metrics = {assignedStudentCount:"Sinh viên được phân công", notStartedStudentCount:"Chưa bắt đầu", inProgressStudentCount:"Đang làm bài", submittedStudentCount:"Đã nộp bài", forcedSubmittedStudentCount:"Buộc kết thúc", warnedStudentCount:"Đang có cảnh báo", disconnectedStudentCount:"Mất kết nối", concurrentSessionStudentCount:"Nhiều phiên", totalAttemptCount:"Tổng lượt thi", totalWarningCount:"Tổng cảnh báo"};
  const fillSelect = (name, labels) => {
    const select = filters.elements[name];
    select.add(new Option("Tất cả",""));
    Object.entries(labels).forEach(([value,label]) => select.add(new Option(label,value)));
  };
  fillSelect("status",states); fillSelect("connection",connections);
  function node(tag,text,cls) {
    const el=document.createElement(tag);
    if(text!=null) el.textContent=text;
    if(cls) el.className=cls;
    return el;
  }
  function button(title,action,disabled=false) {
    const el=node("button",title,"btn"); el.type="button"; el.disabled=disabled;
    el.addEventListener("click",action); return el;
  }
  function review(id,event) {
    const el=node("a",event ? "Xem sự kiện" : "Xem lượt thi");
    const url=new URL(base+"reviews/detail",location.origin);
    url.searchParams.set("attempt",id);
    if(event){url.searchParams.set("event",event);url.hash="event-"+event;}
    el.href=url.href; return el;
  }
  function badge(value,labels) {
    const colors={IN_PROGRESS:"blue",CONNECTED:"green",SUBMITTED:"green",AUTO_SUBMITTED:"green",FORCED_SUBMITTED:"red",DISCONNECTED:"red",INVALIDATED:"purple"};
    return node("span",labels[value] ?? value,"badge badge-"+(colors[value] ?? "neutral"));
  }
  const utc=v=>v ? String(v).replace("T"," ").replace(/Z$/,"")+" UTC" : "—";
  function summary(data,root) {
    if(String(data.examId)!==exam.value || !data.generatedAtUtc) throw Error("Dữ liệu tổng quan không hợp lệ.");
    const grid=node("div",null,"metrics");
    for(const [key,label] of Object.entries(metrics)){
      if(!Number.isFinite(data[key])) throw Error("Thiếu chỉ số tổng quan.");
      const card=node("div",label,"metric");
      card.append(node("strong",data[key])); grid.append(card);
    }
    root.append(grid,node("p","Một sinh viên có thể đồng thời có cảnh báo, mất kết nối và có nhiều phiên."));
    if(exam.selectedOptions[0].dataset.public==="true") root.append(node("p","Đề công khai: số sinh viên đủ điều kiện được xác định tại thời điểm truy vấn."));
    byId("updated").textContent="Tổng quan cập nhật lúc "+utc(data.generatedAtUtc);
  }
  function studentRow(p) {
    const student=node("div",p.fullName);student.append(node("small",p.studentCode ?? "—"));
    if(!p.attemptId) return [student,"—",badge(p.attemptStatus,states),"—","—","—","—","—","—"];
    const progress=node("div"),bar=node("progress");
    bar.max=100;bar.value=p.progressPercent;bar.setAttribute("aria-label","Tiến độ trả lời");
    progress.append(bar,node("small",p.answeredQuestionCount+"/"+p.totalQuestionCount+" câu · "+Number(p.progressPercent).toLocaleString("vi-VN")+"%"));
    const warning=node("div",p.autoEnforcementEnabled ? p.warningCount+"/"+p.warningThreshold+" cảnh báo" : p.warningCount+" cảnh báo");
    if(!p.autoEnforcementEnabled) warning.append(node("small",p.warningThreshold==null?"Không có ngưỡng tổng · chế độ cũ hoặc chưa cấu hình":"Tự động kết thúc đang tắt"));
    const actions=node("div"); actions.append(review(p.attemptId));
    if(p.attemptStatus==="FORCED_SUBMITTED"){
      const more=node("details"); more.append(node("summary","Chi tiết điểm"),
        node("p","Điểm gốc: "+(p.rawScore??"—")+" · Điểm trừ: "+(p.penaltyScore??"—")+" · Điểm cuối: "+(p.finalScore??"—")),
        node("p",(p.forcedSubmissionReason??"—")+" · "+utc(p.forcedSubmittedAt)));
      actions.append(more);
    }
    return [student,"Lượt "+p.attemptNumber,badge(p.attemptStatus,states),utc(p.startedAt),progress,warning,badge(p.connectionStatus,connections),p.concurrentSessionDetected?p.activeSessionCount+" · Nhiều phiên":p.activeSessionCount,actions];
  }
  function eventRow(e) {
    const warning=e.warningId ? "#"+e.warningId+(e.triggeredForcedSubmission?" · Kích hoạt buộc nộp":"") : "—";
    return [utc(e.serverAcceptedAt),e.studentName,"#"+e.attemptId,e.eventType,e.source??"—",e.severity,warning,e.reviewStatus??"Chưa xem xét",review(e.attemptId,e.eventId)];
  }
  function list(key,data,root){
    if(!Array.isArray(data.items)||data.page!==pages[key]||typeof data.hasMore!=="boolean") throw Error("Dữ liệu danh sách không hợp lệ.");
    const students=key==="participants";
    if(data.items.length){
      const wrap=node("div",null,"scroll"),table=node("table"),head=table.createTHead().insertRow();
      const cols=students?["Sinh viên","Lượt","Trạng thái","Bắt đầu","Tiến độ","Cảnh báo","Kết nối","Phiên","Chi tiết"]:["Thời gian nhận","Sinh viên","ID lượt","Sự kiện","Nguồn","Mức độ","Cảnh báo","Xem xét","Chi tiết"];
      cols.forEach(label=>head.append(node("th",label)));
      const body=table.createTBody();
      for(const item of data.items){
        const row=body.insertRow();
        for(const field of (students?studentRow(item):eventRow(item))) row.insertCell().append(field??"—");
      }
      wrap.tabIndex=0;wrap.append(table);root.append(wrap);
    }else root.append(node("p",students?"Chưa có sinh viên phù hợp.":"Chưa có sự kiện phù hợp.","notice"));
    const pager=node("nav",null,"pager");
    const turn=delta=>{pages[key]+=delta;load(key);};
    pager.append(button("Trang trước",()=>turn(-1),data.page<=1),node("span","Trang "+data.page+" · "+data.items.length+" bản ghi"),button("Trang sau",()=>turn(1),!data.hasMore));
    root.append(pager);
  }
  async function load(key){
    pending.get(key)?.abort();
    const controller=new AbortController();pending.set(key,controller);
    const root=byId(key);
    if(key==="summary") byId("updated").textContent="";
    root.replaceChildren(node("p","Đang tải…"));root.setAttribute("aria-busy","true");
    const params=new URLSearchParams({examId:exam.value});
    if(key!=="summary"){
      for(const [k,v] of new FormData(filters)) if(v) params.set(k,v);
      params.set("page",pages[key]);
    }
    try {
      const response=await fetch(base+"dashboard/"+key+"?"+params,{signal:controller.signal,cache:"no-store"});
      if(controller.signal.aborted) return;
      if(response.redirected && new URL(response.url).pathname.endsWith("/login")){location.assign(response.url);return;}
      if(!response.ok) throw Error(({400:"Bộ lọc không hợp lệ.",403:"Bạn không có quyền xem.",404:"Không tìm thấy đề trong phạm vi giảng dạy.",500:"Máy chủ gặp lỗi.",503:"Dịch vụ tạm thời chưa sẵn sàng."})[response.status]??"Yêu cầu thất bại.");
      if(!response.headers.get("Content-Type")?.includes("application/json")) throw Error("Máy chủ trả về dữ liệu không hợp lệ.");
      const data=await response.json();
      if(controller.signal.aborted) return;
      const fragment=document.createDocumentFragment();
      if(key==="summary") summary(data,fragment);else list(key,data,fragment);
      root.replaceChildren(fragment);
    } catch(err){
      if(controller.signal.aborted) return;
      const message=err instanceof TypeError?"Không thể kết nối tới máy chủ.":err instanceof SyntaxError?"Phản hồi JSON không hợp lệ.":err.message;
      root.replaceChildren(node("p",message,"notice"),button("Thử lại",()=>load(key)));
    } finally {if(!controller.signal.aborted) root.setAttribute("aria-busy","false");}
  }
  function selectExam(){
    pending.forEach(c=>c.abort());
    pages.events=pages.participants=1;
    const active=Boolean(exam.value);
    byId("choose-help").hidden=active;byId("reports").hidden=!active;byId("refresh").disabled=!active;
    byId("updated").textContent="";
    const url=new URL(location.href);
    if(active) url.searchParams.set("examId",exam.value);else url.searchParams.delete("examId");
    history.replaceState(null,"",url);
    if(active) panels.forEach(load);
  }
  function filterLists(){pages.events=pages.participants=1;load("participants");load("events");}
  let typing;
  filters.addEventListener("submit",e=>{e.preventDefault();clearTimeout(typing);filterLists();});
  filters.addEventListener("change",()=>{clearTimeout(typing);filterLists();});
  filters.elements.q.addEventListener("input",()=>{clearTimeout(typing);typing=setTimeout(filterLists,300);});
  exam.addEventListener("change",()=>{clearTimeout(typing);selectExam();});
  byId("refresh").addEventListener("click",()=>panels.forEach(load));
  selectExam();
})();
