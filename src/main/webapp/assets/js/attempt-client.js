(() => {
    const gate = document.querySelector("#exam-client-gate");
    if (!gate) return;
    const status = gate.querySelector("#exam-client-status");
    const retry = gate.querySelector("#exam-client-retry");
    // A new document has a new capability, including a browser-duplicated tab.
    const bytes = crypto.getRandomValues(new Uint8Array(16));
    bytes[6] = (bytes[6] & 15) | 64;
    bytes[8] = (bytes[8] & 63) | 128;
    const hex = [...bytes].map(value => value.toString(16).padStart(2,"0")).join("");
    const client = [hex.slice(0,8),hex.slice(8,12),hex.slice(12,16),hex.slice(16,20),hex.slice(20)].join("-");
    const endpoint = "proctoring/heartbeat";
    const reloading = performance.getEntriesByType("navigation")[0]?.type === "reload";
    let content, pending = false, abandoned = false, claimed = false;
    const fields = lease => new URLSearchParams({attempt: gate.dataset.attempt, csrf: gate.dataset.csrf, client, lease});
    const headers = {"X-Exam-Client":client};

    function release() {
        if (claimed) {
            claimed = false;
            navigator.sendBeacon(endpoint, fields("release"));
        }
    }
    function message(text) {
        status.textContent = text;
        gate.hidden = false;
        retry.hidden = false;
    }
    async function activate(node, view) {
        const scripts = [...node.querySelectorAll("script[src]")];
        scripts.forEach(script => script.remove());
        for (const media of node.querySelectorAll("[data-question-media][data-src]")) {
            const url = new URL(media.dataset.src, location.href);
            url.searchParams.set("view", view);
            media.src = url.href;
        }
        for (const form of node.querySelectorAll("form")) {
            const input = document.createElement("input");
            input.type = "hidden";
            input.name = "client";
            input.value = client;
            form.append(input);
        }
        content = node;
        gate.after(node);
        gate.hidden = true;
        // Register the event consumers before initializing webcam and live media.
        scripts.sort((a,b) => Number(a.type === "module") - Number(b.type === "module"));
        for (const prior of scripts) {
            await new Promise((resolve,reject) => {
                const script = document.createElement("script");
                script.addEventListener("load", resolve, {once:true});
                script.addEventListener("error", reject, {once:true});
                script.type = prior.type || "text/javascript";
                script.src = prior.getAttribute("src");
                node.append(script);
            });
        }
    }
    async function claim() {
        if (pending || abandoned || content) return;
        pending = true;
        retry.hidden = true;
        status.textContent = "Đang kiểm tra cửa sổ làm bài…";
        try {
            let response;
            for (let n = 0; n < (reloading ? 4 : 1); n++) {
                response = await fetch(endpoint,{method:"POST",body:fields(reloading ? "resume" : "claim"),redirect:"manual"});
                if (abandoned || response.headers.get("X-Exam-Client-State") !== "BLOCKED" || !reloading || n===3) break;
                await new Promise(resolve => setTimeout(resolve,250));
            }
            if (response.headers.get("X-Attempt-State") === "FORCED_SUBMITTED") {
                location.reload();
                return;
            }
            if (response.headers.get("X-Exam-Client-State") === "BLOCKED") {
                message("Lượt thi đang hoạt động trên cửa sổ hoặc phiên khác. Hãy quay lại cửa sổ đó, hoặc thử mở lại sau khi kết nối cũ hết hiệu lực.");
                return;
            }
            const view = response.headers.get("X-Exam-View");
            if (!response.ok || !view) {
                message(response.status === 401 || response.type === "opaqueredirect"
                    ? "Phiên đăng nhập đã hết hiệu lực. Hãy đăng nhập lại."
                    : "Chưa mở được lượt thi. Hãy kiểm tra thời gian thi và kết nối rồi thử lại.");
                return;
            }
            claimed = true;
            if (abandoned) { release(); return; }
            const paper = await fetch(location.href,{headers,redirect:"error",cache:"no-store"});
            if (!paper.ok) throw Error("paper");
            const doc = new DOMParser().parseFromString(await paper.text(),"text/html");
            const node = doc.querySelector("#exam-client-content");
            if (!node) { release(); location.replace(location.href); return; }
            window.examClient = Object.freeze({client,view});
            await activate(node,view);
            const notice = response.headers.get("X-Exam-Notice");
            if (notice) window.dispatchEvent(new CustomEvent("attempt:session-reminder",{detail:notice}));
        } catch {
            if (content) window.dispatchEvent(new Event("attempt:contact-ended"));
            else { release(); message("Chưa tải được lượt thi. Hãy kiểm tra kết nối và thử lại."); }
        } finally {
            pending = false;
        }
    }
    retry.addEventListener("click", () => {
        if (content) location.replace(location.href);
        else void claim();
    });
    window.addEventListener("attempt:contact-ended", () => {
        release();
        if (content) {
            for (const audio of content.querySelectorAll("audio[data-question-media]")) audio.pause();
            content.inert = true;
            // display:contents does not hide descendants on its own.
            content.style.display = "none";
        }
        message("Cửa sổ này đã mất quyền làm bài hoặc phiên đăng nhập đã hết hiệu lực. Hãy kiểm tra lượt thi rồi thử mở lại.");
    });
    window.addEventListener("pagehide", () => { abandoned = true; release(); });
    window.addEventListener("pageshow", event => { if (event.persisted) location.replace(location.href); });
    void claim();
})();
