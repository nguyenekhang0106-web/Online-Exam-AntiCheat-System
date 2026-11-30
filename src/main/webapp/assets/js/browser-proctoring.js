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
            const r = await fetch("proctoring/events", {method:"POST", body, signal:controller.signal, redirect:"manual"});
            if (r.headers.get("X-Attempt-State") === "FORCED_SUBMITTED") {
                stop(); window.dispatchEvent(new Event("attempt:terminal")); location.reload(); return;
            }
            if (r.status === 201 || r.status === 204) {
                const item=queue.shift(); failures = 0;
                if(item && ["TAB_HIDDEN","FULLSCREEN_EXIT"].includes(item.code))
                    window.dispatchEvent(new Event("attempt:warning-check"));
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
    function report(code, note, debounceMs=1500) {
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
        message.textContent = note;
        schedule();return key;
    }
    const webcam=document.querySelector("[data-webcam]");
    let cameraRequests=0;
    webcam?.addEventListener("webcam:permission-start",()=>{cameraRequests++;});
    webcam?.addEventListener("webcam:permission-end",()=>{cameraRequests=Math.max(0,cameraRequests-1);});
    for(const [event,code] of [["webcam:ready","CAMERA_READY"],["webcam:off","CAMERA_OFF"],
        ["webcam:interrupted","CAMERA_INTERRUPTED"],["webcam:ai-unavailable","AI_UNAVAILABLE"]]){
        webcam?.addEventListener(event,()=>report(code,"Đã ghi nhận trạng thái webcam cục bộ.",0));
    }
    if(webcam?.dataset.webcam==="OPTIONAL")report("CAMERA_OFF","Webcam tùy chọn chưa bật.",0);
    webcam?.addEventListener("face:state",({detail})=>{
        if(detail?.version===1 && ["NO_FACE","MULTIPLE_FACES"].includes(detail.state))
            capture(report(detail.state,"Đã ghi nhận tín hiệu nhận diện để giảng viên xem xét."));
    });
    let blurTimer;
    if (monitor.dataset.focus === "true") {
        let hidden = document.hidden, blurred = !document.hasFocus();
        document.addEventListener("visibilitychange", () => {
            if (document.hidden === hidden) return;
            hidden = document.hidden;
            if (hidden && !cameraRequests) {
                clearTimeout(blurTimer);
                // Browser close/reload can signal hidden just before pagehide.
                clearTimeout(visibilityTimer);
                visibilityTimer = setTimeout(() => {
                    if (!cameraRequests) report("TAB_HIDDEN","Trang thi vừa bị ẩn. Hãy quay lại tab thi để tiếp tục.");
                },350);
            }
        });
        window.addEventListener("blur", () => {
            if (blurred) return;
            blurred = true;
            blurTimer = setTimeout(() => {
                if (blurred && !document.hidden && !cameraRequests) report("WINDOW_BLUR","Cửa sổ thi vừa mất focus. Hãy quay lại để tiếp tục.");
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
            state.textContent = !owner.fullscreenEnabled ? "Trình duyệt không hỗ trợ toàn màn hình. Bạn có thể tiếp tục làm bài trong cửa sổ này." :
                full ? "Đang toàn màn hình." : "Chưa ở toàn màn hình. Chọn nút bên cạnh nếu trình duyệt không tự mở hoặc vừa tải lại trang.";
        }
        button.addEventListener("click",async () => {
            try { await surface.requestFullscreen(); }
            catch {
                const text = "Trình duyệt từ chối toàn màn hình. Bạn có thể tiếp tục làm bài và thử lại.";
                state.textContent = text;
                const notice = document.querySelector("#fullscreen-notice");
                if (notice && !notice.hidden) notice.textContent = text;
            }
        });
        const changes = new AbortController();
        owner.addEventListener("fullscreenchange",() => {
            const previous = full; full = !!owner.fullscreenElement; render();
            if (full) window.dispatchEvent(new Event("attempt:fullscreen-restored"));
            if (active && previous && !full && !cameraRequests) {
                clearTimeout(fullscreenTimer);
                fullscreenTimer = setTimeout(() => {
                    if (!active || cameraRequests) return;
                    report("FULLSCREEN_EXIT","Bạn vừa thoát toàn màn hình.");
                    if (!full) window.dispatchEvent(new Event("attempt:fullscreen-exit"));
                },350);
            }
        },{signal:changes.signal});
        window.addEventListener("pagehide",()=>changes.abort(),{once:true});
        render();
    }
    for (const event of ["copy","paste"]) document.addEventListener(event,e => {
        const selection = event === "copy" ? window.getSelection() : null;
        const anchor = selection?.anchorNode;
        const selectedQuestion = selection && !selection.isCollapsed &&
            (anchor instanceof Element ? anchor : anchor?.parentElement)?.closest("form.answer");
        if (!e.target?.closest?.("form.answer") && !selectedQuestion) return;
        if (event === "paste" && monitor.dataset.paste !== "true") return;
        report(event === "copy" ? "COPY_ATTEMPT" : "PASTE_ATTEMPT","Đã quan sát thao tác " + (event === "copy" ? "sao chép." : "dán."));
    });
    window.addEventListener("offline",() => report("CONNECTION_LOST","Trình duyệt báo ngoại tuyến."));
    window.addEventListener("online",() => { report("CONNECTION_RESTORED","Trình duyệt báo mạng khả dụng trở lại."); schedule(); });
    window.addEventListener("attempt:contact-ended",stop);
    window.addEventListener("pagehide",stop);
    window.addEventListener("attempt:leaving",stop);
    window.addEventListener("attempt:terminal",stop);
    window.addEventListener("pageshow",e => { if(e.persisted) location.reload(); });
    form.addEventListener("submit",stop);
})();
