// Signals stay on this component. Future detectors may observe the local video.
export function attachWebcam(panel) {
    const video = panel.querySelector("video");
    const start = panel.querySelector("[data-camera-start]");
    const stop = panel.querySelector("[data-camera-stop]");
    const notice = panel.querySelector("[role=status]");
    const confirmation = document.querySelector("input[name=cameraReady]");
    let stream, generation = 0;

    function ready(value) {
        if (confirmation) {
            confirmation.value = value ? "ready" : "";
            confirmation.form.querySelector("button[value=start]").disabled = !value;
        }
    }
    function release(message) {
        generation++;
        panel.dispatchEvent(new Event("webcam:stopped"));
        ready(false);
        if (stream) for (const track of stream.getTracks()) track.stop();
        stream = null;
        video.srcObject = null;
        video.hidden = stop.hidden = true;
        start.disabled = false;
        start.textContent = "Thử lại webcam";
        notice.textContent = message;
    }
    async function activate() {
        if (stream || start.disabled) return;
        if (!window.isSecureContext || !navigator.mediaDevices?.getUserMedia) {
            release("Trình duyệt cần hỗ trợ camera và sử dụng HTTPS hoặc localhost.");
            return;
        }
        const token = ++generation;
        start.disabled = true;
        notice.textContent = "Đang chờ quyền và hình ảnh từ camera…";
        panel.dispatchEvent(new Event("webcam:permission-start"));
        try {
            const media = await navigator.mediaDevices.getUserMedia({video:true, audio:false});
            if (token !== generation) { media.getTracks().forEach(track=>track.stop()); return; }
            stream = media;
            const track = media.getVideoTracks()[0];
            function interrupted() {
                if (token !== generation) return;
                release("Camera bị gián đoạn. Hãy kiểm tra thiết bị và thử lại.");
                panel.dispatchEvent(new Event("webcam:interrupted"));
            }
            track.addEventListener("ended", interrupted);
            track.addEventListener("mute", interrupted);
            video.srcObject = media;
            video.hidden = false;
            const limit = setTimeout(interrupted, 10000);
            try {
                await video.play();
                if (token !== generation) return;
                await new Promise(resolve => video.requestVideoFrameCallback(resolve));
                if (token !== generation) return;
                if (track.readyState !== "live" || track.muted || !video.videoWidth) { interrupted(); return; }
                ready(true);
                stop.hidden = false;
                notice.textContent = "Camera sẵn sàng.";
                panel.dispatchEvent(new Event("webcam:ready"));
                const status=document.getElementById("face-state");
                if(status) import("./face-monitor.js").then(({monitorFaces})=>{
                    if(token===generation)monitorFaces(panel,video,status);
                }).catch(()=>{if(token===generation){status.textContent="AI không khả dụng.";panel.dispatchEvent(new Event("webcam:ai-unavailable"));}});
            } finally { clearTimeout(limit); }
        } catch (error) {
            if (token !== generation) return;
            const messages = {NotAllowedError:"Bạn chưa cấp quyền camera. Hãy kiểm tra quyền của trang rồi thử lại.",
                NotFoundError:"Không tìm thấy camera.",NotReadableError:"Camera đang bận hoặc thiết bị không đọc được."};
            release(messages[error.name] || "Không thể kiểm tra hình ảnh từ webcam.");
        } finally {
            panel.dispatchEvent(new Event("webcam:permission-end"));
        }
    }
    start.addEventListener("click",activate);
    stop.addEventListener("click",()=>{release("Đã tắt webcam.");panel.dispatchEvent(new Event("webcam:off"));});
    const leave = ()=>release("Đã dừng webcam.");
    for (const name of ["pagehide","attempt:leaving","attempt:contact-ended","attempt:terminal"]) window.addEventListener(name,leave);
    document.querySelector("#timeout")?.addEventListener("submit",leave);
    confirmation?.form.addEventListener("formdata",()=>{ if (confirmation.value==="ready") leave(); });
    async function resume() {
        if (!document.querySelector("#remaining") || panel.dataset.webcam!=="REQUIRED") return;
        const current = generation;
        try {
            const permission = await navigator.permissions.query({name:"camera"});
            if (current === generation && permission.state==="granted" && document.visibilityState==="visible") await activate();
        } catch { /* Manual start remains available. */ }
    }
    window.addEventListener("pageshow",resume);
    resume();
}
const panel=document.querySelector("[data-webcam]");
if(panel) attachWebcam(panel);
