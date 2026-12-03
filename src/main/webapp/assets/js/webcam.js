// One source track feeds the inline player and, when requested, Live Camera.
export function attachWebcam(panel) {
    const video = panel.querySelector("video");
    const start = panel.querySelector("[data-camera-start]");
    const stop = panel.querySelector("[data-camera-stop]");
    const notice = panel.querySelector("[role=status]");
    const confirmation = document.querySelector("input[name=cameraReady]");
    const frameGrace = 8000, muteGrace = 2000, aiGrace = 1100;
    const sample = document.createElement("canvas");
    sample.width = 12;
    sample.height = 9;
    const pixels = sample.getContext("2d", {willReadFrequently:true});
    let stream, generation = 0, permissionToken, timer, frameCallback;
    let hasFrame = false, admitted = false, gestureRequired = false;
    let lastFrame, stalledSince, mutedSince, recoveryAt, lastMedia, presented, lastPresented, lastDecoded;
    let retries, goodFrames, playAttempt = 0, terminal = false;
    let finishStartCheck;

    const source = () => stream?.getVideoTracks()[0];
    function diagnose(event) {
        const track = source();
        console.debug("[exam-camera]", event, {
            track: track?.readyState, muted: track?.muted, enabled: track?.enabled,
            paused: video.paused, readyState: video.readyState, width: video.videoWidth, height: video.videoHeight,
            mediaTime: Number(video.currentTime.toFixed(2)), visibility: document.visibilityState,
            frameAgeMs: lastFrame === undefined ? null : Math.round(performance.now() - lastFrame)
        });
    }

    function finishPermission(token) {
        if (permissionToken !== token) return;
        permissionToken = undefined;
        panel.dispatchEvent(new Event("webcam:permission-end"));
    }

    function ready(value) {
        if (value === admitted) return;
        admitted = value;
        if (confirmation) {
            confirmation.value = value ? "ready" : "";
            confirmation.form.toggleAttribute("data-camera-verified",value);
            if (!confirmation.form.hasAttribute("data-start-pending"))
                confirmation.form.querySelector("button[value=start]").disabled = !value;
        }
        diagnose(value ? "frame-verified" : "readiness-lost");
    }
    function release(message, needsRecovery = false) {
        if (permissionToken !== undefined) finishPermission(permissionToken);
        generation++;
        playAttempt++;
        clearInterval(timer);
        cancelFrameWatch();
        panel.dispatchEvent(new Event("webcam:stopped"));
        ready(false);
        finishStartCheck?.(false);
        if (stream) for (const track of stream.getTracks()) track.stop();
        stream = null;
        hasFrame = gestureRequired = false;
        presented = lastPresented = lastMedia = lastDecoded = lastFrame = mutedSince = undefined;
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
            presented = metadata.presentedFrames ?? metadata.mediaTime;
            frameCallback = video.requestVideoFrameCallback(received);
        }
        frameCallback = video.requestVideoFrameCallback(received);
    }
    function loseFrame() {
        if (!hasFrame) return;
        hasFrame = false;
        panel.dispatchEvent(new Event("webcam:frames-lost"));
    }
    function previewIssue(message, sourceInterrupted = false) {
        loseFrame();
        ready(false);
        const changed = panel.dataset.cameraState !== "interrupted" || notice.textContent !== message;
        panel.dataset.cameraState = "interrupted";
        if (notice.textContent !== message) notice.textContent = message;
        start.disabled = false;
        start.textContent = "Phát lại hình camera";
        if (changed) {
            diagnose(sourceInterrupted ? "source-interrupted" : "preview-unavailable");
            if (sourceInterrupted) panel.dispatchEvent(new Event("webcam:interrupted"));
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
            presented = lastPresented = lastMedia = lastDecoded = undefined;
            watchFrames();
        }
        const blocked = error => {
            if (attempt !== playAttempt || document.hidden) return;
            if (error.name === "NotAllowedError") gestureRequired = true;
            if (!admitted && gestureRequired) previewIssue("Hãy nhấn Phát lại hình camera để trình duyệt cho phép phát.");
        };
        try { Promise.resolve(video.play()).catch(blocked); }
        catch (error) { blocked(error); }
    }
    function resumePreview() {
        if (!stream || document.hidden) return;
        stalledSince = performance.now();
        recoveryAt = stalledSince + frameGrace;
        goodFrames = 0;
        retries = 0;
        lastPresented = presented;
        lastMedia = video.currentTime;
        watchFrames();
        if (!gestureRequired) playPreview();
    }
    function inspectFrame() {
        if (document.hidden || !stream) return;
        const now = performance.now();
        const track = source();
        const clockMoved = video.currentTime > 0 && video.currentTime !== lastMedia;
        const decoded = video.getVideoPlaybackQuality?.()?.totalVideoFrames;
        const compositorMoved = presented !== undefined && presented !== lastPresented;
        const decoderMoved = decoded > 0 && decoded !== lastDecoded;
        // The compositor can stop calling back when the preview goes offscreen.
        // Some engines expose a playback clock but no usable decoded-frame counter.
        const newFrame = compositorMoved || decoderMoved || clockMoved;
        lastPresented = presented;
        lastMedia = video.currentTime;
        lastDecoded = decoded;
        if (track.readyState === "live" && track.enabled && !track.muted && !video.paused
            && video.readyState >= 2 && video.videoWidth && video.videoHeight && newFrame && pixels) {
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
                stalledSince = now;
                if (++goodFrames >= 2) {
                    retries = 0;
                    gestureRequired = false;
                    if (!admitted) {
                        ready(true);
                        start.disabled = true;
                        if (stop) stop.hidden = false;
                        panel.dataset.cameraState = "ready";
                        notice.textContent = "Camera sẵn sàng.";
                        panel.dispatchEvent(new Event("webcam:ready"));
                    }
                }
                if (admitted && confirmation) {
                    if (notice.textContent !== "Camera sẵn sàng.") notice.textContent = "Camera sẵn sàng.";
                    if (finishStartCheck) finishStartCheck(true);
                }
                // Clock progress alone can keep preflight responsive, but where a
                // decoder counter exists AI requires evidence of a new decoded frame.
                if (!compositorMoved && !decoderMoved && decoded > 0) {
                    loseFrame();
                    return;
                }
                hasFrame = true;
                panel.dispatchEvent(new CustomEvent("webcam:frame",{detail:now}));
                return;
            }
            loseFrame();
        }
        if (now - (lastFrame ?? stalledSince) > aiGrace) loseFrame();
        if (now - stalledSince > aiGrace) goodFrames = 0;
        if (track.muted || !track.enabled) {
            mutedSince ??= now;
            if (now - mutedSince >= muteGrace)
                previewIssue("Camera tạm gián đoạn. Hãy quay lại màn hình thi và thử phát lại.", true);
            return;
        }
        mutedSince = undefined;
        // Offscreen pauses and frame delays do not revoke a previously verified
        // source. A start click still requires a recent usable frame.
        const rect = video.getBoundingClientRect();
        if (rect.bottom <= 0 || rect.top >= innerHeight || !rect.width || !rect.height) {
            if (admitted && confirmation && now - lastFrame > frameGrace &&
                notice.textContent !== "Camera đang bật. Hình xem trước đang ngoài màn hình.") {
                notice.textContent = "Camera đang bật. Hình xem trước đang ngoài màn hình.";
            }
            stalledSince = now;
            return;
        }
        if (now - stalledSince < frameGrace) return;
        previewIssue(gestureRequired ? "Hãy nhấn Phát lại hình camera để trình duyệt cho phép phát."
            : "Camera đã bật nhưng hình xem trước chưa cập nhật. Hãy giữ hình camera trong màn hình và thử phát lại.");
        if (!gestureRequired && retries < 2 && now >= recoveryAt) {
            retries++;
            recoveryAt = now + frameGrace;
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
                diagnose("track-ended");
                release("Camera bị gián đoạn. Hãy kiểm tra thiết bị và thử lại.", true);
                panel.dispatchEvent(new Event("webcam:interrupted"));
            }
            track.addEventListener("ended", interrupted);
            track.addEventListener("mute", () => {
                if (token !== generation) return;
                loseFrame();
                mutedSince = performance.now();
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
            diagnose(Object.hasOwn(messages,error.name) ? error.name : "acquisition-failed");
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
        resumePreview(); // Keep playback in the original click for browsers that require user activation.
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
    function currentReadiness() {
        const track = source();
        return admitted && !document.hidden && track?.readyState === "live" && track.enabled && !track.muted
            && lastFrame !== undefined && performance.now() - lastFrame <= frameGrace;
    }
    confirmation?.form.addEventListener("exam:verify-camera", ({detail}) => {
        const track = source();
        if (track?.readyState === "live" && (video.paused || gestureRequired ||
            lastFrame === undefined || performance.now() - lastFrame > aiGrace)) playPreview();
        confirmation.value = "";
        if (currentReadiness()) {
            confirmation.value = "ready";
            detail.result = true;
            return;
        }
        if (!admitted || track?.readyState !== "live" || !track.enabled || document.hidden) {
            detail.result = false;
            detail.message = "Camera chưa khả dụng. Hãy xem lại quyền hoặc thử lại webcam trước khi bắt đầu.";
            return;
        }
        video.scrollIntoView({block:"nearest"});
        diagnose("waiting-for-start-frame");
        detail.result = new Promise(resolve => {
            const timer = setTimeout(() => finishStartCheck(false), 3000);
            finishStartCheck = verified => {
                clearTimeout(timer);
                finishStartCheck = undefined;
                const usable = verified && currentReadiness();
                confirmation.value = usable ? "ready" : "";
                detail.message = "Chưa xác minh được khung hình mới. Hãy giữ camera trong màn hình rồi thử lại.";
                resolve(usable);
            };
        });
    });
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
