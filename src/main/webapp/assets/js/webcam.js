// Signals stay on this component. Future detectors may observe the local video.
export function attachWebcam(panel) {
    const video = panel.querySelector("video");
    const start = panel.querySelector("[data-camera-start]");
    const stop = panel.querySelector("[data-camera-stop]");
    const notice = panel.querySelector("[role=status]");
    const confirmation = document.querySelector("input[name=cameraReady]");
    let stream, generation = 0, permissionToken;

    function finishPermission(token) {
        if (permissionToken !== token) return;
        permissionToken = undefined;
        panel.dispatchEvent(new Event("webcam:permission-end"));
    }

    function ready(value) {
        if (confirmation) {
            confirmation.value = value ? "ready" : "";
            confirmation.form.querySelector("button[value=start]").disabled = !value;
        }
    }
    function release(message, needsRecovery = false) {
        if (permissionToken !== undefined) finishPermission(permissionToken);
        generation++;
        panel.dispatchEvent(new Event("webcam:stopped"));
        ready(false);
        if (stream) for (const track of stream.getTracks()) track.stop();
        stream = null;
        video.srcObject = null;
        video.hidden = true;
        if (stop) stop.hidden = true;
        panel.dataset.cameraState = "interrupted";
        start.disabled = false;
        start.textContent = "Thử lại webcam";
        notice.textContent = needsRecovery && panel.dataset.webcam === "REQUIRED" && panel.classList.contains("exam-camera")
            ? "Cần khôi phục webcam để tiếp tục giám sát. " + message
            : message;
    }
    async function activate() {
        if (stream || start.disabled) return;
        if (!window.isSecureContext || !navigator.mediaDevices?.getUserMedia) {
            release("Trình duyệt cần hỗ trợ camera và sử dụng HTTPS hoặc localhost.", true);
            return;
        }
        const token = ++generation;
        start.disabled = true;
        panel.dataset.cameraState = "starting";
        notice.textContent = "Đang chờ trình duyệt cấp quyền camera…";
        permissionToken = token;
        panel.dispatchEvent(new Event("webcam:permission-start"));
        const permissionHint = setTimeout(() => {
            if (token === generation && !stream)
                notice.textContent = "Webcam đang chờ cấp quyền. Hãy kiểm tra lời nhắc hoặc quyền Camera cạnh thanh địa chỉ.";
        }, 5000);
        try {
            const media = await navigator.mediaDevices.getUserMedia({video:true, audio:false});
            if (token !== generation) { media.getTracks().forEach(track=>track.stop()); return; }
            stream = media;
            const track = media.getVideoTracks()[0];
            function interrupted() {
                if (token !== generation) return;
                release("Camera bị gián đoạn. Hãy kiểm tra thiết bị và thử lại.", true);
                panel.dispatchEvent(new Event("webcam:interrupted"));
            }
            track.addEventListener("ended", interrupted);
            track.addEventListener("mute", interrupted);
            video.srcObject = media;
            video.hidden = false;
            notice.textContent = "Đã có quyền camera. Đang chờ khung hình…";
            let frame, limit;
            try {
                const decoded = video.play().then(() => {
                    if (token !== generation) return;
                    return new Promise(resolve => { frame = video.requestVideoFrameCallback(resolve); });
                });
                const deadline = new Promise(resolve => { limit = setTimeout(() => resolve(false), 10000); });
                const received = await Promise.race([decoded.then(() => true),deadline]);
                if (token !== generation) return;
                if (!received || track.readyState !== "live" || track.muted || !video.videoWidth || !video.videoHeight) { interrupted(); return; }
                ready(true);
                if (stop) stop.hidden = false;
                panel.dataset.cameraState = "ready";
                notice.textContent = "Camera sẵn sàng.";
                panel.dispatchEvent(new Event("webcam:ready"));
                const status=document.getElementById("face-state");
                const monitor = new URL("./face-monitor.js",import.meta.url);
                monitor.search = new URL(import.meta.url).search;
                if(status) import(monitor.href).then(({monitorFaces})=>{
                    if(token===generation)monitorFaces(panel,video,status);
                }).catch(()=>{if(token===generation){status.textContent="AI không khả dụng.";panel.dispatchEvent(new Event("webcam:ai-unavailable"));}});
            } finally {
                clearTimeout(limit);
                if (frame !== undefined) video.cancelVideoFrameCallback?.(frame);
            }
        } catch (error) {
            if (token !== generation) return;
            const messages = {NotAllowedError:"Bạn chưa cấp quyền camera. Hãy kiểm tra quyền của trang rồi thử lại.",
                NotFoundError:"Không tìm thấy camera.",NotReadableError:"Camera đang bận hoặc thiết bị không đọc được."};
            release(messages[error.name] || "Không thể kiểm tra hình ảnh từ webcam.", true);
        } finally {
            clearTimeout(permissionHint);
            finishPermission(token);
        }
    }
    start.addEventListener("click",activate);
    stop?.addEventListener("click",()=>{
        release("Đã tắt webcam.");
        delete panel.dataset.cameraState;
        panel.dispatchEvent(new Event("webcam:off"));
    });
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
