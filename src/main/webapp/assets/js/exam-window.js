(() => {
    const log = (stage, detail = {}) => console.debug("[exam-start]", stage, detail);
    const frame = document.querySelector("#exam-frame");
    const launch = document.querySelector("#exam-launch");
    if (launch) {
        const status = document.querySelector("#exam-window-status");
        const workspace = new URL(launch.href);
        const name = "online-exam-" + workspace.searchParams.get("exam");
        let popup, poll;
        launch.hidden = status.hidden = false;
        document.querySelector("#exam-preflight").hidden = true;
        launch.addEventListener("click", event => {
            if (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
            event.preventDefault();
            if (!popup || popup.closed) {
                try { popup = window.open("", name, "popup,width=1120,height=800"); }
                catch { popup = null; }
            }
            if (!popup) {
                workspace.searchParams.set("inline","1");
                log("popup-fallback");
                location.assign(workspace);
                return;
            }
            try {
                if (popup.location.href !== workspace.href) popup.location.replace(workspace);
            } catch { popup.location = workspace.href; }
            popup.focus();
            function state() {
                if (popup.closed) {
                    clearInterval(poll);
                    launch.textContent = "Mở lại cửa sổ thi";
                    status.textContent = "Cửa sổ thi đã đóng. Mở lại để kiểm tra lượt và tiếp tục với các đáp án đã lưu.";
                    return;
                }
                let phase;
                try { phase = popup.document.body?.dataset.examPhase; } catch { return; }
                launch.textContent = "Quay lại cửa sổ thi";
                const text = phase === "active" ? "Lượt thi đang mở trong cửa sổ riêng." :
                    phase === "ended" ? "Lượt thi đã kết thúc. Bạn có thể xem trạng thái và điểm đã công bố trong cửa sổ thi." :
                    phase === "unavailable" ? "Cửa sổ thi đang chờ kết nối hoặc xác thực lại." :
                    "Cửa sổ thi đã mở. Tiếp tục bước chuẩn bị tại đó.";
                if (status.textContent !== text) status.textContent = text;
            }
            clearInterval(poll);
            state();
            poll = setInterval(state, 700);
        });
        return;
    }
    if (frame) {
        const recovery = document.querySelector("#exam-frame-recovery");
        document.querySelector("#exam-frame-retry").addEventListener("click", () => {
            recovery.hidden = true;
            frame.contentWindow.location.replace(frame.src);
        });
        frame.addEventListener("load", () => {
            let page;
            try { page = frame.contentDocument; } catch { /* Security boundary of the browser. */ }
            const active = !!page?.querySelector("#remaining,#exam-client-gate");
            const preparing = !!page?.querySelector("#exam-preflight");
            const confirming = !!page?.querySelector("button[value=submit]");
            const ended = !!page?.querySelector("[data-exam-ended]");
            if (active) log("navigation-confirmed");
            document.body.dataset.examPhase = active || confirming ? "active" :
                preparing ? "preparing" : ended ? "ended" : "unavailable";
            recovery.hidden = active || preparing || confirming || ended;
            if (!active && !preparing && !confirming && document.fullscreenElement === frame)
                document.exitFullscreen().catch(() => {});
        });
        return;
    }
    const preflight = document.querySelector("#exam-preflight");
    const form = preflight?.querySelector("form");
    const resume = preflight?.querySelector("[data-exam-resume]");
    const button = form?.querySelector("button[value=start]");
    const status = preflight?.querySelector("#exam-start-status");
    const navigation = preflight?.querySelector("#exam-start-navigation");
    const camera = form?.querySelector("input[name=cameraReady]");
    const endpoint = form && new URL(form.getAttribute("action"),document.baseURI);
    let pending = false;
    if (document.querySelector("#remaining,#exam-client-gate")) log("navigation-confirmed");
    function statusText(message) {
        status.hidden = false;
        status.textContent = message;
    }
    function fullscreen() {
        if (preflight.dataset.fullscreen !== "true") return;
        const surface = window.frameElement || document.documentElement;
        if (surface.ownerDocument.fullscreenElement || !surface.requestFullscreen) return;
        try { Promise.resolve(surface.requestFullscreen()).catch(() => log("fullscreen-unavailable")); }
        catch { log("fullscreen-unavailable"); }
    }
    async function request(url, body, phase) {
        const controller = new AbortController();
        // Bound network handling only. Fullscreen never gates the POST.
        const timer = setTimeout(() => controller.abort(), phase === "submit" ? 12000 : 5000);
        try {
            const response = await fetch(url, {method: body ? "POST" : "GET", body, signal:controller.signal,
                cache:"no-store",headers:{Accept:"application/json"}});
            log("http-result",{phase,status:response.status,redirected:response.redirected});
            if (!response.ok || response.status === 204 || response.redirected)
                return {status:response.redirected ? 401 : response.status};
            const result = await response.json();
            const next = new URL(result.location, endpoint);
            if (next.origin !== location.origin || next.pathname !== endpoint.pathname ||
                next.searchParams.get("action") !== "take" || !/^[1-9]\d*$/.test(next.searchParams.get("id")))
                throw new Error("invalid navigation");
            return {location:next};
        } finally {
            clearTimeout(timer);
        }
    }
    function goTo(next) {
        navigation.href = next.href;
        navigation.hidden = false;
        log("navigation");
        location.assign(next.href);
    }
    form?.addEventListener("submit", async event => {
        event.preventDefault();
        if (pending) return;
        if (!navigation.hidden) { goTo(new URL(navigation.href)); return; }
        pending = true;
        button.disabled = true;
        form.dataset.startPending = "";
        log("click",{activation:navigator.userActivation?.isActive});
        statusText("Đang vào phòng thi…");
        try {
            // Both play() and fullscreen consume transient activation on some
            // browsers. Initiate them during the original action; await only camera validation.
            const check = {};
            if (camera) form.dispatchEvent(new CustomEvent("exam:verify-camera",{detail:check}));
            fullscreen();
            if (camera && (!await check.result || camera.value !== "ready")) {
                log("validation",{camera:"unavailable"});
                statusText(check.message || "Chưa xác minh được hình camera. Hãy kiểm tra quyền camera rồi thử lại.");
                return;
            }
            log("validation",{camera:camera ? "ready" : "optional"});
            const body = new URLSearchParams(new FormData(form));
            body.set("action","start");
            let result;
            try {
                log("submit");
                result = await request(endpoint,body,"submit");
                if ([502,504].includes(result.status)) throw new Error("upstream result unknown");
            } catch {
                log("submit-unconfirmed");
                const lookup = new URL(endpoint);
                lookup.searchParams.set("action","start-status");
                lookup.searchParams.set("exam",body.get("exam"));
                if(body.get("focus")==="1") lookup.searchParams.set("focus","1");
                try { result = await request(lookup,null,"recovery"); }
                catch { log("recovery-unconfirmed"); }
            }
            if (result?.location) { goTo(result.location); return; }
            statusText({
                400:"Yêu cầu bắt đầu chưa hợp lệ. Hãy mở lại trang chuẩn bị rồi thử lại.",
                401:"Phiên đăng nhập đã hết hạn. Hãy đăng nhập lại rồi mở lượt thi.",
                403:"Không thể xác thực yêu cầu. Hãy mở lại lịch thi và kiểm tra phiên đăng nhập.",
                404:"Không tìm thấy đề thi. Hãy kiểm tra lịch thi.",
                409:"Chưa thể bắt đầu lượt thi. Hãy kiểm tra lịch hoặc mở lại trang để xem lượt đang có.",
                503:"Hệ thống tạm thời chưa thể mở lượt thi. Vui lòng thử lại sau."
            }[result?.status] || "Chưa xác nhận được kết quả. Hãy kiểm tra kết nối rồi nhấn Bắt đầu làm bài để thử lại.");
        } catch {
            log("start-failed");
            statusText("Chưa thể vào phòng thi. Vui lòng thử lại.");
        } finally {
            pending = false;
            delete form.dataset.startPending;
            button.disabled = navigation.hidden && !!camera && !form.hasAttribute("data-camera-verified");
        }
    });
    window.addEventListener("pagehide",()=>log("pagehide"),{once:true});
    resume?.addEventListener("click", event => {
        event.preventDefault();
        if (pending) return;
        pending = true;
        fullscreen();
        location.assign(resume.href);
    });
    for (const link of document.querySelectorAll("[data-return-main]")) {
        link.addEventListener("click", event => {
            const shell = window.top;
            try {
                if (!shell.opener || shell.opener.closed || shell.opener.location.origin !== location.origin) return;
                event.preventDefault();
                shell.opener.location.assign(link.href);
                shell.opener.focus();
                shell.close();
            } catch { /* Follow the schedule link normally. */ }
        });
    }
})();
