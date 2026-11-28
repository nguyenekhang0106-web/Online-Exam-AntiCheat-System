import {spawn} from "node:child_process";
import {once} from "node:events";
import {mkdtemp,readFile,writeFile} from "node:fs/promises";
import {join} from "node:path";
import {setTimeout as pause} from "node:timers/promises";

let input="";
for await(const part of process.stdin) input+=part;
const {base,id,question,correct,wrong,password,fixtureCookie}=JSON.parse(input);
const origin=new URL(base);
if(origin.protocol!=="http:" || origin.hostname!=="127.0.0.1" || !/^jdbc:mysql:\/\/127\.0\.0\.1:13367\/role_test_[\da-f]{32}$/.test(process.env.DB_URL||"")) throw Error("Scratch fixture required");
const profile=await mkdtemp(join(process.cwd(),"target","attempt-edge-"));
const edge=spawn(join(process.env["ProgramFiles(x86)"],"Microsoft","Edge","Application","msedge.exe"),[
    "--headless","--disable-gpu","--disable-extensions","--no-first-run","--remote-debugging-port=0",
    "--remote-debugging-address=127.0.0.1","--user-data-dir="+profile,"about:blank"
],{stdio:"ignore",windowsHide:true});
let ws;
async function until(read,label,checks=120){
    for(let i=0;i<checks;i++){try{const v=await read();if(v)return v;}catch{} await pause(120);}
    throw Error("Browser check failed: "+label);
}
try{ await (async()=>{
    const port=await until(async()=>(await readFile(join(profile,"DevToolsActivePort"),"utf8")).split(/\r?\n/)[0],"Edge startup");
    const targets=await(await fetch("http://127.0.0.1:"+port+"/json/list")).json();
    ws=new WebSocket(targets.find(t=>t.type==="page").webSocketDebuggerUrl);
    await once(ws,"open");
    const calls=new Map();let sequence=0;
    ws.addEventListener("message",event=>{const msg=JSON.parse(event.data);if(calls.has(msg.id)){calls.get(msg.id)(msg);calls.delete(msg.id);}});
    async function call(method,params={}){
        const id=++sequence;const result=new Promise(resolve=>calls.set(id,resolve));
        ws.send(JSON.stringify({id,method,params}));const message=await result;
        if(message.error)throw Error("Browser command failed: "+method);
        return message.result;
    }
    async function evaluate(expression){const r=await call("Runtime.evaluate",{expression,returnByValue:true});if(r.exceptionDetails)throw Error("Browser evaluation failed");return r.result.value;}
    const navigate=path=>call("Page.navigate",{url:new URL(path,origin).href});
    await call("Page.enable");await call("Network.enable");
    if(fixtureCookie){
        await call("Network.setCookie",{name:"JSESSIONID",value:fixtureCookie,url:origin.href,path:origin.pathname.replace(/\/$/,""),httpOnly:true});
    }else{
    await navigate("login");
    await until(()=>evaluate("!!document.querySelector('input[type=password]')"),"login form");
    await evaluate("document.querySelector('input[name=email]').value='student@subject.invalid';document.querySelector('input[type=password]').value="+JSON.stringify(password)+";document.querySelector('form').requestSubmit()");
    await until(()=>evaluate("location.pathname.endsWith('/account')"),"student login");
    }
    const dashboardMode=process.argv.find(arg=>arg.startsWith("--dashboard-check-"));
    if(dashboardMode){
        await navigate("teacher/proctoring/dashboard?examId="+id);
        const has=(selector,text)=>evaluate("document.querySelector("+JSON.stringify(selector)+")?.textContent.includes("+JSON.stringify(text)+")");
        await until(()=>has("#updated","UTC"),"dashboard summary");
        const mode=dashboardMode.slice("--dashboard-check-".length);
        const expected={legacy:"chế độ cũ",disabled:"đang tắt",random:"25/40 câu",multiple:"Lượt 3",empty:"Chưa có sinh viên",public:"Đề công khai"};
        await until(()=>has(mode==="public"?"#summary":"#participants",expected[mode]),mode);
        if(mode==="public"){
            const label="<b>Fixture</b> & kiểm tra";
            await until(()=>has("#participants",label),"literal fixture name");
            if(await evaluate("!!document.querySelector('#participants td b')"))throw Error("fixture interpreted as markup");
        }
        if(mode==="multiple"){
            const next="#events nav button:last-child";
            await until(()=>evaluate("document.querySelector("+JSON.stringify(next)+")?.disabled===false"),"events second page available");
            await evaluate("document.querySelector("+JSON.stringify(next)+").click()");
            await until(()=>has("#events nav","Trang 2"),"event pagination");
            await evaluate("document.querySelector('#filters [name=sort]').value='warnings';document.querySelector('#filters').requestSubmit()");
            await until(()=>has("#events nav","Trang 1"),"sorting resets page");
            await evaluate("document.querySelector('#filters [name=q]').value='absent-fixture';document.querySelector('#filters').requestSubmit()");
            await until(()=>has("#participants","Chưa có sinh viên phù hợp"),"empty search");
            await evaluate("document.querySelector('#filters [name=q]').value='';document.querySelector('#filters').requestSubmit()");
            await until(()=>has("#participants","Lượt 3"),"search reset");
            if(!await has("#participants","Lượt 1") || !await has("#participants","Lượt 2"))throw Error("missing attempt history");
        }
        console.log("PASS Edge dashboard "+mode);return;
    }
    if(process.argv.includes("--dashboard-live")){
        const page="teacher/proctoring/dashboard";
        const waitText=(selector,text)=>until(()=>evaluate("Array.from(document.querySelectorAll("+JSON.stringify(selector)+")).some(e=>e.textContent.includes("+JSON.stringify(text)+"))"),text);
        const liveNet={wsCreated:0,wsRecv:0,restCalls:0};
        ws.addEventListener("message",event=>{
            const msg=JSON.parse(event.data);
            if(msg.method==="Network.webSocketCreated") liveNet.wsCreated++;
            else if(msg.method==="Network.webSocketFrameReceived") liveNet.wsRecv++;
            else if(msg.method==="Network.requestWillBeSent" && msg.params.request?.url?.includes("/teacher/proctoring/dashboard/")) liveNet.restCalls++;
        });
        const stage=async(name,action)=>{
            const file=join("target","dashboard-"+id+"-"+name);
            const raw=await until(()=>readFile(file,"utf8"),name+" fixture",375);
            const t0=Number(raw)||Date.now();
            await action(t0);
            await writeFile(file+".ok","ok");
        };
        const refresh=()=>evaluate("document.querySelector('#refresh').click()");
        await navigate("teacher/account");
        await until(()=>evaluate("!!document.querySelector('a[href$=\"/proctoring/dashboard\"]')"),"menu");
        await evaluate("document.querySelector('a[href$=\"/proctoring/dashboard\"]').click()");
        await until(()=>evaluate("!!document.querySelector('#exam-choice') && document.querySelector('#reports').hidden"),"chooser");
        const select=async value=>evaluate("document.querySelector('#exam-choice').value="+JSON.stringify(String(value))+";document.querySelector('#exam-choice').dispatchEvent(new Event('change'))");
        await stage("assigned",async()=>{
            await select(id);
            await waitText("#rt-status","Real-time đang hoạt động");
            await waitText("#participants tr","Chưa bắt đầu");
            if(liveNet.wsCreated!==1) throw Error("Expected single WS socket, got "+liveNet.wsCreated);
        });
        await stage("saved",async(t0)=>{
            await waitText("#participants tr","3/40 câu");
            console.log("METRIC 7F.3C live-progress: latency="+(Date.now()-t0)+" ms");
        });
        const warnWs0=liveNet.wsRecv, warnRest0=liveNet.restCalls;
        await stage("warned",async(t0)=>{
            await waitText("#participants tr","2/3 cảnh báo");
            console.log("METRIC 7F.3C live-warning: latency="+(Date.now()-t0)+" ms, wsFrames="+(liveNet.wsRecv-warnWs0)+", restCalls="+(liveNet.restCalls-warnRest0));
        });
        await stage("forced",async(t0)=>{
            await until(()=>evaluate("Array.from(document.querySelectorAll('#participants tbody tr')).some(r=>r.textContent.includes('Fixture 4') && r.textContent.includes('Buộc kết thúc') && r.textContent.includes('Điểm gốc: 3') && r.textContent.includes('Điểm trừ: 5') && r.textContent.includes('Điểm cuối: 0') && r.textContent.includes('Không áp dụng'))"),"forced score");
            console.log("METRIC 7F.3C live-forced: latency="+(Date.now()-t0)+" ms");
            await evaluate("const d=document.querySelector('#participants details');if(d)d.open=true;");
        });
        await stage("reviewed",async(t0)=>{
            await waitText("#events tr","FALSE_POSITIVE");
            console.log("METRIC 7F.3C live-review: latency="+(Date.now()-t0)+" ms");
            if(!await evaluate("document.querySelector('#participants details')?.open===true")) throw Error("Live update collapsed open <details>");
        });
        for(const width of [390,1280]){
            await call("Emulation.setDeviceMetricsOverride",{width,height:900,deviceScaleFactor:1,mobile:false});
            if(!await evaluate("document.documentElement.scrollWidth<=innerWidth+1"))throw Error("dashboard overflow "+width);
            const shot=await call("Page.captureScreenshot",{format:"png",captureBeyondViewport:true});
            await writeFile(join("target","dashboard-"+width+".png"),Buffer.from(shot.data,"base64"));
        }
        await evaluate("document.querySelector('[name=status]').value='FORCED_SUBMITTED';document.querySelector('[name=status]').dispatchEvent(new Event('change',{bubbles:true}))");
        await waitText("#participants tr","3/3 cảnh báo");
        await refresh();await waitText("#participants tr","3/3 cảnh báo");
        if(!await evaluate("document.querySelector('[name=status]').value==='FORCED_SUBMITTED'"))throw Error("refresh lost filter");
        await evaluate("document.querySelector('#events tbody a').click()");
        await until(()=>evaluate("location.hash && !!document.getElementById(location.hash.slice(1))"),"review anchored event");
        await navigate(page+"?examId="+id);
        await waitText("#rt-status","Real-time đang hoạt động");
        await waitText("#participants tr","3/3 cảnh báo");
        await call("Network.emulateNetworkConditions",{offline:true,latency:0,downloadThroughput:0,uploadThroughput:0});
        await waitText("#rt-status","Mất kết nối — đang kết nối lại");
        await waitText("#rt-stale","Dữ liệu có thể đã cũ");
        await refresh();await waitText("#participants","Thử lại");
        await call("Network.emulateNetworkConditions",{offline:false,latency:0,downloadThroughput:-1,uploadThroughput:-1});
        await evaluate("document.querySelector('#participants button')?.click()");
        await waitText("#participants tr","3/3 cảnh báo");
        await waitText("#rt-status","Real-time đang hoạt động");
        // Test-only transport faults affect one panel while the others read the real server.
        await evaluate("window.realDashboardFetch=window.fetch.bind(window)");
        for (const [status,message] of [[400,"Bộ lọc"],[403,"quyền"],[404,"Không tìm thấy"],[500,"Máy chủ"],[503,"tạm thời"],[200,"không hợp lệ"]]){
            await evaluate("window.fetch=(url,opts)=>String(url).includes('/dashboard/events?')?Promise.resolve(new Response('invalid',{status:"+status+",headers:{'Content-Type':'application/json'}})):window.realDashboardFetch(url,opts)");
            await refresh();await waitText("#events p",message);await waitText("#participants tr","3/3 cảnh báo");
            if(await evaluate("document.querySelector('#rt-status')?.textContent==='Real-time đang hoạt động'")) throw Error("Green status shown despite REST panel error "+status);
        }
        await evaluate("window.fetch=window.realDashboardFetch");
        const other=await evaluate("Array.from(document.querySelector('#exam-choice').options).find(o=>o.value && o.value!==document.querySelector('#exam-choice').value).value");
        await evaluate("window.fetch=async(url,opts)=>{if(String(url).includes('/dashboard/summary?examId="+other+"')){const res=await window.realDashboardFetch(url);await new Promise(r=>window.finishOld=r);return res;}return window.realDashboardFetch(url,opts)}");
        await select(other);await until(()=>evaluate("typeof window.finishOld==='function'"),"held old response");
        await select(id);await waitText("#participants tr","3/3 cảnh báo");await waitText("#updated","UTC");
        await evaluate("window.finishOld();window.fetch=window.realDashboardFetch");await pause(100);
        if(!await evaluate("!!document.querySelector('#summary .metrics') && document.querySelector('#exam-choice').value==="+JSON.stringify(String(id)))) throw Error("stale dashboard response");
        await call("Network.clearBrowserCookies");await refresh();
        await until(()=>evaluate("location.pathname.endsWith('/login')"),"expired session login");
        console.log("PASS teacher live real-time dashboard (zero-click WS updates, details preserved, filters, review, offline resync, error isolation, session expiry and 390/1280)");return;
    }
    if(process.argv.includes("--force-review")){
        await navigate("teacher/proctoring/reviews/detail?attempt="+id);
        await until(()=>evaluate("document.body.textContent.includes('Điểm gốc / trừ / cuối')"),"teacher sees score breakdown");
        for(const width of [390,1280]){
            await call("Emulation.setDeviceMetricsOverride",{width,height:800,deviceScaleFactor:1,mobile:false});
            if(!await evaluate("document.body.textContent.includes('Sự kiện #') && document.documentElement.scrollWidth<=innerWidth+1"))throw Error("Review layout overflow");
        }
        console.log("PASS teacher enforcement review in Edge 390/1280");return;
    }
    await navigate("student/attempts?action=take&id="+id);
    const form="document.getElementById('q"+Number(question)+"')";
    const choice=n=>form+".querySelector('input[value=\""+Number(n)+"\"][name=option]')";
    await call("Page.bringToFront");
    await until(()=>evaluate("document.readyState==='complete' && !!"+form),"paper");
    const confirmed=()=>evaluate("document.querySelector('#contact-status')?.textContent.includes('vừa xác nhận')");
    await until(confirmed,"server heartbeat on paper");
    if(process.argv.includes("--force")){
        await evaluate(form+".requestSubmit()");
        await until(()=>evaluate(form+".querySelector('output').textContent==='Đã lưu'"),"saved before force");
        for(const [width,count] of [[390,3],[1280,4]]){
            await call("Emulation.setDeviceMetricsOverride",{width,height:800,deviceScaleFactor:1,mobile:false});
            await until(()=>evaluate("document.querySelector('#attempt-warning')?.textContent.includes('"+count+" lần')"),"repeat warning "+count);
        }
        await call("Runtime.evaluate",{expression:"document.querySelector('#enter-fullscreen').click()",userGesture:true});
        await until(()=>evaluate("!!document.fullscreenElement"),"enter fullscreen");
        await evaluate("document.exitFullscreen();true");
        const ended=()=>evaluate("document.body.textContent.includes('Lượt thi đã kết thúc theo ngưỡng') && !document.querySelector('.answer')");
        await until(ended,"server forced finish");
        await call("Page.reload");
        await until(ended,"forced finish after reload");
        console.log("PASS Edge repeated warning banners, save, fullscreen trigger and terminal reload 390/1280");
        return;
    }
    if(process.argv.includes("--contact-only"))return;
    if(process.argv.includes("--slow-submit")){
        let pending=0;
        ws.addEventListener("message",event=>{
            const msg=JSON.parse(event.data);
            if(msg.method!=="Fetch.requestPaused")return;
            pending++;
            if(pending===1)void call("Fetch.fulfillRequest",{requestId:msg.params.requestId,responseCode:503});
        });
        await call("Fetch.enable",{patterns:[{urlPattern:"*/student/proctoring/heartbeat"}]});
        await evaluate("window.dispatchEvent(new Event('online'))");
        await until(()=>evaluate("document.querySelector('#contact-status').textContent.includes('thử kết nối lại')"),"503 feedback");
        await evaluate("window.dispatchEvent(new Event('online'))");
        await until(()=>pending===2,"heartbeat withheld");
        await evaluate(form+".requestSubmit()");
        await until(()=>evaluate(form+".querySelector('output').textContent==='Đã lưu'"),"save during slow heartbeat");
        await evaluate("document.querySelector('#confirm').click()");
        await until(()=>evaluate("!!document.querySelector('button[value=submit]')"),"confirmation during slow heartbeat");
        await evaluate("document.querySelector('button[value=submit]').click()");
        await until(()=>evaluate("document.querySelector('h1')?.textContent==='Lịch sử lượt thi' && !location.search"),"submit complete");
        console.log("PASS browser heartbeat 503, stalled heartbeat, answer save and final submission");
        return;
    }
    const monitored=await evaluate("document.querySelector('#monitor').dataset.focus==='true'");
    let pasteResponses=0;
    if(monitored){
        const accepted=new Set(), codes=new Map();
        const fields=new Set(["attempt","csrf","key","code","occurred"]);
        let unexpectedField=false;
        ws.addEventListener("message",event=>{
            const msg=JSON.parse(event.data),p=msg.params;
            if(msg.method==="Network.requestWillBeSent" && p.request.url.endsWith("/proctoring/events")){
                const body=new URLSearchParams(p.request.postData);
                if([...body.keys()].some(field=>!fields.has(field)))unexpectedField=true;
                codes.set(p.requestId,body.get("code"));
            }
            if(msg.method==="Network.responseReceived" && [201,204].includes(p.response.status)){
                accepted.add(codes.get(p.requestId));
                if(codes.get(p.requestId)==="PASTE_ATTEMPT")pasteResponses++;
            }
        });
        await call("Runtime.evaluate",{expression:"document.querySelector('#enter-fullscreen').click()",userGesture:true});
        await until(()=>evaluate("!!document.fullscreenElement"),"enter fullscreen");
        await evaluate("document.exitFullscreen();true");
        await until(()=>accepted.has("FULLSCREEN_EXIT"),"fullscreen exit delivered");
        await call("Runtime.evaluate",{expression:"getSelection().selectAllChildren("+form+".querySelector('fieldset p'));document.execCommand('copy')",userGesture:true});
        await until(()=>accepted.has("COPY_ATTEMPT"),"copy delivered");
        await evaluate(form+".dispatchEvent(new Event('paste',{bubbles:true}))");
        await until(()=>accepted.has("PASTE_ATTEMPT"),"paste delivered");
        const other=await call("Target.createTarget",{url:"about:blank"});
        await call("Target.activateTarget",{targetId:other.targetId});
        await pause(1200);
        const nativeHidden=await evaluate("document.hidden");
        await call("Page.bringToFront");
        if(!nativeHidden && !accepted.has("TAB_HIDDEN") && ![...codes.values()].includes("TAB_HIDDEN")){
            console.log("Headless tab visibility fallback: simulated visibility transition");
            await evaluate("Object.defineProperty(document,'hidden',{configurable:true,value:true});document.dispatchEvent(new Event('visibilitychange'));delete document.hidden;document.dispatchEvent(new Event('visibilitychange'))");
        }
        await until(()=>accepted.has("TAB_HIDDEN"),"tab hidden delivered");
        await call("Target.closeTarget",{targetId:other.targetId});
        const beforeBlur=[...codes.values()].filter(code=>code==="WINDOW_BLUR").length;
        await evaluate("window.dispatchEvent(new Event('focus'));for(let i=0;i<20;i++)window.dispatchEvent(new Event('blur'))");
        await until(()=>accepted.has("WINDOW_BLUR"),"separate visible blur delivered");
        if([...codes.values()].filter(code=>code==="WINDOW_BLUR").length>beforeBlur+1)throw Error("Repeated blur flooded intake");
        if(process.env.ONLINE_EXAM_WARNINGS_FROM_UTC){
            await until(()=>evaluate("!document.querySelector('#attempt-warning').hidden && document.querySelector('#attempt-warning').textContent.includes('rời trang thi')"),"visible server warning");
        }
        if(unexpectedField)throw Error("Unexpected proctoring payload field");
        await call("Runtime.evaluate",{expression:"window.contactTab=window.open(location.href,'_blank');true",userGesture:true});
        await until(()=>evaluate("window.contactTab?.document.querySelector('#contact-status')?.textContent.includes('vừa xác nhận')"),"second tab shared login");
        if(process.env.ONLINE_EXAM_WARNINGS_FROM_UTC){
            await pause(8500);
            if(!await evaluate("document.querySelector('#attempt-warning').textContent.includes('rời trang thi') && window.contactTab.document.querySelector('#attempt-warning').hidden"))throw Error("Warning banner repeated between tabs");
            for(const width of [390,1280]){
                await call("Emulation.setDeviceMetricsOverride",{width,height:800,deviceScaleFactor:1,mobile:false});
                if(!await evaluate("document.querySelector('#attempt-warning').getBoundingClientRect().right<=innerWidth"))throw Error("Warning banner overflow");
            }
            console.log("PASS server warning banner across two Edge tabs at 390/1280 px");
        }
        await evaluate("window.contactTab.close()");
        const peer=spawn(process.execPath,[process.argv[1],"--contact-only"],{stdio:["pipe","inherit","inherit"],windowsHide:true});
        const finished=once(peer,"exit");peer.stdin.end(input);
        if((await finished)[0]!==0)throw Error("Independent Edge profile failed");
        console.log("PASS second tab and second Edge profile heartbeat");
        console.log("PASS browser detector delivery: fullscreen, copy, paste, visibility and focus");
    }
    for(const width of [390,1280]){
        await call("Emulation.setDeviceMetricsOverride",{width,height:800,deviceScaleFactor:1,mobile:false});
        if(!await evaluate("document.documentElement.scrollWidth<=innerWidth"))throw Error("Paper overflow");
    }
    await call("Network.emulateNetworkConditions",{offline:true,latency:0,downloadThroughput:-1,uploadThroughput:-1});
    await until(()=>evaluate("document.querySelector('#contact-status').textContent.includes('ngoại tuyến')"),"browser offline indication");
    if(monitored)await evaluate(form+".dispatchEvent(new Event('paste',{bubbles:true}))");
    await evaluate(choice(wrong)+".click()");
    await until(()=>evaluate(form+".querySelector('output').textContent.includes('kết nối')"),"offline feedback");
    await call("Network.emulateNetworkConditions",{offline:false,latency:0,downloadThroughput:-1,uploadThroughput:-1});
    await until(confirmed,"heartbeat on reconnect");
    await evaluate(form+".requestSubmit()");
    await until(()=>evaluate(form+".querySelector('output').textContent==='Đã lưu'"),"retry save");
    if(monitored){
        await until(()=>pasteResponses===2,"offline event delivered on reconnect");
        await call("Page.addScriptToEvaluateOnNewDocument",{source:"Object.defineProperty(document,'fullscreenEnabled',{value:false,configurable:true})"});
    }
    await call("Page.reload");await until(()=>evaluate(choice(wrong)+".checked"),"restore after reload");
    if(monitored){
        await until(()=>evaluate("document.querySelector('#enter-fullscreen')?.hidden"),"unsupported fullscreen");
        let paused=false;
        ws.addEventListener("message",e=>{if(JSON.parse(e.data).method==="Fetch.requestPaused")paused=true;});
        await call("Fetch.enable",{patterns:[{urlPattern:"*/student/proctoring/events",requestStage:"Request"}]});
        await evaluate(form+".dispatchEvent(new Event('paste',{bubbles:true}))");
        await until(()=>paused,"slow proctoring request pending");
    }
    await evaluate(choice(correct)+".click()");
    await until(()=>evaluate(form+".querySelector('output').textContent==='Đã lưu'"),"autosave");
    await evaluate("document.querySelector('#confirm').click()");
    await until(()=>evaluate("document.querySelector('h1')?.textContent==='Xác nhận nộp bài'"),"confirmation");
    console.log("PASS Edge live: mobile/desktop paper, offline save, retry, reload, autosave, confirmation");
})();}finally{ws?.close();edge.kill();}
