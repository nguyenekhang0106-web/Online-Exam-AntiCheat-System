// One source track feeds the inline player and, when requested, Live Camera.
export function attachWebcam(panel) {
    const video = panel.querySelector("video");
    const start = panel.querySelector("[data-camera-start]");
    const stop = panel.querySelector("[data-camera-stop]");
    const notice = panel.querySelector("[role=status]");
    const confirmation = document.querySelector("input[name=cameraReady]");
    const sample = document.createElement("canvas");
    sample.width = 12;
    sample.height = 9;
    const pixels = sample.getContext("2d", {willReadFrequently:true});
    let stream, generation = 0, permissionToken, timer, frameCallback;
    let hasFrame = false, reportedIssue = false, gestureRequired = false;
    let lastFrame, lastMedia, presented, lastPresented, retries, playAttempt = 0, terminal = false;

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
        playAttempt++;
        clearInterval(timer);
        cancelFrameWatch();
        panel.dispatchEvent(new Event("webcam:stopped"));
        ready(false);
        if (stream) for (const track of stream.getTracks()) track.stop();
        stream = null;
        hasFrame = reportedIssue = gestureRequired = false;
        presented = lastPresented = lastMedia = undefined;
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
    function cancelFrameWatch() {
        if (frameCallback !== undefined) video.cancelVideoFrameCallback?.(frameCallback);
        frameCallback = undefined;
    }
    function watchFrames() {
        if (!stream || typeof video.requestVideoFrameCallback !== "function") return;
        cancelFrameWatch();
        const token = generation;
        function received(_, metadata) {
            if (generation !== token) return;
            presented = metadata.mediaTime;
            frameCallback = video.requestVideoFrameCallback(received);
        }
        frameCallback = video.requestVideoFrameCallback(received);
    }
    function loseFrame() {
        if (!hasFrame) return;
        hasFrame = false;
        ready(false);
        panel.dispatchEvent(new Event("webcam:frames-lost"));
    }
    function previewIssue(message) {
        loseFrame();
        panel.dataset.cameraState = "interrupted";
        if (notice.textContent !== message) notice.textContent = message;
        start.disabled = false;
        start.textContent = "Phát lại hình camera";
        if (!reportedIssue) {
            reportedIssue = true;
            panel.dispatchEvent(new Event("webcam:interrupted"));
        }
    }
    function playPreview(reattach = false) {
        if (!stream || document.hidden) return;
        const attempt = ++playAttempt;
        video.defaultMuted = video.muted = video.playsInline = true;
        if (reattach) {
            // Detach only the local player. The source track remains owned by this attempt.
            video.srcObject = null;
            video.srcObject = stream;
            presented = lastPresented = lastMedia = undefined;
            watchFrames();
        }
        const blocked = error => {
            if (attempt !== playAttempt || document.hidden) return;
            if (error.name === "NotAllowedError") gestureRequired = true;
            previewIssue(gestureRequired ? "Hãy nhấn Phát lại hình camera để trình duyệt cho phép phát."
                : "Không phát được hình camera. Hãy thử phát lại.");
        };
        try { Promise.resolve(video.play()).catch(blocked); }
        catch (error) { blocked(error); }
    }
    function resumePreview() {
        if (!stream || document.hidden) return;
        lastFrame = performance.now();
        retries = 0;
        lastPresented = presented;
        lastMedia = video.currentTime;
        watchFrames();
        if (!gestureRequired) playPreview();
    }
    function inspectFrame() {
        if (document.hidden || !stream) return;
        const now = performance.now();
        const track = stream.getVideoTracks()[0];
        const newFrame = typeof video.requestVideoFrameCallback === "function"
            ? presented !== undefined && presented !== lastPresented : video.currentTime > 0 && video.currentTime !== lastMedia;
        if (track.readyState === "live" && track.enabled && !track.muted && !video.paused
            && video.readyState >= 2 && video.videoWidth && video.videoHeight && newFrame && pixels) {
            lastPresented = presented;
            lastMedia = video.currentTime;
            let usable = false;
            try {
                pixels.clearRect(0,0,sample.width,sample.height);
                pixels.drawImage(video, 0, 0, sample.width, sample.height);
                const rgba = pixels.getImageData(0, 0, sample.width, sample.height).data;
                // Reject near-black output, including a blank camera surface. A dark room with visible detail can still be sampled.
                usable = rgba.some((value, index) => index % 4 !== 3 && value > 16);
            } catch { /* A frame may become unavailable between readiness and drawing. */ }
            if (usable) {
                lastFrame = now;
                retries = 0;
                gestureRequired = false;
                if (!hasFrame) {
                    const announce = panel.dataset.cameraState !== "ready";
                    hasFrame = true;
                    reportedIssue = false;
                    ready(true);
                    start.disabled = true;
                    if (stop) stop.hidden = false;
                    panel.dataset.cameraState = "ready";
                    notice.textContent = "Camera sẵn sàng.";
                    if (announce) panel.dispatchEvent(new Event("webcam:ready"));
                }
                panel.dispatchEvent(new CustomEvent("webcam:frame",{detail:now}));
                return;
            }
            loseFrame();
        }
        if (now - lastFrame > 1100) loseFrame();
        if (now - lastFrame < 4000 || gestureRequired) return;
        previewIssue("Khung hình camera bị gián đoạn. Hãy thử phát lại nếu ảnh chưa trở về.");
        if (!track.muted && retries < 2) {
            retries++;
            lastFrame = now;
            playPreview(retries === 2);
        }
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
            const track = media.getVideoTracks()[0];
            if (!track || track.readyState !== "live") {
                for (const item of media.getTracks()) item.stop();
                throw new Error("No video track");
            }
            stream = media;
            function interrupted() {
                if (token !== generation) return;
                release("Camera bị gián đoạn. Hãy kiểm tra thiết bị và thử lại.", true);
                panel.dispatchEvent(new Event("webcam:interrupted"));
            }
            track.addEventListener("ended", interrupted);
            track.addEventListener("mute", () => {
                if (token !== generation) return;
                loseFrame();
                if (!document.hidden) previewIssue("Camera tạm gián đoạn. Hãy quay lại màn hình thi và thử phát lại.");
            });
            track.addEventListener("unmute", () => { if (token === generation) resumePreview(); });
            video.defaultMuted = video.muted = video.playsInline = true;
            video.srcObject = media;
            video.hidden = false;
            if (stop) stop.hidden = false;
            notice.textContent = "Đã có quyền camera. Đang chờ khung hình…";
            panel.dispatchEvent(new Event("webcam:source"));
            resumePreview();
            timer = setInterval(inspectFrame, 250);
            const status = panel.querySelector("#face-state");
            const monitor = new URL("./face-monitor.js",import.meta.url);
            monitor.search = new URL(import.meta.url).search;
            if (status) import(monitor.href).then(({monitorFaces})=>{
                if (token === generation) monitorFaces(panel,video,status);
            }).catch(()=>{
                if (token !== generation) return;
                status.textContent = "AI không khả dụng.";
                panel.dispatchEvent(new Event("webcam:ai-unavailable"));
            });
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
    start.addEventListener("click",()=>{
        if (terminal) return;
        if (!stream) { activate(); return; }
        gestureRequired = false;
        retries = 0;
        lastFrame = performance.now();
        playPreview(); // Keep playback in the original click for browsers that require user activation.
    });
    document.addEventListener("visibilitychange",()=>{
        if (document.hidden) { cancelFrameWatch(); loseFrame(); return; }
        resumePreview();
    });
    video.addEventListener("pause",()=>{if(stream)loseFrame();});
    stop?.addEventListener("click",()=>{
        release("Đã tắt webcam.");
        delete panel.dataset.cameraState;
        panel.dispatchEvent(new Event("webcam:off"));
    });
    const leave = event=>{
        if (event?.type !== "pagehide") terminal = true;
        release("Đã dừng webcam.");
    };
    for (const name of ["pagehide","attempt:leaving","attempt:contact-ended","attempt:terminal"]) window.addEventListener(name,leave);
    document.querySelector("#timeout")?.addEventListener("submit",leave);
    confirmation?.form.addEventListener("formdata",()=>{ if (confirmation.value==="ready") release("Đã dừng webcam."); });
    async function resume() {
        if (terminal || !document.querySelector("#remaining") || panel.dataset.webcam!=="REQUIRED") return;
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
