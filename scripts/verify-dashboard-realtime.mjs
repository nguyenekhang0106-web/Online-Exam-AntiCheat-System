import {spawn} from "node:child_process";
import {once} from "node:events";
import {mkdtemp,readFile,writeFile} from "node:fs/promises";
import {join} from "node:path";
import {setTimeout as pause} from "node:timers/promises";

let input="";
for await(const part of process.stdin) input+=part;
const {base,exam,otherExam,fixtureCookie,mode}=JSON.parse(input);
const origin=new URL(base);
if(origin.protocol!=="http:" || origin.hostname!=="127.0.0.1" || !/^jdbc:mysql:\/\/127\.0\.0\.1:13367\/role_test_[\da-f]{32}$/.test(process.env.DB_URL||"")) {
    throw Error("Scratch fixture required");
}

const profile=await mkdtemp(join(process.cwd(),"target","rt-edge-"));
const edge=spawn(join(process.env["ProgramFiles(x86)"],"Microsoft","Edge","Application","msedge.exe"),[
    "--headless","--disable-gpu","--disable-extensions","--no-first-run","--remote-debugging-port=0",
    "--remote-debugging-address=127.0.0.1","--user-data-dir="+profile,"about:blank"
],{stdio:"ignore",windowsHide:true});

let cdp;
async function until(read,label,checks=250){
    for(let i=0;i<checks;i++){try{const v=await read();if(v)return v;}catch{} await pause(120);}
    throw Error("Realtime browser check failed: "+label);
}

try{ await (async()=>{
    const port=await until(async()=>(await readFile(join(profile,"DevToolsActivePort"),"utf8")).split(/\r?\n/)[0],"Edge startup");
    const targets=await(await fetch("http://127.0.0.1:"+port+"/json/list")).json();
    cdp=new WebSocket(targets.find(t=>t.type==="page").webSocketDebuggerUrl);
    await once(cdp,"open");
    const calls=new Map(); let seq=0;
    const netStats={wsCreated:0,wsUrls:[],wsSent:[],wsRecv:[],restUrls:[]};
    cdp.addEventListener("message",event=>{
        const msg=JSON.parse(event.data);
        if(calls.has(msg.id)){calls.get(msg.id)(msg);calls.delete(msg.id);return;}
        if(msg.method==="Network.webSocketCreated"){
            netStats.wsCreated++; netStats.wsUrls.push(msg.params.url);
        }else if(msg.method==="Network.webSocketFrameSent"){
            netStats.wsSent.push(msg.params.response?.payloadData||"");
        }else if(msg.method==="Network.webSocketFrameReceived"){
            netStats.wsRecv.push(msg.params.response?.payloadData||"");
        }else if(msg.method==="Network.requestWillBeSent"){
            const u=msg.params.request?.url||"";
            if(u.includes("/teacher/proctoring/dashboard/")) netStats.restUrls.push({t:Date.now(),url:u});
        }
    });
    async function call(method,params={}){
        const id=++seq; const result=new Promise(r=>calls.set(id,r));
        cdp.send(JSON.stringify({id,method,params})); const message=await result;
        if(message.error) throw Error("CDP failed: "+method+" "+JSON.stringify(message.error));
        return message.result;
    }
    async function evaluate(expression){
        const r=await call("Runtime.evaluate",{expression,returnByValue:true,awaitPromise:true});
        if(r.exceptionDetails) throw Error("Eval failed: "+expression+" -> "+JSON.stringify(r.exceptionDetails));
        return r.result.value;
    }
    const navigate=path=>call("Page.navigate",{url:new URL(path,origin).href});
    const waitText=(selector,text,checks=250)=>until(()=>evaluate("Array.from(document.querySelectorAll("+JSON.stringify(selector)+")).some(e=>e.textContent.includes("+JSON.stringify(text)+"))"),selector+" contains "+text,checks);
    const waitNoText=(selector,text,checks=250)=>until(()=>evaluate("Array.from(document.querySelectorAll("+JSON.stringify(selector)+")).every(e=>!e.textContent.includes("+JSON.stringify(text)+"))"),selector+" lacks "+text,checks);
    const stage=async(name,action)=>{
        const file=join("target","rt-"+exam+"-"+name);
        const content=await until(()=>readFile(file,"utf8"),"stage "+name,name==="reloaded"?1500:500);
        const started=Number(content)||Date.now();
        await action(started);
        await writeFile(file+".ok","ok");
    };

    await call("Page.enable");
    await call("Network.enable");
    await call("Network.setCookie",{name:"JSESSIONID",value:fixtureCookie,url:origin.href,path:origin.pathname.replace(/\/$/,""),httpOnly:true});

    if(mode==="reload"){
        await navigate("teacher/proctoring/dashboard?examId="+exam);
        await waitText("#rt-status","Real-time đang hoạt động");
        await stage("ready-logout",async()=>{});
        await stage("loggedout",async()=>{
            // After teacher logout in another session, dashboard must clear data and redirect to login.
            await until(()=>evaluate("location.pathname.endsWith('/login')"),"logout redirects to login",300);
        });
        await stage("relogin",async()=>{
            // Set the new valid teacher session cookie and open dashboard again before JMX reload.
            const newCookie=await readFile(join("target","rt-"+exam+"-cookie"),"utf8");
            await call("Network.setCookie",{name:"JSESSIONID",value:newCookie.trim(),url:origin.href,path:origin.pathname.replace(/\/$/,""),httpOnly:true});
            await navigate("teacher/proctoring/dashboard?examId="+exam);
            await waitText("#rt-status","Real-time đang hoạt động");
        });
        await stage("reloaded",async()=>{
            // After Tomcat webapp reload: either session persisted -> auto-reconnects to live,
            // or Tomcat cleared in-memory HttpSession -> cleanly redirects to /login (no hang, no stale green status).
            const outcome=await until(()=>evaluate("location.pathname.endsWith('/login') ? 'login' : (document.querySelector('#rt-status')?.textContent==='Real-time đang hoạt động' ? 'live' : null)"),"reload outcome",350);
            console.log("INFO 7F.3C webapp-reload outcome: "+outcome);
            if(outcome==="login"){
                const postCookie=await readFile(join("target","rt-"+exam+"-postcookie"),"utf8");
                await call("Network.setCookie",{name:"JSESSIONID",value:postCookie.trim(),url:origin.href,path:origin.pathname.replace(/\/$/,""),httpOnly:true});
                await navigate("teacher/proctoring/dashboard?examId="+exam);
                await waitText("#rt-status","Real-time đang hoạt động");
            }
        });
        console.log("PASS 7F.3C Edge dashboard handled external logout and Tomcat webapp reload cleanly");
        return;
    }

    // ── REAL BUSINESS SCENARIOS (ZERO MANUAL REFRESH, ZERO PAGE RELOAD) ──
    await navigate("teacher/proctoring/dashboard?examId="+exam);
    await waitText("#rt-status","Real-time đang hoạt động");
    await waitText("#updated","UTC");
    if(await evaluate("window.__xss===1")) throw Error("XSS executed via exam title");
    if(netStats.wsCreated!==1) throw Error("Expected exactly 1 WebSocket, got "+netStats.wsCreated);
    if(!netStats.wsUrls[0].includes("/ws/teacher/proctoring/dashboard") || netStats.wsUrls[0].includes("?")) {
        throw Error("Unexpected WS URL: "+netStats.wsUrls[0]);
    }

    // Verify ZERO periodic AJAX polling during idle window (2.5s)
    const restBeforeIdle=netStats.restUrls.length;
    await pause(2500);
    if(netStats.restUrls.length!==restBeforeIdle) {
        throw Error("Unexpected periodic polling during idle: "+(netStats.restUrls.length-restBeforeIdle)+" extra requests");
    }
    await stage("ready",async()=>{});

    // 1. Dynamic PUBLIC note update without page reload
    await stage("public-on",async()=>{
        await waitText("#summary","Đề công khai");
        const assigned=await evaluate("document.querySelector('#summary .metric strong')?.textContent");
        if(Number(assigned)<2) throw Error("Public assigned count not updated: "+assigned);
    });
    await stage("public-off",async()=>{
        await waitNoText("#summary","Đề công khai");
    });

    // 2. Student start -> save burst (coalescing check) -> clear answer
    let burstRestStart=0, burstWsStart=0;
    await stage("started",async()=>{
        await waitText("#participants tr","Đang làm bài");
        await waitText("#participants tr","0/40 câu");
        await pause(150);
        burstRestStart=netStats.restUrls.length;
        burstWsStart=netStats.wsRecv.length;
    });
    await stage("saved-burst",async(t0)=>{
        await waitText("#participants tr","5/40 câu");
        const latency=Date.now()-t0;
        const wsDelta=netStats.wsRecv.length-burstWsStart;
        const restDelta=netStats.restUrls.length-burstRestStart;
        // Progress updates only refresh summary + participants (NOT events).
        const eventsFetched=netStats.restUrls.slice(burstRestStart).filter(r=>r.url.includes("/dashboard/events")).length;
        console.log("METRIC 7F.3C progress-burst: 5 saves -> "+wsDelta+" WS frames, "+restDelta+" REST calls (events="+eventsFetched+"), latency="+latency+" ms");
        if(eventsFetched>0) throw Error("Progress hint unnecessarily fetched events panel");
        if(restDelta>6) throw Error("Coalescing failed on 5-save burst: "+restDelta+" REST calls");
    });
    await stage("cleared-answer",async()=>{
        await waitText("#participants tr","4/40 câu");
    });

    // 3. Heartbeat -> Concurrent session -> 7C 90s Timeout -> Reconnect
    await stage("heartbeat",async()=>{
        await waitText("#participants tr","Đang kết nối");
        // Verify heartbeat timestamp rendered in connection cell
        await until(()=>evaluate("Array.from(document.querySelectorAll('#participants tbody tr')).some(r=>r.cells[6]?.textContent.includes('UTC'))"),"heartbeat timestamp");
    });
    await stage("concurrent",async()=>{
        await waitText("#participants tr","Nhiều phiên");
    });
    await stage("timeout",async(t0)=>{
        await waitText("#participants tr","Heartbeat quá hạn / mất kết nối",400);
        const latency=Date.now()-t0;
        console.log("METRIC 7F.3C heartbeat-timeout: aged-to-dashboard latency="+latency+" ms");
    });
    await stage("reconnected",async()=>{
        await waitText("#participants tr","Đang kết nối");
    });

    // 4. Filter preservation + Page 2 step-back + Manual submit + Completed attempt NOT disconnected
    await stage("second-started",async()=>{
        await until(()=>evaluate("document.querySelectorAll('#participants tbody tr').length>=2"),"two in-progress rows");
        // Filter IN_PROGRESS, pageSize=1 (supported 1-100 by REST API), go to Page 2
        await evaluate("(()=>{const f=document.querySelector('#filters');f.elements.status.value='IN_PROGRESS';if(!Array.from(f.elements.pageSize.options).some(o=>o.value==='1'))f.elements.pageSize.add(new Option('1','1'));f.elements.pageSize.value='1';f.elements.sort.value='oldest';f.requestSubmit();})()");
        await waitText("#participants nav","Trang 1 · 1 bản ghi");
        await evaluate("document.querySelector('#participants nav button:last-child').click()");
        await waitText("#participants nav","Trang 2 · 1 bản ghi");
    });
    await stage("manual-submitted",async()=>{
        // One of the two IN_PROGRESS students submitted -> Page 2 becomes empty -> must auto step back to Page 1!
        await waitText("#participants nav","Trang 1 · 1 bản ghi");
        // Verify filters preserved untouched!
        const preserved=await evaluate("(()=>{const f=document.querySelector('#filters');return f.elements.status.value==='IN_PROGRESS' && f.elements.pageSize.value==='1' && f.elements.sort.value==='oldest';})()");
        if(!preserved) throw Error("Filters or sort or pageSize lost during live update");
        // Clear status filter & restore pageSize=20 to inspect submitted row
        await evaluate("(()=>{const f=document.querySelector('#filters');f.elements.status.value='';f.elements.pageSize.value='20';f.requestSubmit();})()");
        await until(()=>evaluate("Array.from(document.querySelectorAll('#participants tbody tr')).some(r=>r.textContent.includes('Đã nộp') && r.textContent.includes('Không áp dụng') && r.textContent.includes('Điểm cuối: 4'))"),"submitted score and not disconnected");
    });

    // 5. Auto-submit on deadline expiry
    await stage("auto-submitted",async()=>{
        await waitText("#participants tr","Nộp khi hết giờ",350);
    });

    // 6. Offline -> Student continues & gets FORCED_SUBMITTED -> Online -> Reconnect & Resync
    await stage("go-offline",async()=>{
        await waitText("#participants tr","Đang làm bài");
        await call("Network.emulateNetworkConditions",{offline:true,latency:0,downloadThroughput:0,uploadThroughput:0});
        await waitText("#rt-status","Mất kết nối — đang kết nối lại");
        await waitText("#rt-stale","Dữ liệu có thể đã cũ");
    });
    await stage("go-online",async(t0)=>{
        await call("Network.emulateNetworkConditions",{offline:false,latency:0,downloadThroughput:-1,uploadThroughput:-1});
        await waitText("#rt-status","Real-time đang hoạt động",250);
        await until(()=>evaluate("document.querySelector('#rt-stale').hidden===true"),"stale badge cleared");
        await until(()=>evaluate("Array.from(document.querySelectorAll('#participants tbody tr')).some(r=>r.textContent.includes('Buộc kết thúc') && r.textContent.includes('2/40 câu') && r.textContent.includes('3/3 cảnh báo') && r.textContent.includes('Điểm gốc: 2') && r.textContent.includes('Điểm trừ: 5') && r.textContent.includes('Điểm cuối: 0'))"),"resynced forced attempt after offline");
        console.log("METRIC 7F.3C offline-reconnect-resync: latency="+(Date.now()-t0)+" ms");
    });

    // 7. Ownership revocation in DB -> server 1008 -> REST 404 -> clears data
    await stage("ownership-revoked",async()=>{
        await waitText("#summary","Không tìm thấy đề trong phạm vi giảng dạy.",300);
        if(await evaluate("!!document.querySelector('#participants table')")) throw Error("Foreign exam participant table still visible");
    });

    console.log("PASS 7F.3C real-business live dashboard: PUBLIC toggle, start/save/clear, heartbeat/concurrent/timeout/reconnect, filter+page2 step-back, manual/auto/forced submit, offline resync, ownership revocation");

    // ── SYNTHETIC FAULT-INJECTION & PROTOCOL EDGE CASES (SEPARATE FROM REAL BUSINESS) ──
    await stage("fault-setup",async()=>{
        await call("Page.addScriptToEvaluateOnNewDocument",{source:`
            (() => {
              const RealWS = window.WebSocket;
              window.__sockets = [];
              window.__blockWs = false;
              window.WebSocket = function(url, protocols) {
                if (window.__blockWs) {
                  const fake = new EventTarget();
                  fake.readyState = 3;
                  fake.send = () => {};
                  fake.close = () => {};
                  setTimeout(() => fake.dispatchEvent(new CloseEvent("close", {code: 1006, wasClean: false})), 25);
                  window.__sockets.push(fake);
                  return fake;
                }
                const sock = protocols ? new RealWS(url, protocols) : new RealWS(url);
                window.__sockets.push(sock);
                return sock;
              };
              window.WebSocket.CONNECTING = RealWS.CONNECTING;
              window.WebSocket.OPEN = RealWS.OPEN;
              window.WebSocket.CLOSING = RealWS.CLOSING;
              window.WebSocket.CLOSED = RealWS.CLOSED;
              window.__injectMsg = data => {
                const s = window.__sockets[window.__sockets.length - 1];
                s.dispatchEvent(new MessageEvent("message", {data}));
              };
              window.__injectClose = code => {
                const s = window.__sockets[window.__sockets.length - 1];
                s.dispatchEvent(new CloseEvent("close", {code, wasClean: code===1000}));
              };
            })();
        `});
        await navigate("teacher/proctoring/dashboard?examId="+exam);
        await waitText("#rt-status","Real-time đang hoạt động");
        await waitText("#participants tr","Buộc kết thúc");

        // A. Malformed JSON, wrong version, wrong examId -> safely ignored, zero crash, zero REST calls
        const beforeBad=netStats.restUrls.length;
        await evaluate(`
            window.__injectMsg("{bad json");
            window.__injectMsg(JSON.stringify({version:2,type:"WARNING_CREATED",eventId:"bad-v",examId:${exam},attemptId:1,serverTimeUtc:"2026-11-28T00:00:00Z"}));
            window.__injectMsg(JSON.stringify({version:1,type:"WARNING_CREATED",eventId:"wrong-exam",examId:999999,attemptId:1,serverTimeUtc:"2026-11-28T00:00:00Z"}));
        `);
        await pause(500);
        if(netStats.restUrls.length!==beforeBad) throw Error("Invalid WS messages triggered REST fetches");

        // B. Duplicate eventId -> deduplicated (only 1 REST batch, NOT 2)
        const beforeDup=netStats.restUrls.length;
        await evaluate(`(() => {
            const dup = JSON.stringify({version:1,type:"WARNING_CREATED",eventId:"dup-ev-1",examId:${exam},attemptId:1,serverTimeUtc:"2026-11-28T00:00:00Z"});
            window.__injectMsg(dup);
            window.__injectMsg(dup);
        })()`);
        await pause(600);
        const dupCalls=netStats.restUrls.length-beforeDup;
        if(dupCalls!==3) throw Error("Expected 3 REST calls (1 batch) for duplicate eventId, got "+dupCalls);

        // C. Out-of-order ATTEMPT_PROGRESS_UPDATED after FORCED_SUBMITTED -> status stays FORCED_SUBMITTED
        await evaluate(`
            window.__injectMsg(JSON.stringify({version:1,type:"ATTEMPT_PROGRESS_UPDATED",eventId:"ooo-prog-1",examId:${exam},attemptId:1,serverTimeUtc:"2026-11-28T00:00:00Z"}));
        `);
        await pause(600);
        await waitText("#participants tr","Buộc kết thúc");

        // D. Hint arriving WHILE a REST fetch is in flight -> must trigger follow-up fetch (no lost update)
        await evaluate(`
            window.__realFetch = window.fetch.bind(window);
            window.__summaryHits = 0;
            window.fetch = async (u, opts) => {
              if (String(u).includes("/dashboard/summary?")) {
                window.__summaryHits++;
                if (window.__summaryHits === 1) {
                  await new Promise(r => { window.__releaseFirst = r; });
                }
              }
              return window.__realFetch(u, opts);
            };
            window.__injectMsg(JSON.stringify({version:1,type:"ATTEMPT_PROGRESS_UPDATED",eventId:"inflight-1",examId:${exam},attemptId:1,serverTimeUtc:"2026-11-28T00:00:00Z"}));
        `);
        await until(()=>evaluate("typeof window.__releaseFirst==='function'"),"first summary in flight");
        await evaluate(`
            window.__injectMsg(JSON.stringify({version:1,type:"ATTEMPT_PROGRESS_UPDATED",eventId:"inflight-2",examId:${exam},attemptId:1,serverTimeUtc:"2026-11-28T00:00:00Z"}));
            window.__releaseFirst();
        `);
        await until(()=>evaluate("window.__summaryHits>=2"),"follow-up fetch after in-flight hint");
        await evaluate("window.fetch = window.__realFetch");

        // E. Server close 1013 (queue overflow / slow client) -> reconnects and resyncs
        const socketsBefore1013=await evaluate("window.__sockets.length");
        await evaluate("window.__injectClose(1013)");
        await until(()=>evaluate("window.__sockets.length>"+socketsBefore1013),"reconnect socket after 1013");
        await waitText("#rt-status","Real-time đang hoạt động");

        // F. Server ERROR/ACCESS_DENIED on subscribe -> clears data and does not show old exam data
        await evaluate(`(() => {
            const sel=document.querySelector("#exam-choice");
            sel.add(new Option("Denied Exam","999998"));
            sel.value="999998";
            sel.dispatchEvent(new Event("change"));
        })()`);
        await waitText("#summary","Không tìm thấy đề trong phạm vi giảng dạy.");
        if(await evaluate("!!document.querySelector('#participants table')")) throw Error("Old exam data leaked after ACCESS_DENIED");

        // G. WebSocket completely unavailable from initial load -> REST fallback works & manual Refresh works
        await evaluate("window.name='blockWs'");
        await call("Page.addScriptToEvaluateOnNewDocument",{source:"if(window.name==='blockWs')window.__blockWs=true;"});
        await navigate("teacher/proctoring/dashboard?examId="+exam);
        await waitText("#participants tr","Buộc kết thúc");
        await waitText("#rt-status","Real-time không khả dụng",250);
        await evaluate("document.querySelector('#refresh').click()");
        await waitText("#participants tr","Buộc kết thúc");

        // H. pagehide releases active socket cleanly
        await evaluate("window.name=''; window.__blockWs = false;");
        await evaluate("document.querySelector('#refresh').click()");
        await waitText("#rt-status","Real-time đang hoạt động");
        await evaluate("window.dispatchEvent(new PageTransitionEvent('pagehide',{persisted:false}))");
        await until(()=>evaluate("window.__sockets[window.__sockets.length-1].readyState>=2"),"socket closed on pagehide");

        console.log("PASS 7F.3C fault-injection: malformed JSON, wrong examId, duplicate dedup, out-of-order, in-flight dirty follow-up, 1013 reconnect, ACCESS_DENIED, WS-unavailable fallback, pagehide cleanup");
    });
})();}finally{cdp?.close();edge.kill();}
