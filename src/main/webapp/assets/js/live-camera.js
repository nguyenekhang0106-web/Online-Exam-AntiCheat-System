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

// Keep only media counters and candidate types. Addresses, credentials and SDP stay in the peer.
async function mediaStats(pc, direction) {
    const report = await pc.getStats();
    const rows = [...report.values()];
    const rtp = rows.find(r => r.type === direction && (r.kind || r.mediaType) === "video");
    const transport = report.get(rtp?.transportId) || rows.find(r => r.type === "transport" && r.selectedCandidatePairId);
    const pair = report.get(transport?.selectedCandidatePairId) ||
        rows.find(r => r.type === "candidate-pair" && r.nominated && r.state === "succeeded");
    const stats = {
        signaling: pc.signalingState, gathering: pc.iceGatheringState,
        ice: pc.iceConnectionState, connection: pc.connectionState,
        local: report.get(pair?.localCandidateId)?.candidateType,
        remote: report.get(pair?.remoteCandidateId)?.candidateType,
        rtt: pair?.currentRoundTripTime, codec: report.get(rtp?.codecId)?.mimeType
    };
    for (const key of ["packetsSent", "bytesSent", "framesEncoded", "packetsReceived",
        "bytesReceived", "framesReceived", "framesDecoded", "framesPerSecond", "packetsLost"]) {
        if (rtp?.[key] !== undefined) stats[key] = rtp[key];
    }
    return stats;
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
        delete student.dataset.liveStats;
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
                if (session.pc || !source.enabled || source.muted) throw Error("camera unavailable");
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
            else if (ws.readyState === WebSocket.OPEN) {
                send("PING");
                if (session.pc && !session.sampling) {
                    session.sampling = true;
                    mediaStats(session.pc, "outbound-rtp").then(stats => {
                        if (active === session) student.dataset.liveStats = JSON.stringify({...stats,
                            track: session.clone?.readyState, enabled: session.clone?.enabled, muted: session.clone?.muted});
                    }).catch(() => {}).finally(() => { session.sampling = false; });
                }
            }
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
        clearInterval(session.monitor);
        if (session.video) {
            session.video.cancelVideoFrameCallback?.(session.frameCallback);
            session.video.pause();
            session.video.srcObject = null;
            session.video = null;
        }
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

        if (session.failureMessage) {
            outcomes.set(session.attempt, {state: session.established ? "disconnected" : "error",
                message: session.failureMessage, diagnostics: session.stats});
        } else if (session.established) {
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

    function mediaFailure(session) {
        const stats = session.stats || {};
        if (!session.pc?.remoteDescription) return "Chưa hoàn tất trao đổi tín hiệu camera.";
        if (!["connected", "completed"].includes(session.pc.iceConnectionState))
            return "Không thể thiết lập đường truyền ICE giữa hai thiết bị.";
        if (!stats.packetsReceived) return "Đã kết nối nhưng chưa nhận được gói video.";
        if (!stats.framesDecoded) return "Đã nhận dữ liệu nhưng chưa giải mã được video.";
        return "Khung hình video đã ngừng cập nhật trên màn hình.";
    }

    function attachVideo(session, video) {
        if (sessions.get(session.attempt) !== session || session.video === video) return;
        session.video = video;
        video.srcObject = session.stream;
        const onFrame = (_, frame) => {
            if (session.video !== video) return;
            session.presented = frame.presentedFrames;
            session.frameCallback = video.requestVideoFrameCallback(onFrame);
        };
        if (video.requestVideoFrameCallback) session.frameCallback = video.requestVideoFrameCallback(onFrame);
        video.play().catch(() => {
            if (session.video !== video) return;
            session.failureMessage = "Trình duyệt chưa phát được video. Hãy thử kết nối lại.";
            finalizeUnexpected(session, "play-error");
        });
    }

    async function checkVideo(session) {
        if (sessions.get(session.attempt) !== session) return;
        const now = performance.now();
        const video = session.video;
        // Browsers may stop composing offscreen or collapsed videos while RTP continues.
        const rect = video?.getBoundingClientRect();
        const visible = !document.hidden && rect?.height > 0 && rect.bottom > 0 && rect.top < innerHeight;
        if (session.established && !visible) session.lastRender = now;
        if ((!session.established && now - session.started > 20000) ||
            (session.established && (now - session.lastDecode > 15000 || now - session.lastRender > 15000))) {
            session.failureMessage = mediaFailure(session);
            finalizeUnexpected(session, "media-timeout");
            return;
        }
        if (!session.pc || session.sampling) return;
        session.sampling = true;
        try {
            const stats = await mediaStats(session.pc, "inbound-rtp");
            if (sessions.get(session.attempt) !== session) return;
            const decoded = stats.framesDecoded || 0;
            const rendered = video?.requestVideoFrameCallback ? session.presented || 0 :
                Math.max(0, (video?.getVideoPlaybackQuality?.().totalVideoFrames || 0) -
                    (video?.getVideoPlaybackQuality?.().droppedVideoFrames || 0));
            const track = session.stream?.getVideoTracks()[0];
            session.stats = {...stats, rendered, width: video?.videoWidth, height: video?.videoHeight,
                track: track?.readyState, muted: track?.muted, enabled: track?.enabled};
            if (decoded > session.decoded) session.lastDecode = now;
            session.decoded = decoded;
            if (rendered > session.rendered && video?.videoWidth && video.videoHeight && !video.paused &&
                video.readyState >= 2 && track?.readyState === "live" && track.enabled && !track.muted) {
                session.lastRender = now;
            }
            session.rendered = rendered;
            if (session.state !== "watching" && decoded > 0 && session.lastRender &&
                now - session.lastRender < 3000 && now - session.lastDecode < 3000 &&
                ["connected","completed"].includes(stats.ice)) {
                session.established = true;
                session.state = "watching";
                notify(session.attempt, "watching");
            } else if (session.state === "watching" && (now - session.lastDecode > 4000 ||
                       (visible && now - session.lastRender > 4000) || stats.ice === "disconnected")) {
                session.state = "waiting";
                notify(session.attempt, "media-stalled");
            }
        } catch (_) { /* The independent media deadline also covers unavailable stats. */ }
        finally { session.sampling = false; }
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
            started: performance.now(), decoded: 0, rendered: 0, lastDecode: 0, lastRender: 0,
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
        session.monitor = setInterval(() => checkVideo(session), 750);
        notify(attemptId, "connecting");

        function send(type, value) {
            if (sessions.get(attemptId) !== session || ws.readyState !== WebSocket.OPEN) throw Error("closed");
            ws.send(value === undefined ? type : type + " " + JSON.stringify(value));
        }

        function createPeer() {
            const pc = session.pc = new RTCPeerConnection({iceServers: session.ice});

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
                    session.failureMessage = mediaFailure(session);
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
                    session.state = "waiting";
                    track.addEventListener("ended", () => {
                        if (sessions.get(attemptId) === session) {
                            finalizeUnexpected(session, "track-ended", "TRACK_ENDED");
                        }
                    }, {once: true});
                    notify(attemptId, "track-received");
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
        attachVideo,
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
