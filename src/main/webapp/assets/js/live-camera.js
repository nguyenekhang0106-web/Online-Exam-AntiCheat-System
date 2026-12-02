const student = document.querySelector("[data-live-student]");
const viewer = document.querySelector("#live-view");
const panel = student?.closest("[data-webcam]");
const preview = panel?.querySelector("video");

function validateSdp(sdp, type) {
    const media = sdp.split(/^m=/m).slice(1);
    if (media.length !== 1 || !media[0].startsWith("video ") ||
        !media[0].includes(type === "offer" ? "a=recvonly" : "a=sendonly")) {
        throw Error("video only");
    }
}

function buildLiveUrl(endpoint, side, exam, attempt) {
    const url = new URL(endpoint + "/" + side + "/" + exam + "/" + attempt, location.href);
    url.protocol = location.protocol === "https:" ? "wss:" : "ws:";
    return url;
}

if (student) {
    let active = null;
    let retry = null;
    let available = false;

    function stopStudent(session = active, reconnect = false) {
        if (!session || active !== session) return;
        active = null;
        clearInterval(session.timer);
        clearTimeout(session.negotiation);
        session.pc?.close();
        session.clone?.stop();
        session.ws.close();
        student.textContent = "";
        if (reconnect && available) retry = setTimeout(listen, 2500);
    }

    function startStudent(endpoint, attempt) {
        clearTimeout(retry);
        stopStudent();
        const url=buildLiveUrl(endpoint, "STUDENT", 0, attempt);
        if(window.examClient)url.searchParams.set("view",window.examClient.view);
        const ws = new WebSocket(url);
        const session = active = {ws, ice: [], candidates: [], last: performance.now()};

        function send(type, value) {
            if (active !== session || ws.readyState !== WebSocket.OPEN) throw Error("closed");
            ws.send(value === undefined ? type : type + " " + JSON.stringify(value));
        }

        function createPeer() {
            const pc = session.pc = new RTCPeerConnection({iceServers: session.ice});
            session.negotiation = setTimeout(() => stopStudent(session, true), 20000);
            pc.onicecandidate = ({candidate}) => {
                if (candidate?.candidate && active === session) send("ICE", candidate.toJSON());
            };
            pc.onconnectionstatechange = () => {
                if (pc.connectionState === "connected") clearTimeout(session.negotiation);
                if (["failed", "closed"].includes(pc.connectionState)) stopStudent(session, true);
                if (pc.connectionState === "disconnected") {
                    clearTimeout(session.negotiation);
                    session.negotiation = setTimeout(() => stopStudent(session, true), 8000);
                }
            };
            return pc;
        }

        async function applyRemote(pc, type, sdp) {
            validateSdp(sdp, type);
            await pc.setRemoteDescription({type, sdp});
            for (const ice of session.candidates.splice(0)) await pc.addIceCandidate(ice);
        }

        async function receive(data) {
            if (active !== session) return;
            const space = data.indexOf(" ");
            const type = space < 0 ? data : data.slice(0, space);
            const value = space < 0 ? null : JSON.parse(data.slice(space + 1));
            if (type === "CONFIG") session.ice = value;
            else if (type === "PONG") session.last = performance.now();
            else if (type === "OFFER" && available) {
                const source = preview.srcObject?.getVideoTracks()[0];
                if (!source || source.readyState !== "live") throw Error("camera unavailable");
                const pc = createPeer();
                await applyRemote(pc, "offer", value);
                if (active !== session) return;
                const clone = session.clone = source.clone();
                await clone.applyConstraints({width: {ideal: 320}, height: {ideal: 240}, frameRate: {ideal: 8, max: 10}});
                if (active !== session) return;
                const transceiver = pc.getTransceivers()[0];
                transceiver.direction = "sendonly";
                await transceiver.sender.replaceTrack(clone);
                await pc.setLocalDescription(await pc.createAnswer());
                const params = transceiver.sender.getParameters();
                params.encodings[0].maxBitrate = 240000;
                params.encodings[0].maxFramerate = 10;
                await transceiver.sender.setParameters(params);
                student.textContent = "Giảng viên đang quan sát camera của bạn.";
                send("ANSWER", pc.localDescription.sdp);
            } else if (type === "ICE") {
                if (session.pc?.remoteDescription) await session.pc.addIceCandidate(value);
                else if (session.candidates.length < 48) session.candidates.push(value);
                else throw Error("too many candidates");
            } else throw Error("unexpected signal");
        }

        let sequence = Promise.resolve();
        ws.onmessage = event => {
            sequence = sequence.then(() => receive(event.data)).catch(() => stopStudent(session, true));
        };
        ws.onclose = ws.onerror = () => stopStudent(session, true);
        session.timer = setInterval(() => {
            if (performance.now() - session.last > 15000) stopStudent(session, true);
            else if (ws.readyState === WebSocket.OPEN) send("PING");
        }, 5000);
    }

    function listen() {
        if (available && !active) startStudent(student.dataset.endpoint, student.dataset.liveStudent);
    }

    const ready = () => { available = true; listen(); };
    panel.addEventListener("webcam:source", ready);
    panel.addEventListener("webcam:stopped", () => { available = false; clearTimeout(retry); stopStudent(); });
    if (preview.srcObject?.getVideoTracks().some(track => track.readyState === "live")) ready();
    window.addEventListener("pagehide", () => { available = false; clearTimeout(retry); stopStudent(); });
}

if (viewer) {
    const MAX_STREAMS = 4;
    const endpoint = viewer.dataset.endpoint;
    const sessions = new Map();
    const outcomes = new Map();
    const listeners = new Set();

    function notify(attemptId, reason) {
        for (const fn of listeners) {
            try { fn(attemptId, reason); } catch (_) { /* ignore listener errors */ }
        }
    }

    function releaseResources(session) {
        clearInterval(session.timer);
        clearTimeout(session.negotiation);
        if (session.pc) {
            session.pc.ontrack = null;
            session.pc.onicecandidate = null;
            session.pc.onconnectionstatechange = null;
            try { session.pc.close(); } catch (_) { /* ignore */ }
            session.pc = null;
        }
        session.stream = null;
        if (session.ws) {
            session.ws.onmessage = null;
            session.ws.onclose = null;
            session.ws.onerror = null;
            try {
                if (session.ws.readyState === WebSocket.OPEN || session.ws.readyState === WebSocket.CONNECTING) {
                    session.ws.close(1000, "Viewer stopped");
                }
            } catch (_) { /* ignore */ }
        }
    }

    function finalizeUnexpected(session, trigger, closeReason = "") {
        if (sessions.get(session.attempt) !== session) return;
        sessions.delete(session.attempt);
        releaseResources(session);

        if (session.established) {
            outcomes.set(session.attempt, {
                state: "disconnected",
                message: "Mất kết nối luồng camera trực tiếp."
            });
        } else if (closeReason === "QUOTA_EXCEEDED") {
            outcomes.set(session.attempt, {
                state: "error",
                message: "Đã đạt giới hạn tối đa 4 camera đang xem đồng thời."
            });
        } else if (closeReason === "STREAM_BUSY") {
            outcomes.set(session.attempt, {
                state: "error",
                message: "Camera sinh viên này đang được mở ở phiên khác."
            });
        } else if (closeReason === "CAMERA_UNAVAILABLE" || closeReason === "UNAUTHORIZED"
                || (!session.receivedStart && !session.signalFailed)) {
            outcomes.set(session.attempt, {
                state: "unavailable",
                message: "Camera sinh viên hiện không khả dụng hoặc chưa bật."
            });
        } else {
            outcomes.set(session.attempt, {
                state: "error",
                message: "Không thể thiết lập kết nối video trực tiếp."
            });
        }
        notify(session.attempt, trigger);
    }

    function watch({exam, attempt, name}) {
        const examId = Number(exam);
        const attemptId = Number(attempt);
        if (!Number.isSafeInteger(examId) || examId < 1 || !Number.isSafeInteger(attemptId) || attemptId < 1) {
            return false;
        }
        if (sessions.has(attemptId)) return true;
        if (sessions.size >= MAX_STREAMS) {
            outcomes.set(attemptId, {
                state: "error",
                message: "Đã đạt giới hạn tối đa 4 camera đang xem đồng thời."
            });
            notify(attemptId, "quota-client");
            return false;
        }

        outcomes.delete(attemptId);
        const ws = new WebSocket(buildLiveUrl(endpoint, "TEACHER", examId, attemptId));
        const session = {
            exam: examId,
            attempt: attemptId,
            name: name || "",
            state: "connecting",
            established: false,
            receivedStart: false,
            signalFailed: false,
            ws,
            pc: null,
            stream: null,
            ice: [],
            candidates: [],
            last: performance.now(),
            timer: null,
            negotiation: null
        };
        sessions.set(attemptId, session);
        notify(attemptId, "connecting");

        function send(type, value) {
            if (sessions.get(attemptId) !== session || ws.readyState !== WebSocket.OPEN) throw Error("closed");
            ws.send(value === undefined ? type : type + " " + JSON.stringify(value));
        }

        function createPeer() {
            const pc = session.pc = new RTCPeerConnection({iceServers: session.ice});
            session.negotiation = setTimeout(() => finalizeUnexpected(session, "negotiation-timeout", "TIMEOUT"), 20000);
            pc.onicecandidate = ({candidate}) => {
                if (candidate?.candidate && sessions.get(attemptId) === session && ws.readyState === WebSocket.OPEN) {
                    try { send("ICE", candidate.toJSON()); } catch (_) { /* ignore */ }
                }
            };
            pc.onconnectionstatechange = () => {
                if (sessions.get(attemptId) !== session) return;
                if (pc.connectionState === "connected") {
                    clearTimeout(session.negotiation);
                } else if (pc.connectionState === "failed" || pc.connectionState === "closed") {
                    finalizeUnexpected(session, "rtc-" + pc.connectionState, "RTC_FAILED");
                } else if (pc.connectionState === "disconnected") {
                    clearTimeout(session.negotiation);
                    session.negotiation = setTimeout(() => finalizeUnexpected(session, "rtc-disconnected", "RTC_DISCONNECTED"), 8000);
                }
            };
            return pc;
        }

        async function applyRemote(pc, type, sdp) {
            validateSdp(sdp, type);
            await pc.setRemoteDescription({type, sdp});
            for (const ice of session.candidates.splice(0)) await pc.addIceCandidate(ice);
        }

        async function receive(data) {
            if (sessions.get(attemptId) !== session) return;
            const space = data.indexOf(" ");
            const type = space < 0 ? data : data.slice(0, space);
            const value = space < 0 ? null : JSON.parse(data.slice(space + 1));
            if (type === "CONFIG") {
                session.ice = Array.isArray(value) ? value : [];
            } else if (type === "PONG") {
                session.last = performance.now();
            } else if (type === "START") {
                session.receivedStart = true;
                const pc = createPeer();
                pc.ontrack = ({track}) => {
                    if (sessions.get(attemptId) !== session || track.kind !== "video") return;
                    const stream = new MediaStream([track]);
                    if (stream.getAudioTracks().length > 0) {
                        stream.getAudioTracks().forEach(t => t.stop());
                    }
                    session.stream = stream;
                    session.established = true;
                    session.state = "watching";
                    clearTimeout(session.negotiation);
                    track.addEventListener("ended", () => {
                        if (sessions.get(attemptId) === session) {
                            finalizeUnexpected(session, "track-ended", "TRACK_ENDED");
                        }
                    }, {once: true});
                    notify(attemptId, "watching");
                };
                pc.addTransceiver("video", {direction: "recvonly"});
                await pc.setLocalDescription(await pc.createOffer());
                send("OFFER", pc.localDescription.sdp);
            } else if (type === "ANSWER" && session.pc) {
                await applyRemote(session.pc, "answer", value);
            } else if (type === "ICE") {
                if (session.pc?.remoteDescription) await session.pc.addIceCandidate(value);
                else if (session.candidates.length < 48) session.candidates.push(value);
                else throw Error("too many candidates");
            } else {
                throw Error("unexpected signal");
            }
        }

        let sequence = Promise.resolve();
        ws.onmessage = event => {
            sequence = sequence.then(() => receive(event.data)).catch(() => {
                session.signalFailed = true;
                finalizeUnexpected(session, "signal-error", "SIGNAL_ERROR");
            });
        };
        ws.onerror = () => {};
        ws.onclose = event => finalizeUnexpected(session, "ws-close", event?.reason || "");
        session.timer = setInterval(() => {
            if (sessions.get(attemptId) !== session) return;
            if (performance.now() - session.last > 15000) {
                finalizeUnexpected(session, "keepalive-timeout", "KEEPALIVE_TIMEOUT");
            } else if (ws.readyState === WebSocket.OPEN) {
                try { send("PING"); } catch (_) { finalizeUnexpected(session, "ping-error", "PING_ERROR"); }
            }
        }, 5000);
        return true;
    }

    function stop(attempt, reason = "user-stop") {
        const attemptId = Number(attempt);
        const session = sessions.get(attemptId);
        if (!session) {
            if (reason === "user-stop") outcomes.delete(attemptId);
            return false;
        }
        sessions.delete(attemptId);
        releaseResources(session);
        if (reason === "unavailable") {
            outcomes.set(attemptId, {
                state: "unavailable",
                message: "Camera không còn khả dụng."
            });
        } else {
            outcomes.delete(attemptId);
        }
        notify(attemptId, reason);
        return true;
    }

    function stopAll(reason = "stop-all") {
        const hadAny = sessions.size > 0 || outcomes.size > 0;
        for (const session of [...sessions.values()]) {
            sessions.delete(session.attempt);
            releaseResources(session);
        }
        if (reason === "change-exam" || reason === "leave-tab" || reason === "auth-revoked" || reason === "page-change") {
            outcomes.clear();
        }
        if (hadAny) notify(0, reason);
    }

    window.liveCamera = {
        maxStreams: MAX_STREAMS,
        count: () => sessions.size,
        activeIds: () => [...sessions.keys()],
        getSession: attempt => sessions.get(Number(attempt)) || null,
        getOutcome: attempt => outcomes.get(Number(attempt)) || null,
        clearOutcome: attempt => { outcomes.delete(Number(attempt)); },
        clearAllOutcomes: () => { outcomes.clear(); },
        onChange: fn => { listeners.add(fn); return () => listeners.delete(fn); },
        watch,
        stop,
        stopAll
    };

    window.addEventListener("pagehide", () => stopAll("pagehide"));
}
