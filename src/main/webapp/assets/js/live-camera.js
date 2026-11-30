const student = document.querySelector("[data-live-student]");
const viewer = document.querySelector("#live-view");
const panel = student?.closest("[data-webcam]");
const preview = panel?.querySelector("video");
let active, retry;
let available = false;

function stop(session = active, reconnect = false) {
    if (!session || active !== session) return;
    active = null;
    clearInterval(session.timer);
    clearTimeout(session.negotiation);
    session.pc?.close();
    session.clone?.stop();
    session.ws.close();
    if (student) {
        student.textContent = "";
        if (reconnect && available) retry = setTimeout(listen, 2500);
    } else {
        viewer.querySelector("video").srcObject = null;
        viewer.querySelector("[role=status]").textContent = "Đã kết thúc hoặc camera chưa sẵn sàng.";
    }
}
function start(endpoint, side, exam, attempt, label) {
    clearTimeout(retry);
    stop();
    const url = new URL(endpoint + "/" + side + "/" + exam + "/" + attempt, location.href);
    url.protocol = location.protocol === "https:" ? "wss:" : "ws:";
    const ws = new WebSocket(url);
    const session = active = {ws, ice:[], candidates:[], last:performance.now()};
    function send(type, value) {
        if (active !== session || ws.readyState !== WebSocket.OPEN) throw Error("closed");
        ws.send(value === undefined ? type : type + " " + JSON.stringify(value));
    }
    function peer() {
        const pc = session.pc = new RTCPeerConnection({iceServers:session.ice});
        session.negotiation = setTimeout(() => stop(session,true), 20000);
        pc.onicecandidate = ({candidate}) => {
            if (candidate?.candidate && active === session) send("ICE",candidate.toJSON());
        };
        pc.onconnectionstatechange = () => {
            if (pc.connectionState === "connected") clearTimeout(session.negotiation);
            if (["failed","closed"].includes(pc.connectionState)) stop(session,true);
            if (pc.connectionState === "disconnected") {
                clearTimeout(session.negotiation);
                session.negotiation = setTimeout(() => stop(session,true), 8000);
            }
        };
        return pc;
    }
    async function remote(pc, type, sdp) {
        const media = sdp.split(/^m=/m).slice(1);
        if (media.length !== 1 || !media[0].startsWith("video ") ||
            !media[0].includes(type === "offer" ? "a=recvonly" : "a=sendonly")) throw Error("video only");
        await pc.setRemoteDescription({type,sdp});
        for (const ice of session.candidates.splice(0)) await pc.addIceCandidate(ice);
    }
    async function receive(data) {
        if (active !== session) return;
        const space = data.indexOf(" ");
        const type = space < 0 ? data : data.slice(0,space);
        const value = space < 0 ? null : JSON.parse(data.slice(space+1));
        if (type === "CONFIG") session.ice = value;
        else if (type === "PONG") session.last = performance.now();
        else if (type === "START" && !student) {
            const pc = peer();
            pc.ontrack = ({track}) => {
                if (active !== session || track.kind !== "video") return;
                viewer.querySelector("video").srcObject = new MediaStream([track]);
                viewer.querySelector("[role=status]").textContent = "Đang xem " + label;
            };
            pc.addTransceiver("video",{direction:"recvonly"});
            await pc.setLocalDescription(await pc.createOffer());
            send("OFFER",pc.localDescription.sdp);
        } else if (type === "OFFER" && student && available) {
            const source = preview.srcObject?.getVideoTracks()[0];
            if (!source || source.readyState !== "live") throw Error("camera unavailable");
            const pc = peer();
            await remote(pc,"offer",value);
            if (active !== session) return;
            const clone = session.clone = source.clone();
            await clone.applyConstraints({width:{ideal:320},height:{ideal:240},frameRate:{ideal:8,max:10}});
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
            send("ANSWER",pc.localDescription.sdp);
        } else if (type === "ANSWER" && !student) await remote(session.pc,"answer",value);
        else if (type === "ICE") {
            if (session.pc?.remoteDescription) await session.pc.addIceCandidate(value);
            else if (session.candidates.length < 48) session.candidates.push(value);
            else throw Error("too many candidates");
        } else throw Error("unexpected signal");
    }
    let sequence = Promise.resolve();
    ws.onmessage = event => {
        sequence = sequence.then(() => receive(event.data)).catch(() => stop(session,true));
    };
    ws.onclose = ws.onerror = () => stop(session,true);
    session.timer = setInterval(() => {
        if (performance.now()-session.last > 15000) stop(session,true);
        else if (ws.readyState === WebSocket.OPEN) send("PING");
    }, 5000);
}
function listen() {
    if (available && !active) start(student.dataset.endpoint,"STUDENT",0,student.dataset.liveStudent);
}
if (student) {
    const ready = () => { available = true; listen(); };
    panel.addEventListener("webcam:ready",ready);
    panel.addEventListener("webcam:stopped",() => { available = false; clearTimeout(retry); stop(); });
    if (preview.srcObject && preview.readyState >= 2) ready();
}
if (viewer) {
    const hide = () => { stop(); viewer.hidden = true; };
    viewer.querySelector("button").addEventListener("click",hide);
    document.querySelector("#exam-choice").addEventListener("change",hide);
    window.addEventListener("live:watch",({detail}) => {
        start(viewer.dataset.endpoint,"TEACHER",detail.exam,detail.attempt,detail.name);
        viewer.hidden = false;
        viewer.querySelector("[role=status]").textContent = "Đang kết nối với " + detail.name;
    });
}
window.addEventListener("pagehide",() => { available = false; clearTimeout(retry); stop(); });
