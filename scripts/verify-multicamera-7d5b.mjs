import {spawn, execFileSync} from "node:child_process";
import {once} from "node:events";
import {access, mkdir, mkdtemp, readFile, rename, writeFile} from "node:fs/promises";
import {join} from "node:path";
import {setTimeout as pause} from "node:timers/promises";

let raw = "";
for await (const chunk of process.stdin) raw += chunk;
const fixture = JSON.parse(raw);
const {base, examId, noLiveExamId, teacherCookie, students, screenshotDir} = fixture;
const validation = process.env.LIVE_CAMERA_VALIDATION === "1";
const lifecycleOnly = validation && process.env.LIVE_CAMERA_LIFECYCLE_RETRY === "1";

const origin = new URL(base);
if (origin.protocol !== "http:" || origin.hostname !== "127.0.0.1"
    || !/^jdbc:mysql:\/\/127\.0\.0\.1:13367\/role_test_[\da-f]{32}$/.test(process.env.DB_URL || "")) {
    throw Error("Scratch fixture required");
}
origin.protocol = "https:";
origin.port = "18445";
const appPath = origin.pathname.replace(/\/$/, "");
const faceFixture = (await readFile("scripts/fixtures/astronaut.png")).toString("base64");

await mkdir(screenshotDir, {recursive: true});
const profile = await mkdtemp(join(process.cwd(), "target", "mc7d5b-edge-"));
const edge = spawn(join(process.env["ProgramFiles(x86)"], "Microsoft", "Edge", "Application", "msedge.exe"), [
    "--headless",
    "--ignore-certificate-errors",
    "--disable-background-timer-throttling", "--disable-renderer-backgrounding", "--disable-backgrounding-occluded-windows",
    "--use-fake-device-for-media-stream",
    "--use-fake-ui-for-media-stream",
    "--enable-unsafe-swiftshader",
    "--disable-extensions",
    "--no-first-run",
    "--remote-debugging-port=0",
    "--remote-debugging-address=127.0.0.1",
    "--user-data-dir=" + profile,
    "about:blank"
], {stdio: "ignore", windowsHide: true});

async function until(fn, label, checks = 180, delayMs = 120) {
    let lastErr = null;
    for (let i = 0; i < checks; i++) {
        try {
            const val = await fn();
            if (val) return val;
        } catch (err) {
            lastErr = err;
        }
        await pause(delayMs);
    }
    throw Error("7D.5B browser check failed: " + label + (lastErr ? " (" + lastErr.message + ")" : ""));
}

let cdp;
try {
    const port = await until(async () => (await readFile(join(profile, "DevToolsActivePort"), "utf8")).split(/\r?\n/)[0], "Edge startup");
    const versionInfo = await (await fetch("http://127.0.0.1:" + port + "/json/version")).json();
    cdp = new WebSocket(versionInfo.webSocketDebuggerUrl);
    await once(cdp, "open");

    let seq = 0;
    const pending = new Map();
    cdp.addEventListener("message", ev => {
        const msg = JSON.parse(ev.data);
        if (msg.id && pending.has(msg.id)) {
            const {resolve, reject, timer} = pending.get(msg.id);
            clearTimeout(timer);
            pending.delete(msg.id);
            if (msg.error) reject(Error(msg.error.message || JSON.stringify(msg.error)));
            else resolve(msg.result);
        }
    });

    function send(method, params = {}, sessionId = undefined) {
        const id = ++seq;
        return new Promise((resolve, reject) => {
            const timer = setTimeout(() => {
                pending.delete(id);
                reject(Error("CDP timeout: " + method));
            }, 25000);
            pending.set(id, {resolve, reject, timer});
            const payload = sessionId ? {id, sessionId, method, params} : {id, method, params};
            cdp.send(JSON.stringify(payload));
        });
    }

    async function createIsolatedTab(cookie, trackWebRtc = false) {
        const {browserContextId} = await send("Target.createBrowserContext");
        await send("Browser.setPermission", {
            permission: {name: "camera"},
            setting: "granted",
            origin: origin.origin,
            browserContextId
        });
        const {targetId} = await send("Target.createTarget", {url: "about:blank", browserContextId});
        const {sessionId} = await send("Target.attachToTarget", {targetId, flatten: true});
        await send("Page.enable", {}, sessionId);
        await send("Network.enable", {}, sessionId);
        await send("Runtime.enable", {}, sessionId);
        if(cookie)await send("Network.setCookie", {
            name: "JSESSIONID",
            value: cookie,
            url: origin.href,
            path: appPath,
            httpOnly: true
        }, sessionId);
        if (trackWebRtc) {
            await send("Page.addScriptToEvaluateOnNewDocument", {
                source: `
                    if (location.pathname.includes("/student/attempts")) {
                        navigator.mediaDevices.getUserMedia = async ({video, audio}) => {
                            if (!video || audio) throw Error("video-only fixture");
                            const face=new Image();
                            face.src="data:image/png;base64,"+${JSON.stringify(faceFixture)};
                            await face.decode();
                            const canvas=document.createElement("canvas"); canvas.width=320;canvas.height=240;
                            const ctx=canvas.getContext("2d"); let tick=0;
                            const draw=()=>{ctx.fillStyle="#486879";ctx.fillRect(0,0,320,240);
                                ctx.drawImage(face,145,30,164,164,0,0,224,224);
                                ctx.fillStyle="#eee";ctx.fillRect(236+(tick+=4)%72,195,12,12)};
                            draw();setInterval(draw,100);return canvas.captureStream(10);
                        };
                    }
                    window.__peers = [];
                    window.__liveSockets = [];
                    const NativePC = window.RTCPeerConnection;
                    window.RTCPeerConnection = class extends NativePC {
                        constructor(...args) { super(...args); window.__peers.push(this); }
                    };
                    const NativeWS = window.WebSocket;
                    window.WebSocket = class extends NativeWS {
                        constructor(url, ...rest) {
                            super(url, ...rest);
                            if (String(url).includes("/ws/live/")) {
                                window.__liveSockets.push(this);
                                this.addEventListener("close",event=>{window.__quotaReason=event.reason;});
                                this.addEventListener("message",event=>{
                                    if(event.data==="PONG")this.fixtureReady=true;
                                });
                            }
                        }
                    };
                    window.__clones = [];
                    window.__aiResults = 0;
                    const NativeWorker = window.Worker;
                    window.Worker = class extends NativeWorker {
                        constructor(...args) {
                            super(...args);
                            if (new URL(args[0],location.href).pathname.endsWith("/face-worker.js"))
                                this.addEventListener("message",({data})=>{if(data.type==="count")window.__aiResults++;});
                        }
                    };
                    const cloneTrack = MediaStreamTrack.prototype.clone;
                    MediaStreamTrack.prototype.clone = function () {
                        const clone = cloneTrack.call(this);
                        window.__clones.push(clone);
                        return clone;
                    };
                `
            }, sessionId);
        }
        return {
            browserContextId,
            targetId,
            sessionId,
            call: (method, params = {}) => send(method, params, sessionId),
            eval: async expr => {
                const res = await send("Runtime.evaluate", {expression: expr, returnByValue: true, awaitPromise: true}, sessionId);
                if (res.exceptionDetails) {
                    throw Error("Eval error: " + (res.exceptionDetails.exception?.description || res.exceptionDetails.text));
                }
                return res.result.value;
            },
            goto: path => send("Page.navigate", {url: new URL(path, origin).href}, sessionId)
        };
    }

    // 1. Launch 5 live students in isolated browser contexts and start their cameras over HTTPS/WSS.
    const studentTabs = [];
    for (const st of students) {
        const tab = await createIsolatedTab(st.cookie, true);
        await tab.goto("student/attempts?action=take&id=" + st.attemptId);
        await until(() => tab.eval("document.readyState === 'complete' && !!document.querySelector('[data-camera-start]')"), "student paper " + st.code);
        await tab.call("Page.bringToFront");
        await tab.eval("document.querySelector('[data-camera-start]').click()");
        await until(() => tab.eval(`
            document.querySelector('[data-webcam] video')?.videoWidth > 0 &&
            window.__liveSockets.some(s => s.readyState === 1)
        `), "student live standby WSS " + st.code, 220);
        await until(() => tab.eval("!!document.querySelector('[data-face-state=NORMAL]') && window.__aiResults>0"),
            "single face confirmed by the real AI worker " + st.code);
        studentTabs.push({...st, tab});
    }
    console.log("PASS 7D.5B 5 students started cameras and standby WSS over HTTPS");

    // 2. Open Teacher Dashboard at 1280x900 and verify Tab 1 -> Tab 2 transition, counters, AI sort, search, filters, and pagination.
    const teacher = await createIsolatedTab(teacherCookie, true);
    await teacher.call("Emulation.setDeviceMetricsOverride", {width: 1280, height: 900, deviceScaleFactor: 1, mobile: false});
    await teacher.goto("teacher/proctoring/dashboard?examId=" + examId);
    await until(() => teacher.eval("document.querySelector('#rt-status')?.textContent === 'Real-time đang hoạt động'"), "teacher dashboard live");

    // Switch to Camera trực tiếp tab (default pageSize = 12 -> loads all 9 students)
    await teacher.eval("document.querySelector('#tab-btn-camera').click()");
    await until(() => teacher.eval(`
        !document.querySelector('#tab-camera').hidden &&
        document.querySelectorAll('#live-view .camera-card').length === 9
    `), "camera tab loaded 9 cards");

    // Verify ready camera count = 5 and active stream count = 0 / 4, and zero auto-opened peers!
    const initialHeader = await until(() => teacher.eval(`(() => {
        const ready = document.querySelector('#camera-ready-count')?.textContent?.trim();
        const active = document.querySelector('#camera-active-count')?.textContent?.trim();
        if (ready !== '5') return null;
        return {ready, active, peers: window.__peers.length};
    })()`), "readyCameraCount === 5");
    if (initialHeader.active !== "0 / 4" || initialHeader.peers !== 0) {
        throw Error("Expected 0/4 active streams and 0 peers initially, got " + JSON.stringify(initialHeader));
    }

    // The real worker sees one face. Only the two seeded students should have AI events here.
    const aiBefore = await teacher.eval(`(async () => {
        const r=await fetch(location.pathname+'/participants?examId='+${examId}+'&sort=ai&pageSize=12');
        if(!r.ok)throw Error('AI snapshot HTTP '+r.status);
        return (await r.json()).items.filter(row=>row.faceEventCount>0)
            .map(row=>[row.studentCode,row.faceEventCount]);
    })()`);
    if(JSON.stringify(aiBefore)!==JSON.stringify([["MC003",2],["MC005",1]])){
        throw Error("Unexpected AI inputs to camera sort: "+JSON.stringify(aiBefore));
    }
    const topTwoCodes = await teacher.eval(`
        [...document.querySelectorAll('#live-view .camera-card .camera-student-code')]
            .slice(0, 2).map(el => el.textContent)
    `);
    if (!topTwoCodes[0]?.includes("MC003") || !topTwoCodes[1]?.includes("MC005")) {
        throw Error("Expected AI prioritization MC003 then MC005, got " + JSON.stringify(topTwoCodes));
    }

    // Verify unavailable states for MC006 (interrupted), MC007 (disconnected), MC008 (submitted)
    const unavailCheck = await teacher.eval(`
        ['MC006', 'MC007', 'MC008'].every(code => {
            const card = [...document.querySelectorAll('#live-view .camera-card')]
                .find(c => c.textContent.includes(code));
            return card &&
                card.querySelector('.camera-viewer-badge')?.textContent === 'Camera không khả dụng' &&
                card.querySelector('.camera-card-actions button')?.disabled === true;
        })
    `);
    if (!unavailCheck) throw Error("Unavailable camera cards did not render disabled 'Camera không khả dụng' state");

    // Test Search (q=MC003) and Filter (camera=AI_ALERT, camera=READY)
    await teacher.eval(`(() => {
        const f = document.querySelector('#camera-filters');
        f.elements.q.value = 'MC003';
        f.requestSubmit();
    })()`);
    await until(() => teacher.eval("document.querySelectorAll('#live-view .camera-card').length === 1 && document.querySelector('#live-view').textContent.includes('MC003')"), "search MC003");

    await teacher.eval(`(() => {
        const f = document.querySelector('#camera-filters');
        f.elements.q.value = '';
        f.elements.camera.value = 'AI_ALERT';
        f.requestSubmit();
    })()`);
    await until(() => teacher.eval(`(() => {
        const cards=[...document.querySelectorAll('#live-view .camera-card .camera-student-code')];
        return cards.length===2 && cards[0].textContent.includes('MC003') && cards[1].textContent.includes('MC005');
    })()`), "filter AI_ALERT");

    await teacher.eval(`(() => {
        const f=document.querySelector('#camera-filters');
        f.elements.camera.value='READY';
        f.requestSubmit();
    })()`);
    await until(() => teacher.eval(`(() => {
        const codes=[...document.querySelectorAll('#live-view .camera-card .camera-student-code')]
            .map(el=>el.textContent.match(/MC\\d{3}/)?.[0]).sort();
        return codes.join(',')==='MC001,MC002,MC003,MC004,MC005';
    })()`), "filter READY returns exactly the five ready students");

    await teacher.eval("document.querySelector('#camera-reset').click()");
    await until(() => teacher.eval("document.querySelectorAll('#live-view .camera-card').length === 9"), "reset camera filters");

    // Set pageSize = 8 so Page 1 shows 8 cards and Page 2 shows 1 card for pagination test
    await teacher.eval(`(() => {
        const ps = document.querySelector('#camera-filters').elements.pageSize;
        ps.value = '8';
        ps.dispatchEvent(new Event('change', {bubbles: true}));
    })()`);
    await until(() => teacher.eval("document.querySelectorAll('#live-view .camera-card').length === 8"), "pageSize=8 shows 8 cards on page 1");
    console.log(validation
        ? "PASS 7D.5C counters (5 ready, 0/4 active), search and camera filters with live AI"
        : "PASS 7D.5B AI prioritization, counters (5 ready, 0/4 active), search and camera filters");

    // 3. Start 4 simultaneous real WebRTC video streams (MC003, MC005, MC001, MC002) and verify 5th (MC004) is rejected!
    const watchFour = [students[2], students[4], students[0], students[1]]; // MC003, MC005, MC001, MC002
    const fifthStudent = students[3]; // MC004

    async function resources() {
        const {processInfo} = await send("SystemInfo.getProcessInfo");
        const ids = processInfo.map(p => Number(p.id)).filter(Number.isInteger);
        const ram = execFileSync("powershell", ["-NoProfile","-Command",
            "(Get-Process -Id " + ids.join(",") + " -ErrorAction SilentlyContinue | Measure-Object PrivateMemorySize64 -Sum).Sum"],
            {encoding:"utf8",windowsHide:true});
        return {cpu:processInfo.reduce((sum,p) => sum+p.cpuTime,0), privateMiB: Math.round(Number(ram.trim())/1048576)};
    }
    const inbound = () => teacher.eval(`(async()=> (await Promise.all(window.__peers.filter(p=>p.connectionState!=="closed").map(async p=>{
        const stats=[...(await p.getStats()).values()];
        const r=stats.find(s=>s.type==="inbound-rtp" && s.kind==="video");
        const pair=stats.find(s=>s.type==="candidate-pair" && s.nominated && s.state==="succeeded");
        return r && {id:r.id,bytes:r.bytesReceived,frames:r.framesDecoded,received:r.packetsReceived,lost:r.packetsLost,time:r.timestamp,
            route:stats.find(s=>s.id===pair?.localCandidateId)?.candidateType};
    }))).filter(Boolean))()`);
    async function measure(count, seconds) {
        if(count)await until(async()=> (await inbound()).filter(s=>s.frames>0).length===count,"decoded video before sampling");
        const aiCounts=()=>Promise.all(studentTabs.map(({tab})=>tab.eval("window.__aiResults")));
        const before=await resources(), beforeAI=await aiCounts(), start=Date.now(), first=await inbound();
        await pause(seconds*1000);
        const last=await inbound(), elapsed=Date.now()-start, after=await resources();
        if(last.length!==count || first.length!==count)throw Error("Unexpected stream count during sampling");
        const streams=last.map(stat=>{
            const previous=first.find(s=>s.id===stat.id);
            if(!previous || stat.frames<=previous.frames)throw Error("No decoded video progress");
            const ms=stat.time-previous.time;
            const received=stat.received-previous.received, lost=stat.lost-previous.lost;
            return {fps:Number(((stat.frames-previous.frames)*1000/ms).toFixed(2)),
                kbps:Math.round((stat.bytes-previous.bytes)*8/ms),received,lost,
                lossPercent:Number((100*lost/(received+lost)).toFixed(3)),route:stat.route};
        });
        const aiResults=(await aiCounts()).map((n,i)=>n-beforeAI[i]);
        console.log("7D.5C SAMPLE",JSON.stringify({count,elapsed,cpuCorePercent:Math.round((after.cpu-before.cpu)*100000/elapsed),
            privateMiBBefore:before.privateMiB,privateMiBAfter:after.privateMiB,streams,aiResults}));
        if(count===4 && !watchFour.every(st=>aiResults[students.indexOf(st)]>0))throw Error("AI worker stopped under four streams");
    }
    if(validation && !lifecycleOnly) await measure(0,10);
    for (const [index,st] of watchFour.entries()) {
        const opened=Date.now();
        await teacher.eval(`
            document.querySelector('#live-view .camera-card[data-attempt-id="${st.attemptId}"] .camera-card-actions button').click()
        `);
        if(validation){
            await until(()=>teacher.eval(`document.querySelector('.camera-card[data-attempt-id="${st.attemptId}"] video')?.getVideoPlaybackQuality().totalVideoFrames>0`),"first decoded frame");
            console.log("7D.5C CONNECT",st.code,Date.now()-opened,"ms");
            if([1,2,4].includes(index+1) && !lifecycleOnly)await measure(index+1,60);
        }
    }

    await until(() => teacher.eval(`(() => {
        const ids = ${JSON.stringify(watchFour.map(s => s.attemptId))};
        return ids.every(id => {
            const card = document.querySelector('#live-view .camera-card[data-attempt-id="' + id + '"]');
            const v = card?.querySelector('video');
            return card?.querySelector('.camera-viewer-badge')?.textContent === 'Đang xem trực tiếp' &&
                v && v.videoWidth > 0 &&
                v.getVideoPlaybackQuality().totalVideoFrames > 0 &&
                v.srcObject?.getAudioTracks().length === 0;
        }) && document.querySelector('#camera-active-count')?.textContent === '4 / 4';
    })()`), "4 simultaneous decoded WebRTC streams", 250);

    // Verify all 4 watched students show privacy observation notice, and 5th student does NOT!
    for (const st of studentTabs) {
        const expectedWatched = watchFour.some(w => w.attemptId === st.attemptId);
        await until(async () => {
            const txt = await st.tab.eval("document.querySelector('[data-live-student]')?.textContent?.trim() || ''");
            return expectedWatched ? txt.includes("Giảng viên đang quan sát camera của bạn") : txt === "";
        }, "student privacy notice for " + st.code);
    }

    // Verify 5th card button is disabled at 4/4 AND programmatic 5th watch is rejected with 'Lỗi' without creating a 5th peer!
    const fifthBlockedUi = await teacher.eval(`(() => {
        const card5 = document.querySelector('#live-view .camera-card[data-attempt-id="${fifthStudent.attemptId}"]');
        const btnDisabled = card5?.querySelector('.camera-card-actions button')?.disabled === true;
        const peersBefore = window.__peers.length;
        const accepted = window.liveCamera.watch({exam: ${examId}, attempt: ${fifthStudent.attemptId}, name: ${JSON.stringify(fifthStudent.name)}});
        const badgeAfter = card5?.querySelector('.camera-viewer-badge')?.textContent;
        return {btnDisabled, accepted, badgeAfter, peersBefore, peersAfter: window.__peers.length};
    })()`);
    if (!fifthBlockedUi.btnDisabled || fifthBlockedUi.accepted !== false
        || fifthBlockedUi.badgeAfter !== "Lỗi" || fifthBlockedUi.peersBefore !== 4 || fifthBlockedUi.peersAfter !== 4) {
        throw Error("5th stream was not cleanly blocked: " + JSON.stringify(fifthBlockedUi));
    }
    console.log("PASS 7D.5B 4 simultaneous real WebRTC streams decoded (0 audio tracks) and 5th stream rejected");
    if(validation){
        const iceServers=await teacher.eval("window.__peers[0].getConfiguration().iceServers.length");
        console.log("7D.5C configured ICE servers",iceServers);
        const otherTab=await createIsolatedTab(teacherCookie,true);
        await otherTab.goto("teacher/proctoring/dashboard?examId="+examId);
        await until(()=>otherTab.eval("!!window.liveCamera"),"second teacher tab");
        await otherTab.eval(`window.liveCamera.watch({exam:${examId},attempt:${fifthStudent.attemptId},name:"Fixture"})`);
        await until(()=>otherTab.eval("window.__liveSockets[0]?.readyState===3 && window.__peers.length===0"),"server quota across tabs");
        const close=await otherTab.eval("window.__quotaReason");
        if(close!=="QUOTA_EXCEEDED")throw Error("Expected server quota, received "+close);
        await send("Target.disposeBrowserContext",{browserContextId:otherTab.browserContextId});
        console.log("PASS 7D.5C server rejects fifth viewer in a separate tab");
    }

    // Capture 1280px desktop multi-camera grid screenshot & check zero horizontal overflow
    const desktopOverflow = await teacher.eval("document.documentElement.scrollWidth > window.innerWidth");
    if (desktopOverflow) throw Error("Horizontal overflow detected at 1280px");
    await teacher.eval("document.querySelector('#tab-btn-camera').scrollIntoView({block: 'start'})");
    await pause(120);
    const gridShot1280 = await teacher.call("Page.captureScreenshot", {format: "png"});
    await writeFile(join(screenshotDir, "multicamera-grid-1280.png"), Buffer.from(gridShot1280.data, "base64"));

    // 4. Test Enlarge (Phóng lớn) on MC003 WITHOUT creating a new RTCPeerConnection or WebSocket!
    const peersBeforeEnlarge = await teacher.eval("({peers: window.__peers.length, sockets: window.__liveSockets.length})");
    await teacher.eval(`(() => {
        const card = document.querySelector('#live-view .camera-card[data-attempt-id="${watchFour[0].attemptId}"]');
        const enlargeBtn = [...card.querySelectorAll('.camera-card-actions button')].find(b => b.textContent === 'Phóng lớn');
        enlargeBtn.click();
    })()`);
    await until(() => teacher.eval(`(() => {
        const dlg = document.querySelector('#camera-spotlight');
        const sv = document.querySelector('#spotlight-video');
        const cv = document.querySelector('#live-view .camera-card[data-attempt-id="${watchFour[0].attemptId}"] video');
        return dlg?.open && sv?.videoWidth > 0 && sv.srcObject === cv.srcObject;
    })()`), "enlarged spotlight shares exact MediaStream");
    const peersDuringEnlarge = await teacher.eval("({peers: window.__peers.length, sockets: window.__liveSockets.length})");
    if (peersDuringEnlarge.peers !== peersBeforeEnlarge.peers || peersDuringEnlarge.sockets !== peersBeforeEnlarge.sockets) {
        throw Error("Enlarge created new peer/socket: before=" + JSON.stringify(peersBeforeEnlarge) + " during=" + JSON.stringify(peersDuringEnlarge));
    }
    const spotlightShot = await teacher.call("Page.captureScreenshot", {format: "png"});
    await writeFile(join(screenshotDir, "multicamera-spotlight-1280.png"), Buffer.from(spotlightShot.data, "base64"));

    await teacher.eval("document.querySelector('#spotlight-close').click()");
    await until(() => teacher.eval("!document.querySelector('#camera-spotlight').open"), "spotlight closed");

    // Check 390px mobile responsive layout while 4 streams remain live + capture 390px screenshot
    await teacher.call("Emulation.setDeviceMetricsOverride", {width: 390, height: 844, deviceScaleFactor: 2, mobile: true});
    await teacher.eval("document.querySelector('#live-view').scrollIntoView({block: 'start'})");
    await pause(250);
    const mobileOverflow = await teacher.eval("document.documentElement.scrollWidth > window.innerWidth");
    if (mobileOverflow) throw Error("Horizontal overflow detected at 390px");
    const gridShot390 = await teacher.call("Page.captureScreenshot", {format: "png"});
    await writeFile(join(screenshotDir, "multicamera-grid-390.png"), Buffer.from(gridShot390.data, "base64"));

    // Restore 1280x900 viewport
    await teacher.call("Emulation.setDeviceMetricsOverride", {width: 1280, height: 900, deviceScaleFactor: 1, mobile: false});
    console.log("PASS 7D.5B responsive 390/1280 px (0 overflow) and enlarge spotlight with 0 extra peers");

    // 5. Non-disruptive Partial DOM Update while 4 streams are playing + Student autosave, heartbeat, AI event & JPEG Evidence!
    await teacher.eval(`(() => {
        window.__savedVideos = [...document.querySelectorAll('#live-view .camera-card video')];
        const qInput = document.querySelector('#camera-filters input[name="q"]');
        qInput.focus();
        window.scrollTo(0, 40);
    })()`);

    const st1 = studentTabs[0]; // MC001 (currently watched, initially 0 AI events!)
    const studentInteraction = await st1.tab.eval(`(async () => {
        const form = document.querySelector('.answer');
        const prevRev = form.elements.revision.value;
        form.querySelector('[name=option]:not(:checked)').click();
        const t0 = performance.now();
        while (form.elements.revision.value === prevRev) {
            if (performance.now() - t0 > 8000) throw Error("autosave timeout during live camera");
            await new Promise(r => setTimeout(r, 20));
        }
        const tForm = document.querySelector('#timeout');
        const csrf = tForm.elements.csrf.value;
        const attempt = tForm.elements.id.value;
        const hb = await fetch("proctoring/heartbeat", {
            method: "POST",
            body: new URLSearchParams({csrf, attempt})
        });
        if (hb.status !== 204) throw Error("heartbeat failed: " + hb.status);
        const key = crypto.randomUUID();
        const ev = await fetch("proctoring/events", {
            method: "POST",
            body: new URLSearchParams({csrf, attempt, code: "NO_FACE", key})
        });
        if (ev.status !== 201) throw Error("AI event failed: " + ev.status);
        const cnv = document.createElement("canvas");
        cnv.width = 160; cnv.height = 120;
        const ctx = cnv.getContext("2d");
        ctx.fillStyle = "#335"; ctx.fillRect(0, 0, 160, 120);
        const blob = await new Promise(r => cnv.toBlob(r, "image/jpeg", 0.72));
        const photo = await fetch("proctoring/evidence?attempt=" + attempt + "&key=" + key, {
            method: "POST",
            headers: {"X-CSRF-Token": csrf, "Content-Type": "image/jpeg"},
            body: blob
        });
        if (photo.status !== 204 && !(${validation} && photo.status===429)) throw Error("Evidence JPEG failed: " + photo.status);
        return true;
    })()`);
    if (!studentInteraction) throw Error("Student live interaction failed");

    // Wait for partial DOM update on teacher's camera grid to show MC001 now has '1 sự kiện AI' WITHOUT replacing <video> or losing focus!
    const partialDomOk = await until(() => teacher.eval(`(() => {
        const card1 = document.querySelector('#live-view .camera-card[data-attempt-id="${st1.attemptId}"]');
        if (!card1 || !(${validation} ? /[1-9]\\d* sự kiện AI/.test(card1.textContent) : card1.textContent.includes('1 sự kiện AI'))) return null;
        const currentVideos = [...document.querySelectorAll('#live-view .camera-card video')];
        const sameVideoNodes = window.__savedVideos.every(v => currentVideos.includes(v));
        const allFourStillPlaying = ${JSON.stringify(watchFour.map(s => s.attemptId))}.every(id => {
            const v = document.querySelector('#live-view .camera-card[data-attempt-id="' + id + '"] video');
            return v && !v.paused && v.videoWidth > 0 && v.srcObject?.active;
        });
        const focusKept = document.activeElement === document.querySelector('#camera-filters input[name="q"]');
        return {sameVideoNodes, allFourStillPlaying, focusKept, peers: window.__peers.length};
    })()`), "partial DOM update preserved active streams & focus");
    if (!partialDomOk.sameVideoNodes || !partialDomOk.allFourStillPlaying || !partialDomOk.focusKept || partialDomOk.peers !== 4) {
        throw Error("Partial DOM update disrupted stream or focus: " + JSON.stringify(partialDomOk));
    }
    console.log("PASS 7D.5B non-disruptive Partial DOM Update during live WebRTC, autosave, heartbeat & JPEG evidence");

    // 6. Stop 1 stream (MC002) -> slot drops to 3/4 -> start 5th student (MC004) -> test Disconnect & Rewatch (Xem lại)!
    const stopTarget = watchFour[3]; // MC002
    await teacher.eval(`
        document.querySelector('#live-view .camera-card[data-attempt-id="${stopTarget.attemptId}"] .camera-card-actions button').click()
    `);
    await until(() => teacher.eval(`
        document.querySelector('#camera-active-count')?.textContent === '3 / 4' &&
        document.querySelector('#live-view .camera-card[data-attempt-id="${stopTarget.attemptId}"] .camera-viewer-badge')?.textContent === 'Chưa xem' &&
        !document.querySelector('#live-view .camera-card[data-attempt-id="${fifthStudent.attemptId}"] .camera-card-actions button').disabled
    `), "stopping stream freed 4th slot");

    // Watch 5th student (MC004)
    await teacher.eval(`
        document.querySelector('#live-view .camera-card[data-attempt-id="${fifthStudent.attemptId}"] .camera-card-actions button').click()
    `);
    await until(() => teacher.eval(`(() => {
        const card = document.querySelector('#live-view .camera-card[data-attempt-id="${fifthStudent.attemptId}"]');
        const v = card?.querySelector('video');
        return card?.querySelector('.camera-viewer-badge')?.textContent === 'Đang xem trực tiếp' &&
            v?.videoWidth > 0 &&
            document.querySelector('#camera-active-count')?.textContent === '4 / 4';
    })()`), "5th student connected after slot freed", 220);

    // Drop MC004's live socket from student side without stopping camera event (simulating transient live WSS drop) -> teacher sees 'Mất kết nối' + 'Xem lại'!
    const st5Tab = studentTabs.find(s => s.attemptId === fifthStudent.attemptId).tab;
    await st5Tab.eval("window.__liveSockets.at(-1).close()");
    await until(() => teacher.eval(`(() => {
        const card = document.querySelector('#live-view .camera-card[data-attempt-id="${fifthStudent.attemptId}"]');
        return card?.querySelector('.camera-viewer-badge')?.textContent === 'Mất kết nối' &&
            card?.querySelector('.camera-card-actions button')?.textContent === 'Thử kết nối lại' &&
            document.querySelector('#camera-active-count')?.textContent === '3 / 4';
    })()`), "unexpected drop shows 'Mất kết nối' and 'Xem lại'");

    // Wait for student's 2.5s auto-reconnect standby WSS, then click 'Xem lại' on teacher Dashboard!
    await until(() => st5Tab.eval("window.__liveSockets.at(-1)?.readyState === 1"), "MC004 standby WSS reconnected", 100);
    await teacher.eval(`
        document.querySelector('#live-view .camera-card[data-attempt-id="${fifthStudent.attemptId}"] .camera-card-actions button').click()
    `);
    await until(() => teacher.eval(`
        document.querySelector('#live-view .camera-card[data-attempt-id="${fifthStudent.attemptId}"] .camera-viewer-badge')?.textContent === 'Đang xem trực tiếp'
    `), "MC004 rewatched via 'Xem lại'", 220);
    console.log("PASS 7D.5B slot reuse, 'Mất kết nối' detection, and 'Xem lại' recovery");

    // 7. Verify immediate stream release on: Pagination ('Trang sau'), Tab Switch ('Tổng quan & Lượt thi'), and Exam Switch!
    await teacher.eval("[...document.querySelectorAll('#camera-pager button')].find(b => b.textContent === 'Trang sau').click()");
    await until(() => teacher.eval(`
        document.querySelector('#camera-active-count')?.textContent === '0 / 4' &&
        document.querySelectorAll('#live-view .camera-card').length === 1
    `), "pagination released all active streams");
    for (const st of studentTabs) {
        await until(async () => (await st.tab.eval("document.querySelector('[data-live-student]')?.textContent?.trim() || ''")) === "", "student indicator cleared on page turn " + st.code);
    }

    // Return to Page 1, watch 1 stream, then leave Camera tab -> verify release!
    await teacher.eval("[...document.querySelectorAll('#camera-pager button')].find(b => b.textContent === 'Trang trước').click()");
    await until(() => teacher.eval("document.querySelectorAll('#live-view .camera-card').length === 8"), "back to page 1");
    await until(() => studentTabs[0].tab.eval("window.__liveSockets.at(-1)?.readyState === 1"), "MC001 standby ready", 100);
    await teacher.eval(`
        document.querySelector('#live-view .camera-card[data-attempt-id="${studentTabs[0].attemptId}"] .camera-card-actions button').click()
    `);
    await until(() => teacher.eval("document.querySelector('#camera-active-count')?.textContent === '1 / 4'"), "1 stream active before tab switch");
    await teacher.eval("document.querySelector('#tab-btn-overview').click()");
    await until(() => teacher.eval("document.querySelector('#tab-camera').hidden && window.liveCamera.count() === 0"), "leaving camera tab released stream");

    // Switch back to Camera tab, watch 1 stream, then switch exam to noLiveExamId -> verify release & disabled policy state!
    await teacher.eval("document.querySelector('#tab-btn-camera').click()");
    await until(() => studentTabs[0].tab.eval("window.__liveSockets.at(-1)?.readyState === 1"), "MC001 standby ready again", 100);
    await teacher.eval(`
        document.querySelector('#live-view .camera-card[data-attempt-id="${studentTabs[0].attemptId}"] .camera-card-actions button').click()
    `);
    await until(() => teacher.eval("document.querySelector('#camera-active-count')?.textContent === '1 / 4'"), "1 stream active before exam switch");

    await teacher.eval(`(() => {
        const sel = document.querySelector('#exam-choice');
        sel.value = '${noLiveExamId}';
        sel.dispatchEvent(new Event('change', {bubbles: true}));
    })()`);
    await until(() => teacher.eval(`
        window.liveCamera.count() === 0 &&
        document.querySelector('#camera-policy-note')?.textContent?.includes('chưa bật chính sách xem camera trực tiếp') &&
        document.querySelectorAll('#live-view .camera-card').length > 0 &&
        [...document.querySelectorAll('#live-view .camera-card .camera-viewer-badge')].every(b => b.textContent === 'Camera không khả dụng')
    `), "exam switch released streams and showed disabled live policy");
    console.log("PASS 7D.5B cleanup on page change, tab leave, and exam switch");
    if(validation){
        await until(()=>teacher.eval("window.__peers.every(p=>p.connectionState==='closed') && window.__liveSockets.every(s=>s.readyState===3)"),"all viewer peers and sockets closed");
        for(const {tab} of studentTabs)await until(()=>tab.eval(`window.__peers.every(p=>p.connectionState==='closed') &&
            window.__clones.every(t=>t.readyState==='ended') && document.querySelector('[data-webcam] video').srcObject.active &&
            window.__liveSockets.filter(s=>s.readyState!==3).length===1`),"sender cleanup retains preview and one standby");
        if(!lifecycleOnly)await measure(0,10);
        console.log("PASS 7D.5C viewer cleanup, sender clones ended and standby bounded");

        const select = async tab => {
            await tab.goto("teacher/proctoring/dashboard?examId="+examId);
            await until(()=>tab.eval("!!window.liveCamera"),"teacher reloaded");
            await tab.eval("document.querySelector('#tab-btn-camera').click()");
            await until(()=>tab.eval("document.querySelectorAll('#live-view .camera-card').length>0"),"camera grid after reload");
        };
        const second=await createIsolatedTab(teacherCookie,true);
        await Promise.all([select(teacher),select(second)]);
        const watch=(tab,st)=>tab.eval(`window.liveCamera.watch({exam:${examId},attempt:${st.attemptId},name:"Fixture"})`);
        const videoCount=tab=>tab.eval("[...document.querySelectorAll('#live-view video')].filter(v=>v.srcObject && v.getVideoPlaybackQuality().totalVideoFrames>0).length");
        async function submit(tab) {
            const submitted=await tab.eval(`(async()=>{
                const f=document.querySelector('#timeout');
                const r=await fetch("attempts",{method:"POST",redirect:"manual",
                    body:new URLSearchParams({action:"submit",id:f.elements.id.value,csrf:f.elements.csrf.value})});
                return r.type==="opaqueredirect";
            })()`);
            if(!submitted)throw Error("Live submit did not redirect");
        }
        await Promise.all(studentTabs.map((st,i)=>watch(i<3?teacher:second,st)));
        await until(async()=> (await videoCount(teacher))+(await videoCount(second))===4,"four decoded videos across parallel teacher tabs");
        await until(async()=> (await teacher.eval("window.__quotaReason"))==="QUOTA_EXCEEDED" ||
            (await second.eval("window.__quotaReason"))==="QUOTA_EXCEEDED","contended fifth connection rejected by server");
        console.log("PASS 7D.5C five concurrent viewer requests across two tabs, exactly four decoded");
        const playing = await teacher.eval("[...document.querySelectorAll('#live-view video')].filter(v=>v.srcObject).map(v=>Number(v.closest('.camera-card').dataset.attemptId))");
        const submitter=studentTabs.find((st,i)=>i!==0 && playing.includes(st.attemptId));
        await submit(submitter.tab);
        await until(async()=> (await videoCount(teacher))+(await videoCount(second))===3,"live submission stopped only the submitted video");
        console.log("PASS 7D.5C submit while four videos active, remaining three continued");
        const st=studentTabs[0], tab=st.tab;
        const oldSocketCount=await tab.eval("window.__liveSockets.length");
        const wasWatched=await tab.eval("window.__peers.some(p=>p.connectionState==='connected')");
        await Promise.all([teacher.eval("window.liveCamera.stopAll()"),second.eval("window.liveCamera.stopAll()")]);
        await send("Target.disposeBrowserContext",{browserContextId:second.browserContextId});
        if(wasWatched)await until(()=>tab.eval(`window.__liveSockets.length>${oldSocketCount}`),"student re-registered after stopAll");
        const ready = ()=>until(()=>tab.eval("window.__liveSockets.at(-1)?.readyState===1 && window.__liveSockets.at(-1).fixtureReady"),"student confirmed standby");
        const start = async()=>{await ready();await watch(teacher,st);await until(async()=> (await videoCount(teacher))===1,"one video playing");};
        const ended = ()=>until(async()=> (await videoCount(teacher))===0 && await teacher.eval(
            "window.__peers.every(p=>p.connectionState==='closed') && window.__liveSockets.every(s=>s.readyState===3)"
        ),"video ended and viewer peers and sockets closed");
        await start();
        await tab.eval("document.querySelector('[data-camera-stop]').click()");
        await ended();
        await until(()=>tab.eval("window.__clones.every(t=>t.readyState==='ended') && window.__liveSockets.every(s=>s.readyState===3)"),"camera stopped with no sender resources");
        await tab.eval("document.querySelector('[data-camera-start]').click()");
        await start();
        await tab.call("Page.reload");
        await ended();
        await until(()=>tab.eval("document.readyState==='complete' && !!document.querySelector('[data-camera-start]')"),"reloaded student page");
        await tab.eval("document.querySelector('[data-camera-start]').click()");
        await start();
        const logoutViewer=await createIsolatedTab(null,true);
        await logoutViewer.goto("login");
        await until(()=>logoutViewer.eval("!!document.querySelector('input[type=password]')"),"independent teacher login");
        await logoutViewer.eval(`(()=>{
            const f=document.querySelector('input[type=password]').form;
            f.elements.email.value="teacher@attempt.invalid";
            f.elements.password.value=${JSON.stringify(process.env.ATTEMPT_FIXTURE_PASSWORD)};
            f.requestSubmit();
        })()`);
        await until(()=>logoutViewer.eval("location.pathname.endsWith('/account')"),"second teacher session");
        const previousSocketCount=await tab.eval("window.__liveSockets.length");
        await teacher.eval("window.liveCamera.stopAll()");
        await ended();
        await until(()=>tab.eval(`window.__liveSockets.length>${previousSocketCount}`),"re-registered after viewer stop");
        await select(logoutViewer);
        await ready();
        await watch(logoutViewer,st);
        await until(async()=> (await videoCount(logoutViewer))===1,"independent viewer before logout");
        const loggedOut=await logoutViewer.eval(`(async()=>{
            const f=document.querySelector('.logout-form');
            const r=await fetch(f.action,{method:"POST",redirect:"manual",body:new URLSearchParams(new FormData(f))});
            return r.type==="opaqueredirect";
        })()`);
        if(!loggedOut)throw Error("Viewer logout did not redirect");
        await until(async()=> (await videoCount(logoutViewer))===0 && await logoutViewer.eval("window.__peers.every(p=>p.connectionState==='closed')"),"logout closed playing video");
        await send("Target.disposeBrowserContext",{browserContextId:logoutViewer.browserContextId});
        console.log("PASS 7D.5C separate teacher HTTP logout stopped decoded video without navigation");
        await until(()=>tab.eval(`window.__liveSockets.length>${previousSocketCount+1}`),"re-registered after viewer logout");
        await start();
        async function ownerChange(action){
            const marker=process.env.WS_FIXTURE_MARKER+"-mc-policy";
            await writeFile(marker+".tmp",action);
            await rename(marker+".tmp",marker);
            await until(()=>access(marker).then(()=>false,error=>{
                if(error.code==="ENOENT")return true;
                throw error;
            }),"scratch ownership "+action);
        }
        const ownedSocketCount=await tab.eval("window.__liveSockets.length");
        await ownerChange("deny");
        await ended();
        await ownerChange("restore");
        console.log("PASS 7D.5C ownership revocation ended a decoded video");
        await select(teacher);
        await until(()=>tab.eval(`window.__liveSockets.length>${ownedSocketCount}`),"student re-registered after ownership change");
        await start();
        await ownerChange("deadline");
        await ended();
        console.log("PASS 7D.5C camera stop, student reload, manual reconnect and deadline cleanup");
        const forced=studentTabs.find(s=>s!==st && s!==submitter);
        await until(()=>forced.tab.eval("window.__liveSockets.at(-1)?.readyState===1 && window.__liveSockets.at(-1).fixtureReady"),"forced fixture standby");
        await watch(teacher,forced);
        await until(async()=> (await videoCount(teacher))===1,"decoded video before forced submission");
        await ownerChange("enforce");
        await forced.tab.eval(`(async()=>{
            const f=document.querySelector('#timeout');
            const r=await fetch("proctoring/events",{method:"POST",body:new URLSearchParams({
                csrf:f.elements.csrf.value,attempt:f.elements.id.value,code:"FULLSCREEN_EXIT",key:crypto.randomUUID()
            })});
            if(r.status!==201)throw Error("Forced submission fixture event failed: "+r.status);
        })()`);
        await ended();
        console.log("PASS 7D.5C forced submission ended a decoded video");
    }
} finally {
    try { cdp?.close(); } catch {}
    edge.kill();
}
