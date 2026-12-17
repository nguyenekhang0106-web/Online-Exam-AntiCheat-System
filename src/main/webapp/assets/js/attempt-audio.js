(() => {
    const layout = document.querySelector(".exam-paper");
    const attempt = layout.dataset.paperId;
    const csrf = layout.querySelector("form.answer [name=csrf]")?.value;
    const players = [];
    let ended = false;

    function requestId() {
        const bytes = crypto.getRandomValues(new Uint8Array(16));
        bytes[6] = (bytes[6] & 15) | 64;
        bytes[8] = (bytes[8] & 63) | 128;
        const hex = [...bytes].map(byte => byte.toString(16).padStart(2,"0")).join("");
        return [hex.slice(0,8),hex.slice(8,12),hex.slice(12,16),hex.slice(16,20),hex.slice(20)].join("-");
    }

    function makePlayer(container) {
        const audio = container.querySelector("audio");
        const play = container.querySelector("[data-audio-play]");
        const retry = container.querySelector("[data-audio-retry]");
        const abandon = container.querySelector("[data-audio-abandon]");
        const progress = container.querySelector("[data-audio-progress]");
        const timer = container.querySelector("[data-audio-time]");
        const status = container.querySelector("[data-audio-status]");
        const count = container.closest(".exam-audio").querySelector("[data-audio-count]");
        const speed = container.querySelector("[data-audio-speed]");
        const attachment = container.dataset.managedAudio;
        const pauseAllowed = container.dataset.pause === "true";
        const seekAllowed = container.dataset.seek === "true";
        const limit = Number(container.dataset.limit);
        const format = seconds => `${Math.floor(seconds/60)}:${String(Math.floor(seconds%60)).padStart(2,"0")}`;
        let receipt, token, pending, initialized, fetching, needsFinish, changingSource;
        let lastTime = 0, lastSaved = 0, replayPoint = 0, mediaRetried = false, request, sourceAt = 0;

        async function post(operation, fields = {}) {
            const body = new URLSearchParams({action:"audio-play",id:attempt,attachment,csrf,operation,...fields});
            if (window.examClient?.client) body.set("client",window.examClient.client);
            const response = await fetch("attempts",{method:"POST",body,cache:"no-store",redirect:"error",signal:AbortSignal.timeout(9000)});
            if (!response.ok) throw Error("Phiên thi hoặc kết nối chưa cho phép thao tác audio.");
            return response.json();
        }

        function render(message = "") {
            const used = receipt?.used;
            const interrupted = !token && ["RESUMABLE","INTERRUPTED"].includes(receipt?.state);
            const exhausted = !token && receipt?.state === "EXHAUSTED";
            play.textContent = needsFinish ? "Xác nhận kết thúc"
                : exhausted ? "Hết lượt" : !audio.paused ? (pauseAllowed ? "Tạm dừng" : "Đang phát") : token || receipt?.state === "RESUMABLE" ? "Tiếp tục nghe" : "Phát";
            play.disabled = ended || pending || exhausted || receipt?.state === "INTERRUPTED" && !token
                || (!audio.paused && !pauseAllowed);
            abandon.hidden = ended || !(interrupted || token && audio.error);
            abandon.disabled = Boolean(pending);
            count.textContent = !limit ? "Không giới hạn"
                : used === undefined ? "Tối đa " + limit + " lượt"
                : "Còn " + Math.max(0,limit-used) + "/" + limit + " lượt";
            const detail = pending ? (needsFinish ? "Đang xác nhận…" : "Đang kiểm tra quyền phát…")
                : exhausted ? "Đã dùng hết lượt nghe"
                : interrupted ? (receipt.state === "RESUMABLE" ? "Có thể nghe tiếp" : "Đã hết quyền khôi phục phiên nghe này.")
                : !audio.paused ? "Đang phát" : token ? "Đã tạm dừng"
                : used === undefined ? "Đang kiểm tra…" : used ? "Đã nghe " + used + " lần" : "Chưa nghe";
            status.dataset.state = message ? "error" : !audio.paused ? "playing" : "idle";
            status.textContent = message || detail;
            if (seekAllowed) progress.disabled = ended || !token || !Number.isFinite(audio.duration);
        }

        async function inspect() {
            if (ended || initialized || pending || fetching || container.closest("[hidden]")) return;
            fetching = true;
            try {
                const result = await post("status");
                if (!pending && !token && !initialized) {
                    receipt = result;
                    initialized = true;
                    render();
                }
            } catch {
                if (!pending && !initialized) render("Chưa kiểm tra được số lượt nghe. Bạn có thể nhấn Phát để thử lại.");
            } finally { fetching = false; }
        }

        function mediaUrl() {
            const source = new URL("attempts",location.href);
            source.search = new URLSearchParams({action:"media",id:attempt,attachment,play:token});
            if (window.examClient?.view) source.searchParams.set("view",window.examClient.view);
            return source.href;
        }

        function load(position) {
            replayPoint = position;
            lastTime = position;
            changingSource = true;
            sourceAt = Date.now();
            audio.src = mediaUrl();
        }

        async function startPlayback() {
            if (ended || !container.isConnected) return;
            try {
                await audio.play();
                render();
            } catch {
                if (audio.error) failedMedia();
                else render("Trình duyệt chưa phát audio. Nhấn Tiếp tục nghe để thử lại trong cùng lượt.");
            }
        }

        async function handlePlay() {
            if (ended || pending) return;
            if (needsFinish) { await finish(); return; }
            if (!audio.paused) {
                if (pauseAllowed) audio.pause();
                return;
            }
            if (token) {
                if (!audio.error) {
                    if (Date.now()-sourceAt >= 90000) load(lastTime);
                    await startPlayback();
                }
                else render("Không tải được audio. Hãy thử tải lại trong cùng lượt.");
                return;
            }
            pending = true;
            render();
            try {
                if (!receipt && !request) receipt = await post("status");
                if (receipt?.state === "EXHAUSTED" || receipt?.state === "INTERRUPTED") return;
                request ??= {operation:receipt?.state === "RESUMABLE" ? "recover" : "open",
                    request:requestId(),reference:receipt?.reference || ""};
                const result = await post(request.operation,{request:request.request,reference:request.reference});
                if (ended || !container.isConnected) return;
                receipt = result;
                initialized = true;
                request = null;
                if (result.state === "STALE") {
                    receipt = null;
                    receipt = await post("status");
                }
                if (result.state !== "GRANTED") return;
                token = result.token;
                mediaRetried = false;
                retry.hidden = true;
                lastSaved = result.resumeMs / 1000;
                load(lastSaved);
            } catch {
                pending = false;
                render("Chưa xác nhận được quyền phát. Nhấn Phát để kiểm tra lại cùng yêu cầu.");
                return;
            } finally {
                if (pending) {
                    pending = false;
                    render();
                }
            }
            if (token) await startPlayback();
        }

        function stopMedia() {
            audio.pause();
            audio.removeAttribute("src");
            audio.load();
            changingSource = false;
            retry.hidden = true;
            progress.value = 0;
            timer.textContent = "0:00 / —";
        }

        async function finish() {
            if (!token || pending || ended) return;
            needsFinish = true;
            pending = true;
            const position = Math.round(1000 * Math.max(audio.currentTime,lastTime));
            stopMedia();
            render();
            try {
                receipt = await post("finish",{token,progress:position});
                if (receipt.state === "STALE") receipt = await post("status");
                token = needsFinish = null;
            } catch {
                pending = false;
                render("Chưa xác nhận kết thúc đoạn nghe. Hãy thử lại trước khi yêu cầu lượt mới.");
                return;
            } finally {
                if (pending) {
                    pending = false;
                    render();
                }
            }
        }

        async function discard() {
            if (ended || pending || token || !receipt?.reference) return;
            pending = true;
            render();
            let message;
            try {
                receipt = await post("abandon",{reference:receipt.reference});
                if (receipt.state === "STALE") receipt = await post("status");
                request = null;
            } catch { message = "Chưa đóng được phiên nghe. Hãy kiểm tra kết nối và thử lại."; }
            finally { pending = false; render(message); }
        }

        function failedMedia() {
            if (!token || ended || needsFinish) return;
            changingSource = false;
            retry.hidden = mediaRetried;
            render(mediaRetried ? "Audio vẫn chưa tải được. Lượt này đã được cấp. Bạn có thể thử khôi phục khi mở lại trang."
                : "Không tải được audio. Bạn có thể thử tải lại một lần trong cùng lượt nghe.");
        }

        play.addEventListener("click",handlePlay);
        abandon.addEventListener("click",() => token ? finish() : discard());
        retry.addEventListener("click",() => {
            if (mediaRetried || !token || ended) return;
            mediaRetried = true;
            retry.hidden = true;
            load(lastTime);
            startPlayback();
        });
        audio.addEventListener("loadedmetadata",() => {
            if (!token || !changingSource) return;
            if (replayPoint && Number.isFinite(audio.duration)) audio.currentTime = Math.min(replayPoint,audio.duration);
            changingSource = false;
            if (Number.isFinite(audio.duration)) timer.textContent = format(audio.currentTime) + " / " + format(audio.duration);
            render();
        });
        audio.addEventListener("ratechange",() => {
            if (!speed && audio.playbackRate !== 1) audio.playbackRate = 1;
        });
        speed?.addEventListener("change",() => { audio.playbackRate = Number(speed.value); });
        progress.addEventListener("input",() => {
            if (!seekAllowed || !token || !Number.isFinite(audio.duration)) return;
            const position = Number(progress.value);
            if (Date.now()-sourceAt < 90000) audio.currentTime = position;
            else {
                const playing = !audio.paused;
                load(position);
                if (playing) startPlayback();
            }
        });
        audio.addEventListener("seeking",() => {
            if (!seekAllowed && !changingSource && Math.abs(audio.currentTime-lastTime) > 0.65) audio.currentTime = lastTime;
        });
        audio.addEventListener("timeupdate",() => {
            if (ended || !token || needsFinish || audio.seeking || changingSource) return;
            lastTime = audio.currentTime;
            if (Number.isFinite(audio.duration)) {
                progress.max = audio.duration;
                progress.value = lastTime;
                timer.textContent = `${format(lastTime)} / ${format(audio.duration)}`;
            }
            if (lastTime < lastSaved + 5) return;
            lastSaved = lastTime;
            const savedToken = token;
            post("progress",{token,progress:Math.round(lastTime*1000)}).catch(() => {
                if (savedToken === token) lastSaved = Math.max(0,lastTime-5);
            });
        });
        audio.addEventListener("waiting",() => { if (token && !audio.paused) status.textContent = "Đang tải đoạn nghe…"; });
        audio.addEventListener("playing",() => render());
        audio.addEventListener("play",() => {
            if (!token || ended) { audio.pause(); return; }
            for (const other of players) if (other.audio !== audio) other.stopIfUnpausable();
            render();
        });
        audio.addEventListener("pause",() => render());
        audio.addEventListener("ended",finish);
        audio.addEventListener("error",failedMedia);
        render();
        return {container,audio,inspect,stopMedia,stopIfUnpausable(){
            if (!pauseAllowed && token && !needsFinish && audio.currentTime > 0) finish();
        }};
    }

    document.querySelectorAll("[data-managed-audio]").forEach(container => players.push(makePlayer(container)));
    const visible = new IntersectionObserver(entries => {
        for (const entry of entries) if (entry.isIntersecting) players.find(player => player.container === entry.target)?.inspect();
    });
    for (const player of players) visible.observe(player.container);
    window.addEventListener("attempt:audio-changed",()=>{
        if(ended)return;
        visible.disconnect();
        for(const old of players.splice(0))old.stopMedia();
        for(const container of layout.querySelectorAll("[data-managed-audio]")){
            players.push(makePlayer(container));
            visible.observe(container);
        }
    });
    if ("mediaSession" in navigator && players.length) {
        const policy = players[0].container.dataset;
        const unavailable = ["seekbackward","seekforward","seekto"].filter(() => policy.seek !== "true");
        if (policy.pause !== "true") unavailable.push("pause");
        for (const action of unavailable) {
            try { navigator.mediaSession.setActionHandler(action,() => {}); } catch {}
        }
        window.addEventListener("attempt:contact-ended",() => {
            for (const action of unavailable) {
                try { navigator.mediaSession.setActionHandler(action,null); } catch {}
            }
        },{once:true});
    }
    function stop(){
        if (ended) return;
        ended = true;
        visible.disconnect();
        for (const player of players) player.stopMedia();
    }
    for (const signal of ["attempt:terminal","attempt:leaving","attempt:contact-ended","pagehide"])
        window.addEventListener(signal,stop);
})();
