(() => {
    "use strict";
    const monitor = document.querySelector("#monitor");
    const form = document.querySelector("#timeout");
    if (!monitor || !form) return;
    const message = document.querySelector("#monitor-status");
    const deadline = performance.now() + Number(document.querySelector("#remaining").dataset.seconds) * 1000;
    const queue = [];
    const photos=new Map();
    let capturedAt=-Infinity, capturedCount=0;
    function capture(key){
        if(!key || webcam?.dataset.photo!=="true" || performance.now()-capturedAt<60000 || capturedCount>=30)return;
        const video=webcam.querySelector("video");
        if(!video?.videoWidth || video.readyState<2)return;
        capturedAt=performance.now();capturedCount++;
        try{
            const canvas=document.createElement("canvas");
            const scale=Math.min(1,640/video.videoWidth,480/video.videoHeight);
            canvas.width=Math.max(1,Math.round(video.videoWidth*scale));
            canvas.height=Math.max(1,Math.round(video.videoHeight*scale));
            canvas.getContext("2d").drawImage(video,0,0,canvas.width,canvas.height);
            photos.set(key,new Promise(resolve=>canvas.toBlob(resolve,"image/jpeg",0.75)));
        }catch{photos.set(key,Promise.resolve(null));}
    }
    async function upload(key,photo){
        const blob=await photo;
        const url="proctoring/evidence?"+new URLSearchParams({attempt:form.elements.id.value,key});
        const headers={"X-CSRF-Token":form.elements.csrf.value};
        if(window.examClient)headers["X-Exam-Client"]=window.examClient.client;
        try{
            if(blob && blob.size<=204800){
                const r=await fetch(url,{method:"POST",redirect:"error",headers:{...headers,"Content-Type":"image/jpeg"},body:blob});
                if(r.ok || r.status===429)return;
            }
        }catch{/* The event already committed. Only report the upload outcome. */}
        await fetch(url,{method:"POST",redirect:"error",headers:{...headers,"X-Evidence-Result":"failed"}});
    }
    const last = new Map();
    let active = true, busy = false, timer, controller, next = 0, failures = 0;
    let visibilityTimer, fullscreenTimer;
    function stop() {
        active = false;
        clearTimeout(timer);
        clearTimeout(visibilityTimer);
        clearTimeout(fullscreenTimer);
        controller?.abort();
        queue.length = 0;photos.clear();
    }
    function schedule() {
        clearTimeout(timer);
        if (active && queue.length && !busy && navigator.onLine)
            timer = setTimeout(send, Math.max(0, next - performance.now()));
    }
    async function send() {
        if (!active || performance.now() >= deadline) { stop(); return; }
        if (busy || !queue.length) return;
        busy = true;
        controller = new AbortController();
        const timeout = setTimeout(() => controller.abort(), 5000);
        next = performance.now() + 2200;
        try {
            const body = new URLSearchParams({...queue[0], attempt: form.elements.id.value, csrf: form.elements.csrf.value});
            if(photos.has(queue[0].key))body.set("photoExpected","1");
            const headers=window.examClient?{"X-Exam-Client":window.examClient.client}:{};
            const r = await fetch("proctoring/events", {method:"POST", body, headers, signal:controller.signal, redirect:"manual"});
            if (r.headers.get("X-Attempt-State") === "FORCED_SUBMITTED") {
                stop(); window.dispatchEvent(new Event("attempt:terminal")); location.reload(); return;
            }
            if (r.status === 201 || r.status === 204) {
                const item=queue.shift(); failures = 0;
                message.textContent = "";
                if(item?.code==="FULLSCREEN_EXIT")
                    window.dispatchEvent(new CustomEvent("attempt:fullscreen-checked",{detail:item.key}));
                if(item && !["CAMERA_READY","CAMERA_OFF","CAMERA_INTERRUPTED","AI_UNAVAILABLE","CONNECTION_LOST","CONNECTION_RESTORED"].includes(item.code))
                    window.dispatchEvent(new Event("attempt:warning-check"));
                if(item && (r.headers.get("X-Exam-Notice")===item.code || r.status===204 && monitor.dataset.remind?.split(" ").includes(item.code)))
                    window.dispatchEvent(new CustomEvent("attempt:policy-reminder",{detail:item.code}));
                if(item && photos.has(item.key)){const photo=photos.get(item.key);photos.delete(item.key);void upload(item.key,photo).catch(()=>{});}
            } else if (r.status === 429) {
                next = performance.now() + Math.max(60, Number(r.headers.get("Retry-After")) || 60) * 1000;
                message.textContent = "Ghi nhận tín hiệu tạm nghỉ. Bạn vẫn có thể làm và nộp bài.";
            } else if (r.status >= 500) {
                throw new Error();
            } else {
                stop();
                message.textContent = "Ghi nhận tín hiệu đã dừng. Hãy kiểm tra phiên và thời gian làm bài.";
            }
        } catch {
            if (active) {
                next = performance.now() + Math.min(60000, 2200 * 2 ** Math.min(++failures,5));
                message.textContent = "Chưa gửi được tín hiệu. Bạn vẫn có thể làm bài.";
            }
        } finally {
            clearTimeout(timeout); busy = false; schedule();
        }
    }
    function report(code, debounceMs=1500) {
        const now = performance.now();
        if (!active || now >= deadline || now - (last.get(code) ?? -Infinity) < debounceMs) return;
        last.set(code,now);
        if (queue.length >= 20) { message.textContent = "Hàng đợi tín hiệu đã đầy. Bạn vẫn có thể làm bài."; return; }
        // randomUUID requires a secure context. getRandomValues also supports local HTTP deployments.
        const bytes = crypto.getRandomValues(new Uint8Array(16));
        bytes[6] = (bytes[6] & 15) | 64; bytes[8] = (bytes[8] & 63) | 128;
        const hex = Array.from(bytes,b => b.toString(16).padStart(2,"0")).join("");
        const key = [hex.slice(0,8),hex.slice(8,12),hex.slice(12,16),hex.slice(16,20),hex.slice(20)].join("-");
        queue.push({code,key,occurred:new Date().toISOString()});
        schedule();return key;
    }
    const webcam=document.querySelector("[data-webcam]");
    let cameraRequests=0;
    webcam?.addEventListener("webcam:permission-start",()=>{cameraRequests++;});
    webcam?.addEventListener("webcam:permission-end",()=>{cameraRequests=Math.max(0,cameraRequests-1);});
    for(const [event,code] of [["webcam:ready","CAMERA_READY"],["webcam:off","CAMERA_OFF"],
        ["webcam:interrupted","CAMERA_INTERRUPTED"],["webcam:ai-unavailable","AI_UNAVAILABLE"]]){
        webcam?.addEventListener(event,()=>report(code,0));
    }
    if(webcam?.dataset.webcam==="OPTIONAL")report("CAMERA_OFF",0);
    webcam?.addEventListener("face:state",({detail})=>{
        if(detail?.version===1 && ["NO_FACE","MULTIPLE_FACES"].includes(detail.state))
            capture(report(detail.state));
    });
    let blurTimer;
    const watchTab=monitor.dataset.focus==="true", watchBlur=monitor.dataset.blur==="true";
    const watchHiddenBlur=monitor.dataset.blurHidden==="true";
    if (watchTab || watchBlur) {
        let hidden = document.hidden, blurred = !document.hasFocus();
        document.addEventListener("visibilitychange", () => {
            if (document.hidden === hidden) return;
            hidden = document.hidden;
            if (hidden) {
                if (!watchHiddenBlur) clearTimeout(blurTimer);
                if (!watchTab || cameraRequests) return;
                // Browser close/reload can signal hidden just before pagehide.
                clearTimeout(visibilityTimer);
                visibilityTimer = setTimeout(() => {
                    if (!cameraRequests) report("TAB_HIDDEN");
                },350);
            }
        });
        if(watchBlur) window.addEventListener("blur", () => {
            if (blurred) return;
            blurred = true;
            blurTimer = setTimeout(() => {
                if (blurred && (watchHiddenBlur || !document.hidden) && !cameraRequests) report("WINDOW_BLUR");
            },350);
        });
        window.addEventListener("focus", () => { blurred = false; clearTimeout(blurTimer); });
    }
    const button = document.querySelector("#enter-fullscreen");
    if (button) {
        const state = document.querySelector("#fullscreen-state");
        const surface = window.frameElement || document.documentElement;
        const owner = surface.ownerDocument;
        let full = !!owner.fullscreenElement;
        function render() {
            button.hidden = full || !owner.fullscreenEnabled;
            state.textContent = !owner.fullscreenEnabled ? "Không hỗ trợ toàn màn hình" : full ? "Đang toàn màn hình" : "";
        }
        const requestFullscreen = () => owner.fullscreenElement === surface
            ? Promise.resolve()
            : surface.requestFullscreen();
        window.addEventListener("attempt:request-fullscreen", ({detail}) => {
            if (active && performance.now() < deadline && owner.fullscreenEnabled)
                detail.result = requestFullscreen();
        });
        button.addEventListener("click", () => {
            requestFullscreen().catch(() => {
                state.textContent = "Trình duyệt từ chối toàn màn hình. Bạn có thể thử lại.";
            });
        });
        const changes = new AbortController();
        owner.addEventListener("fullscreenchange",() => {
            const previous = full; full = !!owner.fullscreenElement; render();
            if (full) window.dispatchEvent(new Event("attempt:fullscreen-restored"));
            if (active && previous && !full && !cameraRequests) {
                clearTimeout(fullscreenTimer);
                fullscreenTimer = setTimeout(() => {
                    if (!active || cameraRequests) return;
                    const key = report("FULLSCREEN_EXIT");
                    if (!full) window.dispatchEvent(new CustomEvent("attempt:fullscreen-exit",{detail:key}));
                },350);
            }
        },{signal:changes.signal});
        window.addEventListener("pagehide",()=>changes.abort(),{once:true});
        render();
    }
    for (const [event,code] of Object.entries({copy:"COPY_ATTEMPT",cut:"CUT_ATTEMPT",paste:"PASTE_ATTEMPT"})) document.addEventListener(event,e => {
        const selection = event !== "paste" ? window.getSelection() : null;
        const anchor = selection?.anchorNode;
        const selectedQuestion = selection && !selection.isCollapsed &&
            (anchor instanceof Element ? anchor : anchor?.parentElement)?.closest("form.answer");
        if (!e.target?.closest?.("form.answer") && !selectedQuestion) return;
        if (monitor.dataset[event] !== "true") return;
        report(code);
    });
    window.addEventListener("offline",() => report("CONNECTION_LOST"));
    if (monitor.dataset.keyboard==="true") {
        document.addEventListener("keydown", event => {
            if(event.repeat || event.isComposing || event.defaultPrevented || event.getModifierState("AltGraph"))return;
            const key=event.key.toLowerCase();
            const command=(event.ctrlKey || event.metaKey) && !event.altKey;
            // Clipboard is counted by its actual event; reload is counted by navigation.
            if(key==="f5" || command && key==="r")return;
            const editable=event.target instanceof Element && event.target.closest("input, textarea, select, [contenteditable]:not([contenteditable=false])");
            const browserKey=key==="f12"
                || command && (event.shiftKey ? ["i","j","c"].includes(key) : ["p","s","u","t","n","w"].includes(key) || key==="a" && !editable)
                || event.metaKey && event.altKey && !event.ctrlKey && ["i","j","c"].includes(key);
            if(!browserKey)return;
            if(event.cancelable)event.preventDefault();
            report("KEYBOARD_SHORTCUT");
        });
    }
    if (monitor.dataset.reload==="true" && performance.getEntriesByType("navigation")[0]?.type==="reload")
        report("PAGE_RELOAD");
    window.addEventListener("online",() => { report("CONNECTION_RESTORED"); schedule(); });
    window.addEventListener("attempt:contact-ended",stop);
    window.addEventListener("pagehide",stop);
    window.addEventListener("attempt:leaving",stop);
    window.addEventListener("attempt:terminal",stop);
    window.addEventListener("pageshow",e => { if(e.persisted && !window.examClient) location.replace(location.href); });
    form.addEventListener("submit",stop);
})();
