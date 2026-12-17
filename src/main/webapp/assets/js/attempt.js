"use strict";
const forms = Array.from(document.querySelectorAll("form.answer"));
const pending = new Map();
const dirty = new Set();
const serverAnswers = new Map(forms.map(form => [form, JSON.stringify(selectedOptions(form))]));
const links = new Map([...document.querySelectorAll(".q-nav .q-pill")].map(link => [link.hash.slice(1),link]));
const progress = document.querySelector(".exam-progress");
const navPercent = document.querySelector("[data-nav-percent]");
const navPctText = document.querySelector("[data-nav-pct-text]");
const navFill = document.querySelector("[data-nav-fill]");
const navSavedSummary = document.querySelector("[data-nav-saved-summary]");
const timer = document.querySelector("#remaining");
const end = performance.now() + Number(timer.dataset.seconds) * 1000;
const draftExpiry = Date.now() + Number(timer.dataset.seconds) * 1000;
function draftKey(form) {
    return "exam-draft:" + location.pathname + ":" + form.elements.id.value + ":" + form.elements.question.value;
}
function selectedOptions(form) {
    return Array.from(form.querySelectorAll("input[name=option]:checked"), input => input.value);
}
function remember(form) {
    if (!form.elements.focus) return null;
    const draft = JSON.stringify({revision:form.elements.revision.value, options:selectedOptions(form), expires:draftExpiry});
    try { localStorage.setItem(draftKey(form),draft); return draft; }
    catch { return null; }
}
function clearDraft(form, expected) {
    try {
        const key = draftKey(form);
        if (expected === undefined || localStorage.getItem(key) === expected) localStorage.removeItem(key);
    } catch { /* Storage may be unavailable in some browser modes. */ }
}
function clearAttemptDrafts() {
    for (const form of forms) if (form.elements.focus) clearDraft(form);
}
function restoreDraft(form) {
    if (!form.elements.focus) return;
    try {
        const raw = localStorage.getItem(draftKey(form));
        if (!raw) return;
        const draft = JSON.parse(raw);
        if (draft.expires <= Date.now() || JSON.stringify(draft.options) === JSON.stringify(selectedOptions(form))) {
            clearDraft(form,raw);
            return;
        }
        const options = [...form.querySelectorAll("input[name=option]")];
        if (!Array.isArray(draft.options) || !draft.options.every(value => options.some(input => input.value === value))) return;
        for (const input of options) input.checked = draft.options.includes(input.value);
        dirty.add(form);
        form.querySelector("output").textContent = draft.revision === form.elements.revision.value
            ? "Đã khôi phục lựa chọn chưa gửi. Bấm Lưu để xác nhận với máy chủ."
            : "Máy chủ có phiên bản mới. Kiểm tra lựa chọn đã khôi phục rồi bấm Lưu nếu muốn dùng lựa chọn này.";
    } catch { /* Restore remains optional when storage is blocked. */ }
}
function syncNav(form, state) {
    const pill = links.get(form.getAttribute("id"));
    if (!pill) {
        if(form.querySelector("[data-advance]")){
            progress.textContent = "Câu " + form.dataset.questionOrder + "/" + form.dataset.total + " · Tuần tự";
            form.querySelector(".answer-foot").dataset.footState=state || "empty";
        }
        return;
    }
    const answered = selectedOptions(form).length > 0;
    state ??= JSON.stringify(selectedOptions(form)) === serverAnswers.get(form) ? (answered ? "saved" : "empty") : "pending";
    pill.dataset.saveState = state;
    pill.dataset.answered = String(answered);
    const labels = {empty:"Chưa trả lời", saved:"Đã lưu", pending:"Chưa đồng bộ", failed:"Lưu lỗi"};
    pill.title = labels[state];
    pill.setAttribute("aria-label", "Câu " + pill.textContent + " · " + labels[state]);
    form.querySelector(".answer-foot")?.setAttribute("data-foot-state", state);
    const all = [...links.values()];
    const chosen = all.filter(link => link.dataset.answered === "true").length;
    const saved = all.filter(link => link.dataset.saveState === "saved").length;
    const pct = forms.length ? Math.round((saved / forms.length) * 100) : 0;
    if (progress) progress.textContent = "Đã trả lời " + chosen + "/" + forms.length + " · " + saved + " đã lưu";
    if (navPercent) navPercent.textContent = pct + "%";
    if (navPctText) navPctText.textContent = pct + "%";
    if (navFill) {
        navFill.style.width = pct + "%";
        navFill.parentElement?.setAttribute("aria-valuenow", String(pct));
    }
    if (navSavedSummary) navSavedSummary.textContent = saved + "/" + forms.length + " câu đã lưu";
}
async function save(form) {
    if (pending.has(form)) return pending.get(form);
    const output = form.querySelector("output");
    const work = (async () => {
        do {
            dirty.delete(form);
            output.textContent = "Đang lưu…";
            const draft = remember(form);
            const sent = selectedOptions(form);
            syncNav(form,"pending");
            try {
                const response = await fetch("attempts", {
                    method: "POST", headers: {Accept: "application/json"},
                    body: new URLSearchParams(new FormData(form))
                });
                if (response.headers.get("X-Attempt-State") === "FORCED_SUBMITTED") {
                    window.dispatchEvent(new Event("attempt:terminal"));
                    location.replace("attempts?action=take&id=" + encodeURIComponent(form.elements.id.value) +
                        (form.elements.focus ? "&focus=1" : ""));
                    return;
                }
                if (response.headers.get("X-Exam-Client-State") === "LOST") {
                    window.dispatchEvent(new Event("attempt:contact-ended"));
                    return;
                }
                if (!response.ok || !response.headers.get("Content-Type")?.includes("application/json")) {
                    throw new Error(response.status === 409 ? "Dữ liệu đã thay đổi hoặc hết giờ. Hãy tải lại." : "Chưa lưu được. Kiểm tra kết nối và phiên đăng nhập.");
                }
                form.elements.revision.value = (await response.json()).revision;
                serverAnswers.set(form,JSON.stringify(sent));
                if (draft !== null) clearDraft(form,draft);
                const answered = sent.length>0;
                syncNav(form,dirty.has(form)?"pending":answered?"saved":"empty");
                output.textContent = answered ? "Đã lưu" : "Đã lưu · Chưa trả lời";
            } catch (error) {
                dirty.add(form);
                syncNav(form,"failed");
                output.textContent = error instanceof TypeError
                    ? (draft ? "Mất kết nối. Lựa chọn tạm giữ trên thiết bị. Bấm Lưu để thử lại." : "Mất kết nối. Hãy bấm Lưu để thử lại.")
                    : error.message;
                break;
            }
        } while (dirty.has(form));
    })();
    pending.set(form, work);
    try { await work; } finally { pending.delete(form); }
}
function initQuestion(form) {
    form.querySelector("[data-advance]")?.addEventListener("click",()=>advance(form));
    restoreDraft(form);
    syncNav(form);
}

function bindAnswer(form) {
    initQuestion(form);
    form.addEventListener("change", event => {
        if (!event.target.matches("input[name=option]")) return;
        syncNav(form,"pending");
        dirty.add(form);
        remember(form);
        save(form);
    });
    form.addEventListener("submit", event => { event.preventDefault(); save(form); });
}
forms.forEach(bindAnswer);

// Native players have no listening quota. Reflect playback without loading media on navigation.
const nativeStates = {playing:"Đang phát", waiting:"Đang tải…", pause:"Đã tạm dừng",
    ended:"Đã nghe hết", error:"Không tải được đoạn nghe. Kiểm tra kết nối và thử lại."};
for (const [event, text] of Object.entries(nativeStates)) {
    document.addEventListener(event, e => {
        if (!e.target.matches?.(".exam-audio audio[controls]")) return;
        const label = e.target.parentElement.querySelector("[data-native-state]");
        label.dataset.state = event;
        label.textContent = text;
    }, true);
}
let advancing=false;
async function advance(form){
    if(advancing)return;
    const skip=!selectedOptions(form).length;
    if(skip && !confirm("Bỏ qua câu chưa trả lời? Sau khi chuyển câu, bạn không thể quay lại."))return;
    advancing=true;
    const button=form.querySelector("[data-advance]");
    button.disabled=true;
    form.inert=true;
    const output=form.querySelector("output");
    try{
        await pending.get(form);
        if(form.dataset.questionOrder===form.dataset.total){
            if(dirty.has(form))await save(form);
            if(!dirty.has(form)){advancing=false;document.querySelector("#confirm").click();}
            return;
        }
        output.textContent="Đang đồng bộ…";
        const params=new URLSearchParams(new FormData(form));
        params.set("action","advance");
        if(skip)params.set("skip","yes");
        const headers={Accept:"application/json"};
        // On a lost acknowledgement, read the authoritative cursor before allowing another action.
        let accepted=false;
        try{
            const result=await fetch("attempts",{method:"POST",headers,body:params,signal:AbortSignal.timeout(15000)});
            accepted=result.ok && !result.redirected;
        }catch{}
        const client=window.examClient;
        const response=await fetch("attempts?action=take&id="+params.get("id")+(params.has("focus")?"&focus=1":""),{
            headers:client?{"X-Exam-Client":client.client}:{},cache:"no-store",signal:AbortSignal.timeout(15000)});
        if(!response.ok || response.redirected)throw Error();
        const doc=new DOMParser().parseFromString(await response.text(),"text/html");
        if(!form.isConnected)return;
        if(doc.querySelector("[data-exam-ended]")){
            window.dispatchEvent(new Event("attempt:terminal"));
            location.replace(response.url);
            return;
        }
        let next=doc.querySelector("form.answer");
        if(!next || +next.dataset.questionOrder<=+form.dataset.questionOrder){
            output.textContent=accepted?"Chưa chuyển câu. Hãy đồng bộ lại.":"Chưa lưu được. Kiểm tra kết nối hoặc tải lại để đồng bộ.";
            return;
        }
        if(client){
            next.append(form.querySelector("[name=client]").cloneNode());
            for(const el of doc.querySelectorAll("[data-question-media][data-src]")){
                const url=new URL(el.dataset.src,location.href);
                url.searchParams.set("view",client.view);
                el.src=url.href;
            }
        }
        dirty.delete(form);
        serverAnswers.delete(form);
        try{localStorage.removeItem(draftKey(form));}catch{}
        const clip = form.querySelector(".exam-audio");
        const incoming = next.querySelector(".exam-audio");
        if (clip && clip.dataset.audioFirst === incoming?.dataset.audioFirst) {
            // Even transiently detaching a playing <audio> can pause it on mobile.
            // Keep its ancestors connected and refresh only the question-specific nodes.
            for (const selector of ["legend", ".question-prompt", ".option-list", ".answer-foot"]) {
                form.querySelector(selector).replaceWith(next.querySelector(selector));
            }
            for (const input of form.querySelectorAll(":scope > input")) input.remove();
            form.prepend(...next.querySelectorAll(":scope > input"));
            form.setAttribute("id", next.getAttribute("id"));
            form.dataset.questionOrder = next.dataset.questionOrder;
            next = form;
        } else {
            clip?.querySelector("audio").pause();
            form.replaceWith(next);
            forms[0] = next;
            if (clip || incoming) window.dispatchEvent(new Event("attempt:audio-changed"));
        }
        serverAnswers.set(next,JSON.stringify(selectedOptions(next)));
        if (next === form) initQuestion(next);
        else bindAnswer(next);
        HTMLElement.prototype.focus.call(next,{preventScroll:true});
        document.querySelector(".exam-questions").scrollIntoView({block:"start"});
    }catch{
        output.textContent="Chưa xác nhận chuyển câu. Nhấn lại để đồng bộ với máy chủ.";
    }finally{
        form.inert=false;
        button.disabled=false;
        advancing=false;
    }
}
window.addEventListener("attempt:terminal", clearAttemptDrafts);
document.querySelector("#timeout").addEventListener("submit", clearAttemptDrafts);
document.querySelector("#confirm").addEventListener("click", async event => {
    event.preventDefault();
    if(advancing)return;
    const target = event.currentTarget.href;
    await Promise.all([...pending.values()]);
    if (dirty.size) {
        dirty.values().next().value.scrollIntoView({block:"start"});
        return;
    }
    const confirmation=document.querySelector("#exam-submit-confirm");
    if (confirmation) { confirmation.showModal(); return; }
    window.dispatchEvent(new Event("attempt:leaving"));
    location.assign(target);
});
const tick = setInterval(() => {
    const seconds = Math.max(0, Math.ceil((end - performance.now()) / 1000));
    timer.textContent = Math.floor(seconds / 60) + ":" + String(seconds % 60).padStart(2,"0");
    timer.closest(".timer-pill").dataset.urgency = seconds <= 60 ? "critical" : seconds <= 300 ? "soon" : "normal";
    if (!seconds) { clearInterval(tick); document.querySelector("#timeout").requestSubmit(); }
}, 250);
window.addEventListener("attempt:contact-ended", () => clearInterval(tick));
