(() => {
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
            if (!popup || popup.closed) popup = window.open("", name, "popup,width=1120,height=800");
            if (!popup) {
                workspace.searchParams.set("inline","1");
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
    let pending = false, submitting = false;
    function fullscreen() {
        if (preflight.dataset.fullscreen !== "true") return Promise.resolve();
        const surface = window.frameElement || document.documentElement;
        if (surface.ownerDocument.fullscreenElement || !surface.requestFullscreen) return Promise.resolve();
        return surface.requestFullscreen().catch(() => {});
    }
    form?.addEventListener("submit", event => {
        if (submitting) return;
        event.preventDefault();
        if (pending) return;
        pending = true;
        const button = event.submitter || form.querySelector("button[value=start]");
        const enter = fullscreen();
        button.disabled = true;
        enter.finally(() => {
            submitting = true;
            button.disabled = false;
            form.requestSubmit(button);
            button.disabled = true;
        });
    });
    resume?.addEventListener("click", event => {
        event.preventDefault();
        if (pending) return;
        pending = true;
        fullscreen().finally(() => location.assign(resume.href));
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
