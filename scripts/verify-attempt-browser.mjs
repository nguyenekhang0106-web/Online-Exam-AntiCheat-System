import https from "node:https";
import {randomUUID} from "node:crypto";
import {spawnSync,spawn} from "node:child_process";
import {once} from "node:events";
import {mkdir,mkdtemp,readFile,writeFile} from "node:fs/promises";
import {join} from "node:path";
import {setTimeout as pause} from "node:timers/promises";

let input="";
for await(const part of process.stdin) input+=part;
const {base,id,question,correct,wrong,password,fixtureCookie}=JSON.parse(input);
const origin=new URL(base);
if(origin.protocol!=="http:" || origin.hostname!=="127.0.0.1" || !/^jdbc:mysql:\/\/127\.0\.0\.1:13367\/role_test_[\da-f]{32}$/.test(process.env.DB_URL||"")) throw Error("Scratch fixture required");
const profile=await mkdtemp(join(process.cwd(),"target","attempt-edge-"));
const liveTest=process.argv.some(arg=>arg.startsWith("--live-"));
const examRuntime=process.argv.includes("--exam-runtime");
const examViewport=process.argv.includes("--exam-viewport");
const headful=process.argv.includes("--extended-warning") && process.env.EXTENDED_EDGE_HEADFUL==="1"
    || examRuntime && process.env.EXAM_RUNTIME_HEADFUL==="1"
    || process.argv.includes("--webcam-device") && process.env.EXAM_WARNING_HEADFUL==="1"
    || process.argv.includes("--focus-window") && process.env.EXAM_FOCUS_HEADFUL==="1";
const fakeCamera=examRuntime || examViewport || process.argv.includes("--focus-window") || process.argv.includes("--webcam-device") || process.argv.includes("--forced-evidence-student") || liveTest;
if(liveTest){origin.protocol="https:";origin.port="18445";}
const edge=spawn(join(process.env["ProgramFiles(x86)"],"Microsoft","Edge","Application","msedge.exe"),[
    ...(liveTest?["--ignore-certificate-errors"]:[]),...(fakeCamera?["--use-fake-device-for-media-stream","--enable-unsafe-swiftshader"]:["--disable-gpu"]),
    ...(headful?["--window-size=1300,1000","--disable-backgrounding-occluded-windows","--disable-features=CalculateNativeWinOcclusion"]:["--headless"]),"--disable-extensions","--no-first-run","--remote-debugging-port=0",
    "--remote-debugging-address=127.0.0.1","--user-data-dir="+profile,"about:blank"
],{stdio:"ignore",windowsHide:!headful});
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
    async function call(method,params={},sessionId){
        const id=++sequence;
        const result=new Promise((resolve,reject)=>{
            const timer=process.argv.includes("--catalog-ui") && setTimeout(()=>{
                calls.delete(id);reject(Error("Edge CDP timeout: "+method));
            },20000);
            calls.set(id,message=>{clearTimeout(timer);resolve(message);});
        });
        ws.send(JSON.stringify({id,method,params,...(sessionId?{sessionId}:{})}));const message=await result;
        if(message.error)throw Error("Browser command failed: "+method);
        return message.result;
    }
    async function evaluate(expression){const r=await call("Runtime.evaluate",{expression,returnByValue:true,awaitPromise:true});if(r.exceptionDetails)throw Error("Browser evaluation failed");return r.result.value;}
    const navigate=path=>call("Page.navigate",{url:new URL(path,origin).href});
    await call("Page.enable");await call("Network.enable");
    if(process.argv.includes("--catalog-ui")){
        await call("Runtime.enable");
        ws.addEventListener("message",event=>{
            const {method,params}=JSON.parse(event.data);
            if(method==="Network.responseReceived" && ["Document","Fetch"].includes(params.type))
                console.log("UX HTTP",params.response.status,new URL(params.response.url).pathname);
            if(method==="Runtime.exceptionThrown" || method==="Runtime.consoleAPICalled")
                console.log("UX console",params.exceptionDetails?.text ?? params.type);
        });
    }
    if(fixtureCookie){
        if(!(examRuntime && process.env.EXAM_RUNTIME_ASSETS_DEV==="1"))
            await call("Network.setCookie",{name:"JSESSIONID",value:fixtureCookie,url:origin.href,path:origin.pathname.replace(/\/$/,""),httpOnly:true});
    }else{
    await navigate("login");
    await until(()=>evaluate("!!document.querySelector('input[type=password]')"),"login form");
    await evaluate("document.querySelector('input[name=email]').value='student@subject.invalid';document.querySelector('input[type=password]').value="+JSON.stringify(password)+";document.querySelector('form').requestSubmit()");
    await until(()=>evaluate("location.pathname.endsWith('/account')"),"student login");
    }
    if(process.argv.includes("--exam-start-transport")){
        await call("Runtime.enable");
        ws.addEventListener("message",event=>{
            const {method,params}=JSON.parse(event.data);
            if(method==="Runtime.consoleAPICalled" && params.args[0]?.value==="[exam-start]")
                console.log("start stage",params.args[1]?.value);
        });
        await call("Page.addScriptToEvaluateOnNewDocument",{source:`
            window.open=()=>null;
            window.acquisitions=0;
            navigator.mediaDevices.getUserMedia=async()=>{
                acquisitions++;
                const canvas=document.createElement("canvas");canvas.width=320;canvas.height=240;
                const ctx=canvas.getContext("2d");
                setInterval(()=>{ctx.fillStyle="#555";ctx.fillRect(0,0,320,240);},80);
                return window.source=canvas.captureStream(12);
            };
            window.nativeFullscreen=Element.prototype.requestFullscreen;
            Element.prototype.requestFullscreen=function(){
                sessionStorage.setItem("fixtureFullscreen","requested");
                return new Promise(()=>{});
            };
            const fetchReal=window.fetch;
            window.fetch=async (url,options)=>{
                if(!(options?.body instanceof URLSearchParams) || options.body.get("action")!=="start")return fetchReal(url,options);
                sessionStorage.setItem("fixtureStarts",String(Number(sessionStorage.getItem("fixtureStarts"))+1));
                if(window.startFault==="reject")return new Response("",{status:503});
                const answer=await fetchReal(url,options);
                if(window.startFault==="lost" && answer.status===200)throw new TypeError("fixture lost committed response");
                return answer;
            };
            document.addEventListener("DOMContentLoaded",()=>{
                const prep=document.querySelector("#exam-preflight");
                if(prep)prep.dataset.fullscreen="true";
            });
        `});
        await call("Emulation.setDeviceMetricsOverride",{width:390,height:844,deviceScaleFactor:1,mobile:true});
        await navigate("student/attempts?action=start&exam="+id);
        await until(()=>evaluate("document.querySelector('#exam-launch')?.hidden===false"),"launch link ready");
        await evaluate("document.querySelector('#exam-launch').click()");
        const inside=expression=>evaluate(`(() => {
            const win=document.querySelector("#exam-frame")?.contentWindow;
            const doc=win?.document;
            return (${expression});
        })()`);
        await until(()=>inside("doc?.readyState==='complete' && !!doc.querySelector('[data-camera-start]')"),"same-tab fallback preparation");
        await evaluate(`(() => {
            const frame=document.querySelector("#exam-frame");
            frame.contentDocument.querySelector("#exam-preflight").dataset.fullscreen="true";
            Object.defineProperty(frame,"requestFullscreen",{value:()=>{
                sessionStorage.setItem("fixtureFullscreen","requested");
                return new Promise(()=>{});
            }});
        })()`);
        await inside("doc.querySelector('[data-camera-start]').click()");
        const ready="!doc.querySelector('button[value=start]').disabled && win.acquisitions===1";
        await until(()=>inside(ready),"first acquired camera ready");
        await inside("win.startFault='reject',doc.querySelector('button[value=start]').click()");
        await until(()=>inside("doc.querySelector('#exam-start-status').textContent.includes('thử lại sau') && "+ready),"HTTP failure leaves healthy camera and retry enabled");
        if(await inside("Number(win.sessionStorage.getItem('fixtureStarts'))")!==1)throw Error("failed POST duplicated");
        if(await inside("win.sessionStorage.getItem('fixtureFullscreen')")!=="requested")throw Error("fullscreen not initiated");
        await pause(33000);
        await inside(`(() => {
            const track=win.source.getVideoTracks()[0], b=doc.querySelector("button[value=start]");
            Object.defineProperty(track,"muted",{configurable:true,value:true});
            win.setTimeout(()=>delete track.muted,550);
            win.startFault="lost";
            b.click();b.click();b.click();
            return true;
        })()`);
        await until(()=>inside("!!doc?.querySelector('#remaining')"),"start recovered to the committed attempt",250);
        if(await inside("Number(win.sessionStorage.getItem('fixtureStarts'))")!==2)throw Error("recovery resent POST");
        await inside("doc.querySelector('#confirm').click()");
        await until(()=>inside("!!doc?.querySelector('button[value=submit]')"),"submit first attempt");
        await inside("doc.querySelector('button[value=submit]').click()");
        await until(()=>inside("!doc?.querySelector('#remaining,button[value=submit]')"),"submitted first attempt");
        await call("Emulation.setDeviceMetricsOverride",{width:1280,height:900,deviceScaleFactor:1,mobile:false});
        await navigate("student/attempts?action=workspace&inline=1&exam="+id);
        await until(()=>inside("doc?.readyState==='complete' && !!doc.querySelector('[data-camera-start]')"),"desktop second attempt preparation");
        await evaluate("Element.prototype.requestFullscreen=window.nativeFullscreen; document.querySelector('#exam-frame').contentDocument.querySelector('#exam-preflight').dataset.fullscreen='true'");
        await inside("doc.querySelector('[data-camera-start]').click()");
        await until(()=>inside(ready),"desktop second attempt first camera acquisition");
        await call("Runtime.evaluate",{userGesture:true,expression:"document.querySelector('#exam-frame').contentDocument.querySelector('button[value=start]').click()"});
        await until(()=>inside("!!doc?.querySelector('#remaining') && document.fullscreenElement===document.querySelector('#exam-frame')"),"desktop native fullscreen survives immediate second start");
        if(await inside("Number(win.sessionStorage.getItem('fixtureStarts'))")!==3)throw Error("expected exactly three POSTs across two attempts and one failure");
        console.log("PASS blocked popup, unresolved fullscreen without activation, retry after HTTP 503, 33s camera ready, transient mute at click, no repeat POST after lost committed response and second immediate start with native desktop fullscreen");
        return;
    }
    if(process.argv.includes("--mobile-camera-start")){
        await call("Runtime.enable");
        ws.addEventListener("message",event=>{
            const {method,params}=JSON.parse(event.data);
            if(method==="Runtime.consoleAPICalled" && params.args[0]?.value==="[exam-start]")
                console.log("preflight stage",params.args[1]?.value);
        });
        await call("Page.addScriptToEvaluateOnNewDocument",{source:`
            let paint, timer;
            window.acquisitions=0;
            window.scene="#555";
            const realPlay=HTMLMediaElement.prototype.play;
            const realFrame=HTMLVideoElement.prototype.requestVideoFrameCallback;
            // Expose a callback API that reports only some frames, as on a throttled compositor.
            HTMLVideoElement.prototype.requestVideoFrameCallback=function(callback){
                return realFrame.call(this,(now,metadata)=>{
                    if(window.suppressCompositor) this.requestVideoFrameCallback(callback);
                    else callback(now,metadata);
                });
            };
            HTMLVideoElement.prototype.play=function(){
                if(!window.allowPlayback)return Promise.reject(new DOMException("fixture","NotAllowedError"));
                return realPlay.call(this);
            };
            navigator.mediaDevices.getUserMedia=async()=>{
                acquisitions++;
                const canvas=document.createElement("canvas");canvas.width=320;canvas.height=240;
                paint=canvas.getContext("2d");
                clearInterval(timer);
                timer=setInterval(()=>{paint.fillStyle=scene;paint.fillRect(0,0,320,240);},80);
                return window.source=canvas.captureStream(12);
            };
        `});
        await call("Emulation.setDeviceMetricsOverride",{width:390,height:844,deviceScaleFactor:1,mobile:true});
        await navigate("student/attempts?action=start&focus=1&inline=1&exam="+id);
        const enabled="!document.querySelector('button[value=start]').disabled";
        const ready="document.querySelector('[data-webcam]').dataset.cameraState==='ready'";
        await until(()=>evaluate("document.readyState==='complete' && !!document.querySelector('[data-camera-start]')"),"required camera preflight");
        await evaluate("document.querySelector('[data-camera-start]').click()");
        await until(()=>evaluate("document.querySelector('[data-camera-start]').textContent.includes('Phát lại') && acquisitions===1 && !("+enabled+")"),"blocked autoplay does not admit");
        await evaluate("window.allowPlayback=true;window.suppressCompositor=true;document.querySelector('[data-camera-start]').click()");
        await until(()=>evaluate(ready+" && "+enabled),"decoded frames without compositor callback enable start");
        await evaluate('window.scene="#000"');
        await pause(1800);
        if(!await evaluate(enabled))throw Error("one brief black episode disabled admission");
        await evaluate('window.scene="#555"');
        await pause(900);
        await evaluate(`(() => {
            const v=document.querySelector("video");
            v.style.position="fixed"; v.style.top="-1000px";
            v.pause();
            window.buttonChanges=[];
            const b=document.querySelector('button[value=start]');
            new MutationObserver(()=>buttonChanges.push(b.disabled)).observe(b,{attributes:true,attributeFilter:["disabled"]});
        })()`);
        await pause(1000);
        await call("Emulation.setDeviceMetricsOverride",{width:844,height:390,deviceScaleFactor:1,mobile:true});
        if(!await evaluate(enabled+" && !buttonChanges.includes(true) && source.active"))throw Error("offscreen/rotation revoked verified camera");
        await evaluate(`(() => {
            const v=document.querySelector("video");
            v.style.cssText="";
            v.scrollIntoView({block:"center",behavior:"instant"});
            return v.play();
        })()`);
        await until(()=>evaluate(`(() => {
            const r=document.querySelector("video").getBoundingClientRect();
            return r.height>0 && r.bottom>0 && r.top<innerHeight;
        })()`),"preview visible again after orientation");
        await pause(700);
        await evaluate("window.scene='#000'");
        await until(()=>evaluate("!("+enabled+") && !("+ready+")"),"persistent unusable visible preview eventually locks start",95);
        await evaluate("window.scene='#555'");
        await until(()=>evaluate(ready+" && "+enabled),"recovery unlocks after usable frames");
        await evaluate("source.getVideoTracks()[0].dispatchEvent(new Event('ended'))");
        await until(()=>evaluate("!source.active && !("+enabled+")"),"ended track invalidates admission");
        await evaluate("document.querySelector('[data-camera-start]').click()");
        await until(()=>evaluate(ready+" && "+enabled+" && acquisitions===2"),"new source after track end");
        await call("Runtime.evaluate",{userGesture:true,expression:`(() => {
            const button=document.querySelector("button[value=start]");
            button.click();button.click();button.click();
        })()`});
        try{await until(()=>evaluate("!!document.querySelector('#remaining')"),"one start reaches real exam");}
        catch(error){
            console.log(await evaluate(`({action:new URL(location.href).searchParams.get("action"),
                status:document.querySelector("#exam-start-status")?.textContent,
                enabled:document.querySelector("button[value=start]")?.disabled===false,
                paper:!!document.querySelector("#exam-client-gate")})`));
            throw error;
        }
        console.log("PASS Edge required-camera start with suppressed callbacks, brief/long black gap, offscreen pause, orientation, autonomy recovery, ended track and repeated clicks");
        return;
    }
    if(process.argv.includes("--mobile-camera")){
        const face=await readFile("scripts/fixtures/astronaut.png");
        const resources=[];
        ws.addEventListener("message",event=>{
            const {method,params}=JSON.parse(event.data);
            if(method==="Network.responseReceived" && /\/mediapipe\/|face-worker/.test(params.response.url)){
                const {url,status,mimeType}=params.response;
                resources.push([new URL(url).pathname.split("/").at(-1),status,mimeType]);
            }
        });
        await call("Page.addScriptToEvaluateOnNewDocument",{source:`
            window.acquisitions=0;
            window.faceStates=[];
            window.workers=0;
            window.longTasks=[];
            if(PerformanceObserver.supportedEntryTypes.includes("longtask"))
                new PerformanceObserver(list=>longTasks.push(...list.getEntries().map(entry=>entry.duration))).observe({type:"longtask"});
            const realWorker=window.Worker;
            window.Worker=class extends realWorker {
                constructor(url){super(url);if(String(url).includes("face-worker")){this.tracked=true;workers++;}}
                terminate(){if(this.tracked){this.tracked=false;workers--;}super.terminate();}
            };
            const bitmap=window.createImageBitmap;
            window.createImageBitmap=(...args)=>window.failBitmap
                ? Promise.reject(new Error("fixture bitmap failure")) : bitmap(...args);
            if(${correct===1}) HTMLVideoElement.prototype.requestVideoFrameCallback=undefined;
            navigator.mediaDevices.getUserMedia=async()=>{
                acquisitions++;
                const img=new Image();img.src=${JSON.stringify("data:image/png;base64,"+face.toString("base64"))};await img.decode();
                const canvas=document.createElement("canvas");canvas.width=384;canvas.height=192;
                const ctx=canvas.getContext("2d");window.scene=1;
                const draw=()=>{ctx.fillStyle=scene<0?"#000":"#444";ctx.fillRect(0,0,384,192);
                    for(let i=0;i<scene;i++)ctx.drawImage(img,145,30,164,164,192*i,0,192,192);};
                draw();window.sceneTimer=setInterval(draw,80);
                return window.source=canvas.captureStream(12);
            };
            const play=HTMLMediaElement.prototype.play;
            HTMLVideoElement.prototype.play=function(){
                if(!window.allowPlayback)return Promise.reject(new DOMException("fixture autoplay block","NotAllowedError"));
                return play.call(this);
            };
            window.addEventListener("DOMContentLoaded",()=>{
                document.querySelector("[data-webcam]")?.addEventListener("face:state",e=>faceStates.push(e.detail.state));
            });
        `});
        await call("Emulation.setDeviceMetricsOverride",{width:390,height:844,deviceScaleFactor:1,mobile:true});
        await navigate("student/attempts?action=take&id="+id);
        await until(()=>evaluate("document.readyState==='complete' && !!document.querySelector('[data-camera-start]')"),"mobile paper");
        await evaluate("document.querySelector('[data-camera-start]').click()");
        try{
            await until(()=>evaluate("document.querySelector('[data-camera-start]').textContent.includes('Phát lại') && acquisitions===1 && source.active"),"blocked autoplay retains source");
        }catch(error){
            console.log(await evaluate("({camera:document.querySelector('[data-camera-status]').textContent,acquisitions:window.acquisitions,source:window.source?.active})"));
            throw error;
        }
        await evaluate("window.allowPlayback=true;document.querySelector('[data-camera-start]').click()");
        await until(()=>evaluate("faceStates.includes('NORMAL') && workers===1"),"decoded preview and real worker face");
        const dir="target/mobile-camera-screenshots";
        await mkdir(dir,{recursive:true});
        for(const [width,height,mobile] of [[390,844,true],[844,390,true],[1280,900,false]]){
            await call("Emulation.setDeviceMetricsOverride",{width,height,deviceScaleFactor:1,mobile});
            await until(()=>evaluate(`(() => {
                const panel=document.querySelector(".exam-camera"), video=panel.querySelector("video");
                const title=panel.querySelector("h2"), question=document.querySelector(".exam-questions").getBoundingClientRect();
                return innerWidth===${width} && document.documentElement.scrollWidth<=innerWidth
                    && title.scrollWidth===title.clientWidth && video.srcObject===source && video.videoWidth>0
                    && getComputedStyle(panel).position==="${mobile?"relative":"fixed"}"
                    && (!${mobile} || (panel.getBoundingClientRect().bottom<=question.top && question.top<innerHeight));
            })()`),"preview layout "+width);
            const picture=await call("Page.captureScreenshot",{format:"png"});
            await writeFile(join(dir,width+"x"+height+".png"),Buffer.from(picture.data,"base64"));
        }
        await evaluate("document.querySelector('[data-camera-toggle]').click();window.failBitmap=true");
        await until(()=>evaluate("workers===0 && faceStates.filter(s=>s==='NORMAL').length>=2"),"CPU fallback real detector after bitmap failure");
        await evaluate("window.scene=-1");
        await pause(5000);
        if(!await evaluate("!faceStates.includes('NO_FACE') && !document.querySelector('#face-state').dataset.faceState && acquisitions===1 && source.active"))
            throw Error("black frame generated a violation or replaced source");
        await evaluate("window.scene=2");
        await until(()=>evaluate("document.querySelector('#face-state').dataset.faceState==='MULTIPLE_FACES'"),"two real faces after black frame recovery");
        await evaluate("document.querySelector('[data-camera-toggle]').click();document.querySelector('video').pause()");
        await until(()=>evaluate("!document.querySelector('video').paused && document.querySelector('#face-state').dataset.faceState==='MULTIPLE_FACES'"),"automatic preview recovery while AI resumes");
        await evaluate("window.scene=0");
        await until(()=>evaluate("document.querySelector('#face-state').dataset.faceState==='NO_FACE'"),"valid scene without faces");
        await call("Emulation.setDeviceMetricsOverride",{width:390,height:844,deviceScaleFactor:1,mobile:true});
        const audioPlay=await call("Runtime.evaluate",{expression:"document.querySelector('audio[data-question-media]').play()",userGesture:true,awaitPromise:true});
        if(audioPlay.exceptionDetails)throw Error("question audio refused playback");
        await until(()=>evaluate("document.querySelector('audio[data-question-media]').currentTime > 0"),"question audio plays");
        await evaluate("const audio=document.querySelector('audio[data-question-media]');audio.currentTime=1");
        await until(()=>evaluate("document.querySelector('audio[data-question-media]').currentTime>=1"),"question audio seek");
        await evaluate("document.querySelector('.answer input[type=radio]').click()");
        await until(()=>evaluate("Number(document.querySelector('.answer [name=revision]').value)>0"),"answer autosaved");
        const timing=await evaluate("({longTasks:longTasks.length,maxLongTaskMs:Math.round(Math.max(0,...longTasks))})");
        await evaluate(`window.addEventListener('pagehide',()=>sessionStorage.setItem('mobileCleanup',
            String(acquisitions===1 && workers===0 && source.getVideoTracks()[0].readyState==='ended')));
            document.querySelector('#confirm').click()`);
        await until(()=>evaluate("sessionStorage.getItem('mobileCleanup')==='true' && !!document.querySelector('button[value=submit]')"),"camera released on leaving paper");
        await evaluate("document.querySelector('button[value=submit]').click()");
        await until(()=>evaluate("!!document.querySelector('[data-exam-ended]')"),"normal submission");
        if(!resources.some(([name,status,mime])=>name.endsWith(".wasm") && status===200 && mime==="application/wasm"))
            throw Error("MediaPipe WASM response MIME");
        console.log("PASS Edge camera playback/recovery, real Worker→CPU fallback, 0/1/2 faces, black-frame exclusion, one video source, compact layout, question audio play/seek, autosave and submit",JSON.stringify({resources,timing}));
        return;
    }
    if(process.argv.includes("--student-exam-lists")){
        const screenshots=join("target","screenshots-student-exam-lists");
        await mkdir(screenshots,{recursive:true});
        for(const width of [390,1280]){
            await call("Emulation.setDeviceMetricsOverride",{width,height:950,deviceScaleFactor:1,mobile:false});
            for(const [route,selector,defaultStatus] of [["schedule",".schedule-list","OPEN"],["attempts",".attempt-list",""]]){
                await navigate("student/"+route);
                await until(()=>evaluate(`location.pathname.endsWith('/${route}') && document.querySelectorAll('${selector} > article').length===9`),route+" cards");
                const layout=await evaluate(`({
                    overflow:document.documentElement.scrollWidth > innerWidth,
                    status:document.querySelector('select[name=status]').value,
                    suggestions:document.querySelector('input[name=q]').list.options.length
                })`);
                if(layout.overflow || layout.status!==defaultStatus || layout.suggestions!==12)throw Error(route+" layout/filter "+JSON.stringify(layout));
                const image=await call("Page.captureScreenshot",{format:"png"});
                await writeFile(join(screenshots,`${route}-${width}.png`),Buffer.from(image.data,"base64"));
                await evaluate(`document.querySelector('input[name=q]').value='kiem tra';document.querySelector('button[name=page][value="2"]').click()`);
                await until(()=>evaluate(`new URLSearchParams(location.search).get('q')==='kiem tra' && document.querySelectorAll('${selector} > article').length===3`),route+" second page with search");
                if(route==="attempts"){
                    await evaluate("document.querySelector('[data-history-dialog]').click()");
                    await until(()=>evaluate("!!document.querySelector('dialog[open]')"),"attempt details dialog");
                }
            }
        }
        console.log("PASS Edge 390/1280, no horizontal overflow, suggestion lists, pagination preserves search and history detail dialog");
        return;
    }
    if(process.argv.includes("--forced-evidence-student")){
        ws.addEventListener("message", event=>{
            const {method,params}=JSON.parse(event.data);
            if(method==="Network.responseReceived" && params.response.url.endsWith("/proctoring/events"))
                console.log("Evidence event HTTP",params.response.status,
                    Object.entries(params.response.headers).find(([name])=>name.toLowerCase()==="x-evidence-result")?.[1]||"");
        });
        await call("Browser.setPermission",{permission:{name:"camera"},setting:"granted",origin:origin.origin});
        await navigate("student/attempts?action=take&id="+id);
        await until(()=>evaluate(`(() => {
            if(document.querySelector('[data-webcam] video')?.videoWidth > 0)return true;
            const start=document.querySelector('[data-camera-start]');
            if(window.examClient && start && !start.hidden && !start.disabled)start.click();
            return false;
        })()`),"decoded fake camera frame");
        if(!await evaluate("document.body.textContent.includes('Lượt thi đã kết thúc theo ngưỡng cảnh báo')")){
            await evaluate(`(() => {
                const canvas=document.createElement('canvas');canvas.width=320;canvas.height=240;
                const paint=canvas.getContext('2d');
                let frame=0;
                setInterval(()=>{paint.fillStyle=(++frame%2===0)?'#333':'#555';paint.fillRect(0,0,320,240);},80);
                const video=document.querySelector('[data-webcam] video');
                video.srcObject=canvas.captureStream(12);
                video.play().catch(()=>{});
            })()`);
        }
        try{await until(()=>evaluate("document.body.textContent.includes('Lượt thi đã kết thúc theo ngưỡng cảnh báo') && !document.querySelector('[data-webcam]')"),"AI forced outcome",300);}
        catch(error){
            console.log(await evaluate("({face:document.querySelector('#face-state')?.textContent, monitor:document.querySelector('#monitor-status')?.textContent})"));
            throw error;
        }
        console.log("PASS Edge fake camera and real AI forced submission");
        return;
    }
    if(process.argv.includes("--forced-evidence-teacher")){
        await navigate("teacher/proctoring/dashboard?examId="+id);
        const link=await until(()=>evaluate(`document.querySelector('a[href*="/proctoring/evidence"][href*="event=${question}"]')?.href`),"Dashboard evidence link");
        await navigate(link);
        await until(()=>evaluate("document.contentType==='image/jpeg' && document.querySelector('img')?.naturalWidth > 0"),"teacher JPEG decoded");
        console.log("PASS Edge Dashboard evidence link opens a decoded JPEG");
        return;
    }
    if(process.argv.includes("--extended-teacher")){
        const screenshotDir="target/extended-proctoring-screenshots";
        await mkdir(screenshotDir,{recursive:true});
        for(const width of [390,1280]){
            await call("Emulation.setDeviceMetricsOverride",{width,height:950,deviceScaleFactor:1,mobile:false});
            await navigate("teacher/exams?id="+question);
            await until(()=>evaluate("!!document.querySelector('select[name=mode_KEYBOARD_SHORTCUT]')"),"Teacher extended policy form");
            const form=await evaluate(`(() => {
                const input=document.querySelector('select[name=mode_KEYBOARD_SHORTCUT]');
                input.scrollIntoView({block:'center',behavior:'instant'});
                return document.documentElement.scrollWidth <= innerWidth;
            })()`);
            if(!form)throw Error("Teacher form overflow at "+width);
            const picture=await call("Page.captureScreenshot",{format:"png"});
            await writeFile(join(screenshotDir,`teacher-settings-${width}.png`),Buffer.from(picture.data,"base64"));
        }
        await navigate("teacher/proctoring/dashboard?examId="+id);
        await until(()=>evaluate("document.body.textContent.includes('Tải lại trang thi')"),"Dashboard shows extended events");
        await evaluate(`[...document.querySelectorAll('td')].find(el=>el.textContent.includes('Tải lại trang thi'))?.scrollIntoView({block:'center',behavior:'instant'})`);
        const dashboard=await call("Page.captureScreenshot",{format:"png"});
        await writeFile(join(screenshotDir,"dashboard-1280.png"),Buffer.from(dashboard.data,"base64"));
        console.log("PASS Edge: Teacher extended policy layout 390/1280 and Dashboard event feed");
        return;
    }
    if(process.argv.includes("--extended-warning")){
        const route="student/attempts?action=take&id="+id;
        const screenshotDir="target/extended-proctoring-screenshots";
        await mkdir(screenshotDir,{recursive:true});
        const ready=()=>evaluate("!!window.examClient && !!document.querySelector('form.answer') && !!document.querySelector('script[src*=browser-proctoring]')");
        await navigate(route);
        await until(ready,"guarded exam content");
        await until(()=>evaluate("document.querySelector('#contact-status')?.dataset.state === 'online'"),"guarded heartbeat connected");
        await evaluate("document.querySelector('form.answer input[name=option][value=\"1\"]').click()");
        await until(()=>evaluate("document.querySelector('.answer-foot')?.dataset.footState === 'saved'"),"guarded autosave acknowledged");
        const originalRemaining=await evaluate("Number(document.querySelector('#remaining').dataset.seconds)");
        const duplicate=await call("Target.createTarget",{url:new URL(route,origin).href,background:true});
        const {sessionId}=await call("Target.attachToTarget",{targetId:duplicate.targetId,flatten:true});
        await until(async()=>{
            const r=await call("Runtime.evaluate",{expression:"document.querySelector('#exam-client-status')?.textContent.includes('phiên khác') && !document.querySelector('form.answer')",returnByValue:true},sessionId);
            return r.result.value;
        },"second Edge tab blocked before paper/AI");
        await call("Target.closeTarget",{targetId:duplicate.targetId});
        await call("Page.bringToFront");
        await until(()=>evaluate("document.querySelector('#exam-client-gate')?.hidden === true"),"primary still active");
        if(await evaluate("!!document.querySelector('#attempt-ai-reminder[open]')"))
            await evaluate("document.querySelector('#dismiss-ai-reminder').click()");
        const shortcut=await evaluate(`(() => {
            const form = document.querySelector('form.answer');
            let sent = [];
            for (const [key,repeat] of [['p',true],['c',false],['r',false]])
                sent.push(form.dispatchEvent(new KeyboardEvent('keydown',{key,ctrlKey:true,bubbles:true,cancelable:true,repeat})));
            return sent.join(',');
        })()`);
        if(shortcut!=="true,true,true")throw Error("Unexpected shortcut filtering: "+shortcut);
        await evaluate(`window.trustedPrintShortcut=false;
            document.addEventListener('keydown',e=>{if(e.ctrlKey && e.key==='p') window.trustedPrintShortcut=e.isTrusted && e.defaultPrevented;},{once:true})`);
        await call("Input.dispatchKeyEvent",{type:"rawKeyDown",key:"p",code:"KeyP",modifiers:2,windowsVirtualKeyCode:80});
        await call("Input.dispatchKeyEvent",{type:"keyUp",key:"p",code:"KeyP",modifiers:2,windowsVirtualKeyCode:80});
        if(!await evaluate("window.trustedPrintShortcut"))throw Error("Edge did not deliver a cancelable Ctrl+P to the page");
        const warning=()=>evaluate("document.querySelector('#attempt-warning[open]')?.textContent");
        await until(async()=>/phím tắt/i.test(await warning()??""),"shortcut warning popup");
        for(const width of [390,1280]){
            await call("Emulation.setDeviceMetricsOverride",{width,height:900,deviceScaleFactor:1,mobile:false});
            const picture=await call("Page.captureScreenshot",{format:"png"});
            await writeFile(join(screenshotDir,`warning-${width}.png`),Buffer.from(picture.data,"base64"));
        }
        for(let n=1;n<=3;n++){
            const previous=await evaluate("performance.timeOrigin");
            await call("Page.reload",{ignoreCache:true});
            await until(()=>evaluate("performance.timeOrigin !== "+previous),"new document after reload "+n);
            await until(ready,"guarded paper restored after reload "+n);
            if(!await evaluate("document.querySelector('form.answer input[name=option][value=\"1\"]').checked"))throw Error("Saved answer missing after reload");
            if(await evaluate("Number(document.querySelector('#remaining').dataset.seconds)")>originalRemaining)
                throw Error("Server deadline increased after reload");
            await until(()=>evaluate("performance.getEntriesByType('resource').some(e=>new URL(e.name).pathname.endsWith('/proctoring/events'))"),"reload report "+n);
        }
        await until(async()=>/tải lại/i.test(await warning()??""),"third reload raises official warning after acknowledging pending message",20)
            .catch(async()=>{
                await evaluate("document.querySelector('#dismiss-warning')?.click()");
                await until(async()=>/tải lại/i.test(await warning()??""),"third reload official warning");
            });
        console.log("PASS Edge "+(headful?"headful":"headless")+": guarded primary/second tab, trusted Ctrl+P, autosave, deadline and real Navigation Timing reload");
        await call("Page.navigate",{url:"about:blank"});
        await pause(500);
        return;
    }
    if(examRuntime){
        const devReplay=process.env.EXAM_RUNTIME_ASSETS_DEV==="1";
        console.log("RUNTIME Edge "+(headful?"headful":"headless")+", "+(devReplay?"DEV assets with isolated attempt backend":"isolated WAR and DB"));
        const browserOrigin=devReplay ? new URL("http://127.0.0.1:18080/online-exam/") : origin;
        const stale=new Map(await Promise.all(["css/attempt-focus.css","js/attempt-contact.js","js/browser-proctoring.js"].map(async file=>[
            file,await readFile("target/exam-runtime-stale/"+file.split("/").at(-1))
        ])));
        const cached=[];
        await call("Runtime.enable");
        await call("Log.enable");
        ws.addEventListener("message",async event=>{
            const {method,params:p}=JSON.parse(event.data);
            if(method==="Network.responseReceived"){
                const url=new URL(p.response.url);
                if(url.origin===browserOrigin.origin && (p.type==="Document" || /\/assets\/(css|js)\//.test(url.pathname))){
                    const header=name=>Object.entries(p.response.headers).find(([key])=>key.toLowerCase()===name)?.[1];
                    console.log("NETWORK",JSON.stringify({path:url.pathname,revision:url.searchParams.get("v"),status:p.response.status,
                        mime:p.response.mimeType,cache:header("cache-control")??null,csp:header("content-security-policy")??null,disk:p.response.fromDiskCache}));
                }
            }else if(method==="Runtime.exceptionThrown"){
                console.log("CONSOLE exception",p.exceptionDetails.exception?.className??p.exceptionDetails.text);
            }else if(method==="Log.entryAdded" && p.entry.level==="error"){
                const url=p.entry.url && new URL(p.entry.url,browserOrigin);
                const workerDiagnostic=p.entry.source==="worker" ? p.entry.text.split("\n")[0].slice(0,160) : "";
                console.log("CONSOLE error",p.entry.source,url?.origin===browserOrigin.origin?url.pathname:"",workerDiagnostic);
            }else if(method==="Fetch.requestPaused"){
                const url=new URL(p.request.url);
                try{
                    const path=url.pathname.replace(browserOrigin.pathname,"");
                    const resource=stale.get(path.replace(/^assets\//,""));
                    if(resource && !url.search){
                        cached.push(path);
                        await call("Fetch.fulfillRequest",{requestId:p.requestId,responseCode:200,
                            responseHeaders:[{name:"Content-Type",value:path.endsWith(".css")?"text/css":"text/javascript"},
                                {name:"Cache-Control",value:"max-age=3600"}],body:resource.toString("base64")});
                    }else if(devReplay && (path==="student/attempts" || path.startsWith("student/proctoring/"))){
                        const response=await fetch(new URL(path+url.search,origin),{
                            method:p.request.method,redirect:"manual",headers:{
                                Cookie:"JSESSIONID="+fixtureCookie,
                                ...(p.request.method==="POST"?{"Content-Type":"application/x-www-form-urlencoded"}:{})
                            },body:p.request.postData
                        });
                        const responseHeaders=[...response.headers].filter(([name])=>
                            /^(content-type|cache-control|content-security-policy|location|x-attempt-state|x-warning-.+)$/.test(name))
                            .map(([name,value])=>({name,value}));
                        await call("Fetch.fulfillRequest",{requestId:p.requestId,responseCode:response.status,responseHeaders,
                            body:Buffer.from(await response.arrayBuffer()).toString("base64")});
                    }else await call("Fetch.continueRequest",{requestId:p.requestId});
                }catch{
                    await call("Fetch.failRequest",{requestId:p.requestId,errorReason:"Failed"}).catch(()=>{});
                }
            }
        });
        await call("Fetch.enable",{patterns:[
            {urlPattern:browserOrigin.href+"assets/css/*"},{urlPattern:browserOrigin.href+"assets/js/*"},
            ...(devReplay?[{urlPattern:browserOrigin.href+"student/*"}]:[])
        ]});
        await call("Browser.setPermission",{permission:{name:"camera"},setting:"granted",origin:browserOrigin.origin});
        await call("Page.navigate",{url:new URL("student/attempts?action=take&focus=1&id="+id,browserOrigin).href});
        await until(()=>evaluate("document.readyState==='complete' && !!document.querySelector('[data-webcam] video')"),"runtime paper");
        const versioned=await evaluate("!!new URL(document.querySelector('link[href*=attempt-focus]').href).searchParams.get('v')");
        const screenshotDir="target/screenshots-exam-runtime";
        await mkdir(screenshotDir,{recursive:true});
        async function shot(name){
            const {data}=await call("Page.captureScreenshot",{format:"png"});
            await writeFile(join(screenshotDir,name+".png"),Buffer.from(data,"base64"));
        }
        if(versioned){
            await evaluate(`(() => {
                window.cameraEnds=0;
                const panel=document.querySelector("[data-webcam]");
                panel.addEventListener("webcam:permission-end",()=>cameraEnds++);
                window.realCamera=navigator.mediaDevices.getUserMedia.bind(navigator.mediaDevices);
                navigator.mediaDevices.getUserMedia=()=>new Promise((_,reject)=>{window.denyCamera=reject;});
                panel.querySelector("[data-camera-start]").click();
            })()`);
            await until(()=>evaluate("document.querySelector('[data-camera-status]').textContent.includes('kiểm tra lời nhắc')"),"pending permission hint");
            await evaluate("denyCamera(new DOMException('fixture','NotAllowedError'))");
            await until(()=>evaluate("cameraEnds===1 && !document.querySelector('[data-camera-start]').disabled"),"denied request released");
            await evaluate(`(() => {
                navigator.mediaDevices.getUserMedia=realCamera;
                const video=document.querySelector("video");
                window.realFrame=video.requestVideoFrameCallback.bind(video);
                video.requestVideoFrameCallback=()=>1;
                document.querySelector("[data-camera-start]").click();
            })()`);
            await until(()=>evaluate("document.querySelector('[data-camera-status]').textContent.includes('chờ khung hình')"),"permission granted but no frame");
            await until(()=>evaluate("cameraEnds===2 && !document.querySelector('video').srcObject && !document.querySelector('[data-camera-start]').disabled"),"frame timeout released track and permission guard",180);
            await evaluate("document.querySelector('video').requestVideoFrameCallback=realFrame;document.querySelector('[data-camera-start]').click()");
            const frame=await until(()=>evaluate(`(() => {
                const video=document.querySelector("video"), track=video.srcObject?.getVideoTracks()[0];
                const frames=video.getVideoPlaybackQuality().totalVideoFrames;
                return frames>1 && video.videoWidth>0 && video.videoHeight>0 && track?.readyState==="live"
                    && {width:video.videoWidth,height:video.videoHeight,frames,track:track.readyState};
            })()`),"decoded real Edge fake-device frames");
            console.log("PASS permission pending, denial, frame timeout, retry",frame);
            await until(()=>evaluate("!!document.querySelector('#face-state')?.dataset.faceState"),"versioned worker receives frames",200);
        }
        const geometry = () => evaluate(`(() => {
            const get=selector=>{
                const n=document.querySelector(selector),r=n.getBoundingClientRect();
                return {position:getComputedStyle(n).position,top:Math.round(r.top),bottom:Math.round(r.bottom),
                    left:Math.round(r.left),right:Math.round(r.right)};
            };
            const grid=document.querySelector(".q-nav");
            return {header:get("[data-exam-header]"),nav:get(".exam-navigator"),camera:get(".exam-camera"),
                keyDisplay:getComputedStyle(document.querySelector(".exam-nav-key")).display,
                gridOverflow:grid.scrollWidth-grid.clientWidth,
                contact:document.querySelector("#contact-status").textContent,
                monitor:document.querySelector("#monitor-status").textContent,
                innerWidth,scrollWidth:document.documentElement.scrollWidth};
        })()`);
        for(const width of [390,768,1280]){
            await call("Emulation.setDeviceMetricsOverride",{width,height:850,deviceScaleFactor:1,mobile:false});
            await evaluate("document.querySelector('main').scrollTop=0;window.scrollTo(0,0)");
            await pause(180);
            const top=await geometry();
            const label=devReplay?"dev":versioned?"fixed":"stale";
            if(width!==768)await shot(label+"-"+width+"-top");
            await evaluate("document.querySelector('main').scrollTop=999999;window.scrollTo(0,999999)");
            await pause(180);
            const end=await geometry();
            if(width!==768)await shot(label+"-"+width+"-scrolled");
            console.log("GEOMETRY",width,JSON.stringify({top,end}));
            if(versioned && (end.header.position!=="sticky" || end.header.top>top.header.top+2 || end.header.top<0
                || end.nav.position!=="sticky" || end.camera.position!==(width>900?"fixed":"relative")
                || (width>900 && Math.abs(end.camera.top-top.camera.top)>2)
                || end.keyDisplay!=="flex" || end.gridOverflow>1 || end.scrollWidth>end.innerWidth || end.camera.right>end.innerWidth))
                throw Error("runtime geometry "+width);
            if(!versioned && width===1280 && (end.camera.position==="fixed" || end.nav.position==="sticky"))
                throw Error("stale asset fixture did not reproduce the mismatch");
        }
        if(versioned){
            if(cached.length)throw Error("versioned page reused stale bare asset");
            await evaluate(`Promise.all(["css/attempt-focus.css","js/attempt-contact.js","js/browser-proctoring.js"]
                .map(file=>fetch("../assets/"+file,{cache:"force-cache"}).then(r=>r.text())))`);
            if(cached.length!==stale.size)throw Error("stale bare asset seed missing");
            const enter=await call("Runtime.evaluate",{expression:"document.documentElement.requestFullscreen().then(()=>!!document.fullscreenElement)",awaitPromise:true,userGesture:true,returnByValue:true});
            if(!enter.result.value || (await geometry()).camera.position!=="fixed")throw Error("fullscreen runtime");
            await evaluate("document.scrollTop=0;document.querySelector('main').scrollTop=0");
            await call("Page.reload");
            await until(()=>evaluate("document.readyState==='complete' && !!new URL(document.querySelector('link[href*=attempt-focus]').href).searchParams.get('v')"),"reload assets");
            if(cached.length!==stale.size || (await geometry()).camera.position!=="fixed")throw Error("reload picked stale CSS/JS");
            if(!devReplay){
                const signedOut=await evaluate(`(async()=>{
                    const csrf=document.querySelector('#timeout').elements.csrf.value;
                    const response=await fetch('../logout',{method:'POST',body:new URLSearchParams({csrf})});
                    return response.redirected;
                })()`);
                if(!signedOut)throw Error("logout rejected");
                await navigate("login");
                await until(()=>evaluate("!!document.querySelector('input[type=password]')"),"fresh login page");
                await evaluate("document.querySelector('input[name=email]').value='student@subject.invalid';document.querySelector('input[type=password]').value="+JSON.stringify(password)+";document.querySelector('input[name=email]').form.requestSubmit()");
                await until(()=>evaluate("location.pathname.endsWith('/account')"),"fresh login");
                await navigate("student/attempts?action=take&focus=1&id="+id);
                await until(()=>evaluate("document.readyState==='complete' && getComputedStyle(document.querySelector('.exam-camera')).position==='fixed'"),"new session runtime");
                console.log("PASS logout and new login retained the correct runtime");
            }
            console.log("PASS versioned assets bypass stale CSS/JS, computed geometry and fullscreen survive");
        }else console.log("PASS reproduced mixed-release UI using prior assets under unversioned URLs",cached);
        return;
    }
    if(process.argv.includes("--exam-compact-ui")){
        await navigate("student/attempts?action=take&focus=1&id="+id);
        await until(()=>evaluate("document.readyState==='complete' && !!document.querySelector('.answer')"),"exam paper");
        const compact=await evaluate("!!document.querySelector('[data-exam-header]')");
        const dir="target/screenshots-exam-compact";
        await mkdir(dir,{recursive:true});
        for(const width of [390,768,1280]){
            await call("Emulation.setDeviceMetricsOverride",{width,height:850,deviceScaleFactor:1,mobile:false});
            if(!await evaluate("document.documentElement.scrollWidth<=innerWidth"))throw Error("horizontal overflow "+width);
            if(compact){
                await evaluate(`(() => {
                    const nav=document.querySelector('.exam-navigator');
                    if (!nav.open) nav.querySelector('summary').click();
                    if (!nav.open || nav.querySelectorAll('.q-pill').length!==${question})throw Error('navigation size');
                    if (${question}>1)nav.querySelector('.q-pill:last-child').click();
                })()`);
                if(question>1){
                    await until(()=>evaluate("document.querySelector('.q-pill:last-child').getAttribute('aria-current')==='location'"),"last question active");
                    const geometry=await evaluate(`(() => {
                        const h=document.querySelector('[data-exam-header]').getBoundingClientRect();
                        const q=[...document.querySelectorAll('.answer')].at(-1).getBoundingClientRect();
                        return {top:h.top,bottom:h.bottom,questionTop:q.top,questionBottom:q.bottom,height:innerHeight};
                    })()`);
                    if(geometry.top<-1 || geometry.bottom>=geometry.questionBottom || geometry.questionBottom>geometry.height+1)
                        throw Error("sticky header or last question placement "+width+"px "+JSON.stringify(geometry));
                }
            }else if(question>1) await evaluate("window.scrollTo(0,document.documentElement.scrollHeight)");
            if(question>1 && width!==768){
                const {data}=await call("Page.captureScreenshot",{format:"png"});
                await writeFile(join(dir,(compact?"after-":"before-")+width+".png"),Buffer.from(data,"base64"));
            }
        }
        if(!compact)return;
        await evaluate(`(() => {
            const send=window.fetch.bind(window);
            window.fetch=(...args)=>args[0]==="attempts" ? Promise.reject(TypeError("offline fixture")) : send(...args);
            document.querySelector('.answer [name=option]').click();
        })()`);
        await until(()=>evaluate("document.querySelector('.q-pill').dataset.saveState==='failed' && document.querySelector('.exam-progress').textContent.includes('0 đã lưu')"),"failed save is not counted");
        await call("Page.reload");
        await until(()=>evaluate("document.querySelector('.q-pill')?.dataset.saveState==='pending' && document.querySelector('.answer [name=option]').checked"),"recovered draft is pending");
        await evaluate("document.querySelector('.answer button').click()");
        await until(()=>evaluate("document.querySelector('.q-pill').dataset.saveState==='saved' && document.querySelector('.exam-progress').textContent.includes('1 đã lưu')"),"confirmed retry");
        await call("Page.reload");
        await until(()=>evaluate("document.querySelector('.q-pill')?.dataset.saveState==='saved' && document.querySelector('#contact-status')?.dataset.state==='online'"),"saved state and heartbeat after reload");
        await evaluate("window.dispatchEvent(new Event('offline'))");
        await until(()=>evaluate("document.querySelector('#contact-status')?.dataset.state==='problem'"),"compact offline notice");
        await evaluate("window.dispatchEvent(new Event('online'))");
        await until(()=>evaluate("document.querySelector('#contact-status')?.dataset.state==='online' && document.querySelector('.q-pill')?.dataset.saveState==='saved'"),"heartbeat reconnect preserved confirmed answer");
        console.log("PASS compact exam 390/768/1280, "+question+" questions, confirmed saved vs failed/restored pending, heartbeat reconnect");
        return;
    }
    if(examViewport){
        const phase=process.env.EXAM_VIEWPORT_TEST || "after";
        const shotDir="target/screenshots-exam-viewport";
        await mkdir(shotDir,{recursive:true});
        await call("Browser.setPermission",{permission:{name:"camera"},setting:"granted",origin:origin.origin});
        await call("Page.addScriptToEvaluateOnNewDocument",{source:`
            window.vpCameraCalls=0;
            const origCam=navigator.mediaDevices.getUserMedia.bind(navigator.mediaDevices);
            navigator.mediaDevices.getUserMedia=(...a)=>{vpCameraCalls++;return origCam(...a);};
            window.vpWorkers=0;
            const OrigW=window.Worker;
            window.Worker=class extends OrigW{
                constructor(u,...a){super(u,...a);vpWorkers++;}
                terminate(){vpWorkers--;super.terminate();}
            };
        `});
        await navigate("student/attempts?action=take&focus=1&id="+id);
        await until(()=>evaluate("document.readyState==='complete' && !!document.querySelector('[data-exam-header]') && document.querySelector('#contact-status')?.dataset.state==='online'"),"viewport paper ready");
        await evaluate("document.querySelector('[data-camera-start]')?.click()");
        await until(()=>evaluate("document.querySelector('[data-webcam] video')?.videoWidth>0 && !!document.querySelector('#face-state')?.dataset.faceState"),"viewport camera and AI ready",220);
        if(question===20){
            for(let idx=0;idx<8;idx++){
                await evaluate(`(() => {
                    const f=document.querySelectorAll('form.answer')[${idx}];
                    const opt=f.querySelectorAll('input[name=option]')[1] || f.querySelector('input[name=option]');
                    opt.click();
                })()`);
            }
            await until(()=>evaluate("document.querySelectorAll('.q-pill[data-save-state=saved]').length===8"),"8/20 saved");
        }
        const inspect = () => evaluate(`(() => {
            const box = el => {
                if(!el)return null;
                const r=el.getBoundingClientRect(), cs=getComputedStyle(el);
                return {top:Math.round(r.top),bottom:Math.round(r.bottom),left:Math.round(r.left),right:Math.round(r.right),
                    width:Math.round(r.width),height:Math.round(r.height),position:cs.position,overflowY:cs.overflowY,display:cs.display};
            };
            const overlap = (a,b) => a && b && a.left < b.right - 1 && a.right > b.left + 1 && a.top < b.bottom - 1 && a.bottom > b.top + 1;
            const mainEl=document.querySelector('main');
            const headerEl=document.querySelector('[data-exam-header]');
            const navEl=document.querySelector('.exam-navigator');
            const qNavEl=document.querySelector('.q-nav');
            const qsEl=document.querySelector('.exam-questions');
            const camEl=document.querySelector('.exam-camera');
            const timerEl=document.querySelector('.timer-pill');
            const submitEl=document.querySelector('#confirm');
            const pills=[...document.querySelectorAll('.q-nav .q-pill')];
            const p0=pills[0]?.getBoundingClientRect();
            const uniformPills=pills.every(p=>{const r=p.getBoundingClientRect();return Math.abs(r.height-p0.height)<=1 && Math.abs(r.width-p0.width)<=2;});
            const keys=[...document.querySelectorAll('.exam-nav-key span')].map(s=>s.getBoundingClientRect());
            let legendGapOk=keys.length>=4;
            for(let i=0;i<keys.length;i++){
                for(let j=i+1;j<keys.length;j++){
                    const sameRow=Math.abs(keys[i].top-keys[j].top)<4;
                    if(sameRow && Math.min(Math.abs(keys[j].left-keys[i].right),Math.abs(keys[i].left-keys[j].right))<2) legendGapOk=false;
                }
            }
            const lastFoot=box([...document.querySelectorAll('.answer .answer-foot')].at(-1));
            const main=box(mainEl), header=box(headerEl), nav=box(navEl), questions=box(qsEl), camera=box(camEl);
            const timer=box(timerEl), submit=box(submitEl);
            return {
                viewport:{width:innerWidth,height:innerHeight,docScrollWidth:document.documentElement.scrollWidth,docScrollHeight:document.scrollingElement.scrollHeight,docClientHeight:document.scrollingElement.clientHeight},
                main:{...main,clientHeight:mainEl.clientHeight,scrollHeight:mainEl.scrollHeight,scrollTop:Math.round(mainEl.scrollTop)},
                header,
                timerVisible:!!timer && timer.top>=0 && timer.bottom<=innerHeight && timer.left>=0 && timer.right<=innerWidth,
                submitVisible:!!submit && submit.top>=0 && submit.bottom<=innerHeight && submit.left>=0 && submit.right<=innerWidth,
                monitorHeight:Math.round(document.querySelector('#monitor')?.getBoundingClientRect().height ?? 0),
                nav:{...nav,open:!!navEl?.open,hasProgressBar:!!document.querySelector('[data-nav-fill]'),progressWidth:document.querySelector('[data-nav-fill]')?.style.width ?? null,uniformPills,legendGapOk},
                qNav:qNavEl?{clientHeight:qNavEl.clientHeight,scrollHeight:qNavEl.scrollHeight,gridOverflow:qNavEl.scrollWidth-qNavEl.clientWidth}:null,
                questions,
                camera:{...camera,overlapsQuestions:overlap(camera,questions),overlapsNav:overlap(camera,nav),overlapsLastFoot:overlap(camera,lastFoot)},
                lastFoot
            };
        })()`);
        const viewports=[[390,844],[768,900],[1280,900],[1920,1080]];
        for(const [width,height] of viewports){
            await call("Emulation.setDeviceMetricsOverride",{width,height,deviceScaleFactor:1,mobile:false});
            await pause(180);
            if(question===20){
                await evaluate("document.querySelectorAll('form.answer')[8]?.scrollIntoView({block:'start'})");
            }else{
                await evaluate("document.querySelector('main').scrollTop=0");
            }
            await pause(180);
            const mid=await inspect();
            console.log(`VIEWPORT_METRICS phase=${phase} q=${question} ${width}x${height} mid=`+JSON.stringify(mid));
            if(question===20){
                const {data}=await call("Page.captureScreenshot",{format:"png"});
                await writeFile(join(shotDir,`${phase}-${width}.png`),Buffer.from(data,"base64"));
            }else if(question===100 && width===1280){
                const {data}=await call("Page.captureScreenshot",{format:"png"});
                await writeFile(join(shotDir,`${phase}-100q-1280.png`),Buffer.from(data,"base64"));
            }
            await evaluate("document.querySelector('main').scrollTop=999999");
            await pause(180);
            const end=await inspect();
            if(question===20 && (width===390 || width===1280)){
                const {data}=await call("Page.captureScreenshot",{format:"png"});
                await writeFile(join(shotDir,`${phase}-${width}-bottom.png`),Buffer.from(data,"base64"));
            }
            if(phase==="after"){
                if(mid.viewport.docScrollWidth>width || end.viewport.docScrollWidth>width)
                    throw Error(`Horizontal overflow at ${width}px q=${question}`);
                if(mid.main.bottom<height-2 || mid.main.clientHeight<height-2 || mid.viewport.docScrollHeight>height+2)
                    throw Error(`Main viewport height cutoff at ${width}x${height} q=${question}: `+JSON.stringify(mid.main));
                if(mid.questions.overflowY!=="visible")
                    throw Error(`Unexpected nested scrollbar on .exam-questions at ${width}px`);
                if(end.header.position!=="sticky" || end.header.top<0 || end.header.top>12 || !end.timerVisible || !end.submitVisible)
                    throw Error(`Sticky header/controls failed at ${width}px: `+JSON.stringify(end));
                if(mid.camera.position!==(width>900?"fixed":"relative")
                    || (width>900 && end.camera.top!==mid.camera.top))
                    throw Error(`Unexpected camera position at ${width}px`);
                if(width>=1280){
                    if(mid.nav.width<220 || mid.nav.width>264)
                        throw Error(`Sidebar width out of 220-260px target at ${width}px: ${mid.nav.width}`);
                    const minQWidth=width===1280?920:1240;
                    if(mid.questions.width<minQWidth)
                        throw Error(`Question area too narrow at ${width}px: ${mid.questions.width}`);
                    if(!mid.nav.hasProgressBar || !mid.nav.uniformPills || !mid.nav.legendGapOk || mid.qNav.gridOverflow>1)
                        throw Error(`Navigator polish check failed at ${width}px: `+JSON.stringify(mid.nav));
                    if(question===20 && mid.nav.progressWidth!=="40%")
                        throw Error(`Expected 40% progress bar on 8/20 saved, got ${mid.nav.progressWidth}`);
                    if(Math.abs(mid.camera.left-mid.nav.left)>4 || mid.camera.right>mid.questions.left || mid.camera.overlapsQuestions || mid.camera.overlapsNav)
                        throw Error(`Desktop camera placement/overlap failed at ${width}px q=${question}: `+JSON.stringify(mid.camera));
                    if(question===100 && mid.qNav.scrollHeight<=mid.qNav.clientHeight)
                        throw Error(`100-question sidebar q-nav did not cap height and scroll: `+JSON.stringify(mid.qNav));
                }else{
                    if(end.camera.overlapsLastFoot)
                        throw Error(`Mobile/tablet camera covered last question controls at ${width}px: `+JSON.stringify({cam:end.camera,foot:end.lastFoot}));
                }
            }
        }
        if(phase==="after" && question===20){
            await call("Emulation.setDeviceMetricsOverride",{width:1280,height:900,deviceScaleFactor:1,mobile:false});
            // Verify active pill state is independent of save state (Q9 is empty + current, Q1 is saved + not current)
            await evaluate("document.querySelectorAll('.q-nav .q-pill')[8].click()");
            await until(()=>evaluate("document.querySelectorAll('.q-nav .q-pill')[8].getAttribute('aria-current')==='location' && document.querySelectorAll('.q-nav .q-pill')[8].dataset.saveState==='empty' && document.querySelectorAll('.q-nav .q-pill')[0].dataset.saveState==='saved' && !document.querySelectorAll('.q-nav .q-pill')[0].hasAttribute('aria-current')"),"active question state independent of save state");
            // Verify fullscreen utilizes 100% viewport height and preserves Warning Popup top layer + single MediaStream/Worker
            const fsOk=await call("Runtime.evaluate",{expression:"document.documentElement.requestFullscreen().then(()=>!!document.fullscreenElement)",userGesture:true,awaitPromise:true,returnByValue:true});
            if(!fsOk.result.value) throw Error("Fullscreen request failed");
            await pause(150);
            const fsMetrics=await inspect();
            if(fsMetrics.main.bottom<900-2 || fsMetrics.camera.overlapsQuestions)
                throw Error("Fullscreen viewport metrics failed: "+JSON.stringify(fsMetrics));
            const modalAndStreamOk=await evaluate(`(() => {
                const cam=document.querySelector('.exam-camera'), video=cam.querySelector('video'), stream=video.srcObject;
                const dialog=document.querySelector('#attempt-warning');
                dialog.hidden=false; dialog.showModal();
                const camRect=cam.getBoundingClientRect();
                const topLayer=dialog.matches(':modal') && !cam.contains(document.elementFromPoint(camRect.left+8,camRect.top+8));
                dialog.close(); dialog.hidden=true;
                cam.querySelector('[data-camera-toggle]').click();
                const collapsedOk=cam.hasAttribute('data-collapsed') && video.srcObject===stream;
                cam.querySelector('[data-camera-toggle]').click();
                return topLayer && collapsedOk && vpCameraCalls===1 && vpWorkers===1 && video.srcObject===stream;
            })()`);
            if(!modalAndStreamOk) throw Error("Modal top-layer or single MediaStream/Worker invariant failed");
            await evaluate("document.fullscreenElement ? document.exitFullscreen().then(()=>true) : true");
        }
        return;
    }
    if(process.argv.includes("--question-media-upload")){
        await navigate("teacher/questions/new");
        await until(()=>evaluate("document.readyState==='complete' && !!document.querySelector('.exam-toast')"),"upload form");
        await evaluate(`(() => {
            const f=document.querySelector("form[data-crud-write]");
            const a=f.elements.questionAudio;
            const choose=blob=>{
                const dt=new DataTransfer();dt.items.add(new File([blob],"fixture.wav",{type:"audio/wav"}));
                a.files=dt.files;a.dispatchEvent(new Event("change",{bubbles:true}));
            };
            choose(new Uint8Array(20*1024*1024+1));
            if(!a.validationMessage.includes("20 MB"))throw Error("missing browser audio validation");
            const wav=new Uint8Array(46);
            const header=new DataView(wav.buffer);
            for(const [at,text] of [[0,"RIFF"],[8,"WAVEfmt "],[36,"data"]])wav.set(new TextEncoder().encode(text),at);
            for(const [offset,value] of [[4,38],[16,16],[24,8000],[28,8000],[40,2]])header.setUint32(offset,value,true);
            for(const [offset,value] of [[20,1],[22,1],[32,1],[34,8]])header.setUint16(offset,value,true);
            choose(wav);
            f.elements.bank.value="1";
            f.elements.content.value="Upload response recovery fixture";
            f.querySelectorAll('[name=option]')[0].value="First";
            f.querySelectorAll('[name=option]')[1].value="Second";
            f.querySelector('[name=correct]').checked=true;
            const request=window.fetch.bind(window), timeout=AbortSignal.timeout.bind(AbortSignal);
            AbortSignal.timeout=ms=>{window.fixtureUploadTimeout=ms;return timeout(ms);};
            window.fetch=async(url,options)=>{
                if(options?.method?.toUpperCase()==="POST"){
                    const postCount=Number(sessionStorage.getItem("uploadFixturePost")||0)+1;
                    sessionStorage.setItem("uploadFixturePost",String(postCount));
                    sessionStorage.setItem("uploadFixtureTimeout",String(window.fixtureUploadTimeout));
                    const response=await request(url,options);
                    if(response.status===204)throw new DOMException("Simulated lost upload response","TimeoutError");
                    return response;
                }
                return request(url,options);
            };
            f.querySelector(".btn-primary").click();
            if(!f.querySelector(".btn-primary").textContent.includes("Đang tải lên"))throw Error("missing upload state");
            return true;
        })()`);
        await until(()=>evaluate("location.pathname.endsWith('/questions/detail') && document.querySelector('main')?.textContent.includes('Đã lưu thay đổi.')"),"upload acknowledged through GET receipt");
        if(!await evaluate("sessionStorage.getItem('uploadFixturePost')==='1' && sessionStorage.getItem('uploadFixtureTimeout')==='120000'"))
            throw Error("unexpected timeout budget or duplicate POST");
        console.log("PASS Edge audio limit, uploading state, 120s budget and GET recovery after simulated lost upload response (one POST)");
        return;
    }
    if(process.argv.includes("--question-media")){
        await navigate("student/attempts?action=take&id="+id);
        await until(()=>evaluate("document.querySelector('.answer img')?.naturalWidth===2 && !!document.querySelector('.answer audio')"),"question image decoded");
        await evaluate("document.querySelector('.answer audio').load();true");
        await until(()=>evaluate("document.querySelector('.answer audio').duration>0"),"question WAV decoded");
        const mediaDir="target/screenshots-question-media";
        await mkdir(mediaDir,{recursive:true});
        const mode=process.env.QUESTION_MEDIA_STORAGE==="S3"?"s3":"local";
        if(mode==="s3"){
            await evaluate(`(() => {
                const now = Date.now;
                const audio = document.querySelector('.answer audio');
                audio.currentTime = 0.05;
                Date.now = () => now() + 91000;
                try { audio.dispatchEvent(new Event('seeking')); }
                finally { Date.now = now; }
                return true;
            })()`);
            await until(()=>evaluate("(() => {const a=document.querySelector('.answer audio');return new URL(a.src).searchParams.has('mediaRefresh') && a.duration>0 && Math.abs(a.currentTime-0.05)<0.02})()"),"renewed audio restores seek position");
            console.log("PASS Edge renews stale question audio through its authorized endpoint and retains seek position");
        }
        for(const width of [390,1280]){
            await call("Emulation.setDeviceMetricsOverride",{width,height:900,deviceScaleFactor:1,mobile:width===390});
            await until(()=>evaluate(`innerWidth===${width} && document.documentElement.scrollWidth<=${width}`),"responsive media paper");
            const {data}=await call("Page.captureScreenshot",{format:"png"});
            await writeFile(join(mediaDir,mode+"-"+width+".png"),Buffer.from(data,"base64"));
        }
        console.log("PASS Edge decoded question image and audio");
        return;
    }
    if(process.argv.includes("--focus-before") || process.argv.includes("--focus-window")){
        const dir=process.argv.includes("--focus-before")?"target/screenshots-exam-focus":"target/screenshots-fullscreen-recovery";
        await mkdir(dir,{recursive:true});
        const shot=async(name,session)=>{
            const {data}=await call("Page.captureScreenshot",{format:"png"},session);
            await writeFile(join(dir,name+".png"),Buffer.from(data,"base64"));
        };
        const size=(width,session)=>call("Emulation.setDeviceMetricsOverride",{width,height:800,deviceScaleFactor:1,mobile:false},session);
        if(process.argv.includes("--focus-before")){
            await navigate("student/attempts?action=take&id="+id);
            await until(()=>evaluate("document.querySelector('#attempt-warning')?.hidden===false"),"original warning");
            for(const width of [390,1280]){await size(width);await shot("before-"+width);}
            console.log("PASS baseline screenshots");
            return;
        }
        const mainPath="student/attempts?action=start&exam="+id;
        const run=async(expression,session,userGesture=false)=>{
            const response=await call("Runtime.evaluate",{expression,returnByValue:true,awaitPromise:true,userGesture},session);
            if(response.exceptionDetails)throw Error(response.exceptionDetails.exception?.description || "Focus evaluation");
            return response.result.value;
        };
        await navigate(mainPath);
        await until(()=>evaluate("document.querySelector('#exam-launch')?.hidden===false"),"main launch");
        await run("document.querySelector('#exam-launch').click();document.querySelector('#exam-launch').click();true",undefined,true);
        const popup=await until(async()=> (await call("Target.getTargets")).targetInfos.find(t=>t.type==="page" && t.url.includes("action=workspace")),"named popup");
        const {sessionId}=await call("Target.attachToTarget",{targetId:popup.targetId,flatten:true});
        const child=(expr,session=sessionId,gesture=false)=>run("(()=>{const frame=document.querySelector('#exam-frame');const doc=frame.contentDocument;const win=frame.contentWindow;return "+expr+"})()",session,gesture);
        await until(()=>child("doc.readyState==='complete' && !!doc.querySelector('button[value=start]')"),"popup preparation");
        await child("(doc.querySelector('button[value=start]').click(),true)",sessionId,true);
        await until(()=>child("!!doc.querySelector('#remaining') && document.fullscreenElement===frame"),"fullscreen survived start navigation",220);
        await until(()=>child("doc.querySelector('#contact-status').dataset.state==='online'"),"focused heartbeat");
        await until(()=>evaluate("document.querySelector('#exam-window-status').textContent.includes('đang mở')"),"main active status");
        await call("Browser.setPermission",{permission:{name:"camera"},setting:"granted",origin:origin.origin});
        await child("(doc.querySelector('[data-camera-start]').click(),true)",sessionId,true);
        await until(()=>child("doc.querySelector('#face-state')?.dataset.faceState==='NORMAL'"),"AI observed camera before warning",240);
        await child("(win.fixtureSource=doc.querySelector('video').srcObject,win.fixtureFrames=doc.querySelector('video').getVideoPlaybackQuality().totalVideoFrames,win.fixtureDeadline=doc.querySelector('#remaining').dataset.seconds,win.fixtureTime=win.performance.timeOrigin,true)");
        const takeUrl=await child("win.location.href");
        await child("([...doc.querySelectorAll('.option-card')].find(e=>e.textContent.trim()==='A').querySelector('input').click(),true)");
        await until(()=>child("doc.querySelector('.answer output').textContent==='Đã lưu'"),"focused autosave");
        await call("Input.dispatchKeyEvent",{type:"rawKeyDown",key:"Escape",code:"Escape",windowsVirtualKeyCode:27},sessionId);
        await call("Input.dispatchKeyEvent",{type:"keyUp",key:"Escape",code:"Escape",windowsVirtualKeyCode:27},sessionId);
        await pause(450);
        const escapeExited=await run("!document.fullscreenElement",sessionId);
        console.log("Fullscreen exit method",escapeExited?"Edge Escape":"Fullscreen API (CDP Escape did not leave fullscreen)");
        if(!escapeExited)await run("document.exitFullscreen().then(()=>true)",sessionId);
        await call("Page.bringToFront",{},sessionId);
        try {
            await until(()=>child("doc.querySelector('#attempt-warning').open && doc.querySelector('#warning-policy').textContent.includes('1/3')"),"fullscreen recovery and first official warning",220);
        } catch (error) {
            console.log("Warning diagnostic",await child("({visibility:doc.visibilityState,focus:doc.hasFocus(),count:doc.querySelector('#warning-count').textContent,policy:doc.querySelector('#warning-policy').textContent,notice:doc.querySelector('#fullscreen-notice').textContent})"));
            throw error;
        }
        if(await child("win.performance.getEntriesByType('resource').some(e=>e.name.endsWith('/warnings/ack'))"))throw Error("Warning acknowledged before confirmation");
        for(const width of [390,1280,1920]){
            await size(width,sessionId);
            const checks=await child("(()=>{const d=doc.querySelector('#attempt-warning');return {fits:d.getBoundingClientRect().right<=win.innerWidth && d.getBoundingClientRect().left>=0,focus:d.contains(doc.activeElement),animation:win.getComputedStyle(d).animationName}})()");
            if(!checks.fits || !checks.focus || checks.animation!=="exam-warning-entry")throw Error("Responsive modal "+JSON.stringify(checks));
            await shot("after-"+width,sessionId);
        }
        await call("Emulation.setEmulatedMedia",{features:[{name:"prefers-reduced-motion",value:"reduce"}]},sessionId);
        if(!await child("win.getComputedStyle(doc.querySelector('#attempt-warning')).animationName==='none'"))throw Error("Reduced motion warning");
        await call("Emulation.setEmulatedMedia",{features:[]},sessionId);
        await child(`(()=>{
            win.fullCalls=0;
            win.realFullscreen=frame.requestFullscreen.bind(frame);
            frame.requestFullscreen=()=>{
                win.fullCalls++;
                if(win.fullCalls===1)return frame.ownerDocument.createElement("div").requestFullscreen();
                return win.realFullscreen();
            };
            doc.querySelector('#dismiss-warning').click();
            return true;
        })()`,sessionId,true);
        await until(()=>child("doc.querySelector('#attempt-warning').open && !doc.querySelector('#restore-fullscreen').hidden && !document.fullscreenElement"),"browser rejection shows retry");
        if(await child("win.performance.getEntriesByType('resource').some(e=>e.name.endsWith('/warnings/ack'))"))throw Error("ack followed rejected fullscreen");
        await shot("retry-rejected",sessionId);
        await child("(doc.querySelector('#restore-fullscreen').click(),true)",sessionId,true);
        await until(()=>child("document.fullscreenElement===frame && win.fullCalls===2"),"retry enters actual fullscreen");
        await until(()=>child("!doc.querySelector('#attempt-warning').open && win.performance.getEntriesByType('resource').some(e=>e.name.endsWith('/warnings/ack'))"),"warning closed after confirmation");
        await until(()=>child("doc.querySelector('video').srcObject===win.fixtureSource && doc.querySelector('video').getVideoPlaybackQuality().totalVideoFrames>win.fixtureFrames && doc.querySelector('#face-state').dataset.faceState==='NORMAL' && win.fixtureTime===win.performance.timeOrigin && doc.querySelector('#remaining').dataset.seconds===win.fixtureDeadline && !!doc.querySelector('.answer input:checked')"),"camera frames, AI, answer and timer remain after recovery");
        console.log("PASS fullscreen recovery preserved the camera source, AI, saved answer and timer without reload");
        await child("(frame.requestFullscreen=win.realFullscreen,true)");
        const oldDocument=await child("win.performance.timeOrigin");
        await child("(win.location.reload(),true)");
        await until(()=>child("win.performance.timeOrigin!=="+oldDocument+" && doc.readyState==='complete' && doc.querySelector('.option-card input:checked') && document.fullscreenElement===frame"),"paper reload retained fullscreen and saved answer");
        await child(`(()=>{
            const realFetch=win.fetch.bind(win);
            win.fetch=(url,options)=>String(url)==="attempts" ? Promise.reject(new win.TypeError("fixture offline")) : realFetch(url,options);
            [...doc.querySelectorAll('.option-card')].find(e=>e.textContent.trim()==='B').querySelector('input').click();
            return true;
        })()`);
        await until(()=>child("doc.querySelector('.answer output').textContent.includes('tạm giữ')"),"offline choice kept locally");
        await call("Target.closeTarget",{targetId:popup.targetId});
        await until(()=>evaluate("document.querySelector('#exam-window-status').textContent.includes('đã đóng')"),"main detects closed popup");
        await run("window.open=()=>null;document.querySelector('#exam-launch').click();true",undefined,true);
        await until(()=>child("!!doc.querySelector('[data-exam-resume]')",null),"blocked popup opens same-tab resume");
        await call("Page.bringToFront");
        await child("(doc.querySelector('[data-exam-resume]').click(),true)",null,true);
        await until(()=>child("!!doc.querySelector('#remaining')",null),"resumed paper",220);
        await until(()=>child("doc.readyState==='complete' && !!doc.querySelector('.answer input:checked')",null),"resumed answer controls");
        const restored=await child("({url:win.location.href,fullscreen:document.fullscreenElement===frame,checked:!!doc.querySelector('.answer input:checked')})",null);
        const sameAttempt=new URL(takeUrl).searchParams.get("id")===new URL(restored.url).searchParams.get("id");
        if(!sameAttempt || !restored.checked)throw Error("Resume state "+JSON.stringify({expected:takeUrl,...restored}));
        if(!restored.fullscreen){
            await child("(doc.querySelector('#enter-fullscreen').click(),true)",null,true);
            await until(()=>child("document.fullscreenElement===frame",null),"fullscreen fallback after resume");
            console.log("Edge required a fallback activation when resuming");
        }
        await until(()=>child("doc.querySelector('.answer output').textContent.includes('khôi phục') && doc.querySelector('.answer input:checked').closest('label').textContent.trim()==='B'",null),"offline choice restored after popup close");
        await child("([...doc.querySelectorAll('.option-card')].find(e=>e.textContent.trim()==='A').querySelector('input').click(),true)",null);
        await until(()=>child("doc.querySelector('.answer output').textContent==='Đã lưu'",null),"recovered draft can be saved");
        await run("document.exitFullscreen().then(()=>true)");
        await until(()=>child("doc.querySelector('#warning-policy').textContent.includes('2/3')",null),"second official warning",220);
        await child("frame.requestFullscreen().then(()=>true)",null,true);
        await until(()=>child("document.fullscreenElement===frame && !doc.querySelector('#dismiss-warning').disabled",null),"already returned");
        await child("(frame.requestFullscreen=()=>{throw Error('duplicate fullscreen request')},doc.querySelector('#dismiss-warning').click(),true)",null,true);
        await until(()=>child("!doc.querySelector('#attempt-warning').open",null),"already full confirms without duplicate request");
        await pause(1600); // A deliberate third exit, outside the detector's existing debounce window.
        await run("document.exitFullscreen().then(()=>true)");
        await until(()=>child("doc.body.textContent.includes('Lượt thi đã kết thúc theo ngưỡng') && !document.fullscreenElement",null),"forced finish and fullscreen exits",220);
        console.log("PASS "+(headful?"headful":"headless")+" Edge popup 390/1280/1920, fullscreen reject/retry, active fullscreen confirmation, autosave and forced outcome");
        return;
    }
    if(process.argv.includes("--focus-ordinary-warning")){
        await navigate("student/attempts?action=take&id="+id);
        await until(()=>evaluate("document.querySelector('#attempt-warning')?.open"),"ordinary warning");
        if(!await evaluate(`(() => {
            const button=document.querySelector('#dismiss-warning');
            if(button.textContent.includes('toàn màn hình') || document.querySelector('#enter-fullscreen')
                || !document.querySelector('#restore-fullscreen').hidden)return false;
            button.click();
            return true;
        })()`))throw Error("ordinary warning incorrectly requires fullscreen");
        await until(()=>evaluate("!document.querySelector('#attempt-warning').open && !document.fullscreenElement"),"ordinary warning acknowledged");
        console.log("PASS unrelated warning on an exam without required fullscreen");
        return;
    }
    if(liveTest){
        ws.addEventListener("message",event=>{
            const {method,params}=JSON.parse(event.data);
            if(method==="Network.webSocketFrameReceived" || method==="Network.webSocketFrameSent"){
                const type=params.response.payloadData.split(" ")[0];
                if(["START","CONFIG","OFFER","ANSWER","ICE","PING","PONG"].includes(type))
                    console.log(process.argv.at(-1),method,type);
            }
        });
        let storedWhileWatching = 0, observingLive = false;
        ws.addEventListener("message", event => {
            const {method,params} = JSON.parse(event.data);
            if (!observingLive || method !== "Network.responseReceived") return;
            const response = params.response;
            if (new URL(response.url).pathname.endsWith("/proctoring/events") && response.status < 300 &&
                Object.entries(response.headers).some(([k,v]) => k.toLowerCase() === "x-evidence-result" && v === "stored"))
                storedWhileWatching++;
        });
        const marker=process.env.WS_FIXTURE_MARKER+"-live";
        if(process.argv.includes("--live-student")){
            await call("Browser.setPermission",{permission:{name:"camera"},setting:"granted",origin:origin.origin});
            const liveFace = (await readFile("scripts/fixtures/astronaut.png")).toString("base64");
            await call("Page.addScriptToEvaluateOnNewDocument",{source:`
                window.cameraCalls=0;
                const fetchResource=window.fetch;window.fetch=async(...args)=>{
                    const response=await fetchResource(...args);
                    if(response.headers.get('X-Evidence-Result')==='stored')window.liveEvidenceSaved=true;
                    return response;
                };
                navigator.mediaDevices.getUserMedia=async ({video,audio})=>{
                    if(!video || audio) throw Error("video-only fixture required");
                    cameraCalls++;
                    const image=new Image(); image.src="data:image/png;base64,"+${JSON.stringify(liveFace)}; await image.decode();
                    const canvas=document.createElement("canvas");canvas.width=384;canvas.height=192;
                    const ctx=canvas.getContext("2d");window.showFace=true;
                    const draw=()=>{ctx.fillStyle="#444";ctx.fillRect(0,0,384,192);
                        if(showFace)ctx.drawImage(image,145,30,164,164,0,0,192,192);
                        ctx.fillStyle="#ddd";ctx.fillRect(204+Math.floor(performance.now()/80)%152,150,10,10)};
                    draw();setInterval(draw,80);return canvas.captureStream(12);
                };
                window.sockets=[];const WS=WebSocket;window.WebSocket=class extends WS{constructor(...args){super(...args);sockets.push(this)}};
                window.peers=[];const PC=RTCPeerConnection;window.RTCPeerConnection=class extends PC{constructor(...args){super(...args);peers.push(this)}};
                window.aiFrames=0;const W=Worker;window.Worker=class extends W{constructor(...args){super(...args);this.addEventListener("message",({data})=>{if(data.type==="count")aiFrames++})}};
            `});
            await navigate("student/attempts?action=take&id="+id);
            await until(()=>evaluate("document.readyState==='complete' && !!document.querySelector('[data-live-student]')"),"live notice");
            if(process.env.EXTENDED_GUARDED_LIVE_TEST==="1"){
                const blocked=await call("Target.createTarget",{url:new URL("student/attempts?action=take&id="+id,origin).href,background:true});
                const {sessionId}=await call("Target.attachToTarget",{targetId:blocked.targetId,flatten:true});
                await until(async()=>{
                    const r=await call("Runtime.evaluate",{expression:`document.querySelector('#exam-client-status')?.textContent.includes('phiên khác')
                        && !document.querySelector('[data-webcam], [data-live-student]')
                        && !performance.getEntriesByType('resource').some(e=>/webcam|face-worker|live-camera/.test(new URL(e.name).pathname))`,returnByValue:true},sessionId);
                    return r.result.value;
                },"blocked tab has no camera, AI or live assets");
                await call("Target.closeTarget",{targetId:blocked.targetId});
                await call("Page.bringToFront");
                console.log("PASS guarded tab rejected before webcam, AI or live JS initialization");
            }
            await evaluate("document.querySelector('[data-camera-start]').click()");
            try{await until(()=>evaluate("sockets.some(s=>s.url.startsWith('wss:') && s.readyState===1) && document.querySelector('video').videoWidth && peers.length===0"),"idle preview WSS");}
            catch(error){console.log(await evaluate("({calls:cameraCalls,width:document.querySelector('video').videoWidth,notice:document.querySelector('[data-webcam] [role=status]').textContent,sockets:sockets.map(s=>s.readyState)})"));throw error;}
            await call("Performance.enable");
            async function sample(label){
                const metrics=async()=>Object.fromEntries((await call("Performance.getMetrics")).metrics.map(m=>[m.name,m.value]));
                const before=await metrics();
                const frames=await evaluate("aiFrames");
                const bytes=()=>evaluate("(async()=>{const pc=peers.at(-1);if(!pc)return 0;return [...(await pc.getStats()).values()].find(s=>s.type==='outbound-rtp' && s.kind==='video')?.bytesSent || 0})()");
                const sent=await bytes(), start=Date.now();
                await pause(1200);
                const payloadKbps=Math.round(8*((await bytes())-sent)/(Date.now()-start));
                const after=await metrics();
                const interaction=await evaluate(`(async()=>{
                    const form=document.querySelector('.answer'), start=performance.now();
                    const revision=form.elements.revision.value;
                    const opt=form.querySelector('[name=option]:not(:checked)');
                    opt.click();
                    while(form.elements.revision.value===revision){if(performance.now()-start>8000)throw Error("autosave timeout");await new Promise(r=>setTimeout(r,10));}
                    const saved=performance.now(), t=document.querySelector('#timeout');
                    const body=new URLSearchParams({csrf:t.elements.csrf.value,attempt:t.elements.id.value});
                    if(window.examClient)body.set("client",window.examClient.client);
                    const r=await fetch("proctoring/heartbeat",{method:"POST",body});
                    if(r.status!==204)throw Error("heartbeat failed");
                    return {autosaveMs:Math.round(saved-start),heartbeatMs:Math.round(performance.now()-saved)};
                })()`);
                console.log("Live sender",label,{rendererTaskMs:Math.round((after.TaskDuration-before.TaskDuration)*1000),
                    sampleMs:Math.round((after.Timestamp-before.Timestamp)*1000),payloadKbps,jsHeapMiB:Math.round(after.JSHeapUsedSize/1048576),aiFrames:(await evaluate("aiFrames"))-frames,...interaction});
            }
            await until(()=>evaluate("aiFrames>=5"),"warm AI worker before comparison",200);
            await sample("OFF");
            await writeFile(marker,"ready");
            await until(()=>evaluate("peers[0]?.connectionState==='connected' && !!document.querySelector('[data-live-student]').textContent"),"student indicator",300);
            await evaluate(`(() => {
                const toggle=document.querySelector('[data-camera-toggle]');
                if(!toggle)return;
                window.foldedLive={peer:peers[0],source:document.querySelector('video').srcObject,cameraCalls,length:peers.length};
                toggle.click();
            })()`);
            observingLive = true;
            await sample("ON");
            if(await evaluate("!!window.foldedLive")){
                if(!await evaluate(`(() => {
                    const panel=document.querySelector('.exam-camera');
                    const intact=panel.hasAttribute('data-collapsed') && !!panel.querySelector('[data-live-student]').textContent
                        && peers[0]===foldedLive.peer && peers[0].connectionState==='connected' && peers.length===foldedLive.length
                        && document.querySelector('video').srcObject===foldedLive.source && cameraCalls===foldedLive.cameraCalls;
                    panel.querySelector('[data-camera-toggle]').click();
                    return intact;
                })()`))throw Error("Live camera changed while preview was folded");
                console.log("PASS folded preview retained live indicator, source and existing WebRTC peer");
            }
            console.log("Sender RTP",await evaluate(`(async()=>{
                const stats=[...(await peers[0].getStats()).values()].find(s=>s.type==='outbound-rtp' && s.kind==='video');
                return {width:stats.frameWidth,height:stats.frameHeight,fps:stats.framesPerSecond,bytesSent:stats.bytesSent,framesEncoded:stats.framesEncoded};
            })()`));
            // Drive a known face -> empty transition through the real worker while the cloned track is live.
            await until(()=>evaluate("document.querySelector('#face-state').textContent.includes('một khuôn mặt')"),"live known face",180);
            await evaluate("showFace=false");
            try{await until(()=>storedWhileWatching>0,"live JPEG committed",180);}
            catch(error){console.log(await evaluate("({face:document.querySelector('#face-state').textContent,threshold:document.querySelector('#face-state').dataset.none,photo:document.querySelector('[data-webcam]').dataset.photo,monitor:document.querySelector('#monitor-status').textContent})"));throw error;}
            await evaluate("showFace=true");
            await writeFile(marker+".sampled","ok");
            await until(()=>evaluate("peers[0]?.connectionState==='closed' && !document.querySelector('[data-live-student]').textContent && document.querySelector('video').srcObject.active"),"stop preserves preview");
            await until(()=>evaluate("sockets.length>1 && sockets.at(-1).readyState===1"),"student reconnect");
            await writeFile(marker+".again","ready");
            await until(()=>evaluate("peers[1]?.connectionState==='connected' && cameraCalls===1"),"second watch same acquisition");
            await until(()=>readFile(marker+".end","utf8"),"second stream observed");
            await evaluate("document.querySelector('#confirm').click()");
            if(process.env.EXTENDED_GUARDED_LIVE_TEST==="1"){
                await until(()=>evaluate("!!document.querySelector('#exam-submit-confirm[open]')"),"guarded submission dialog");
                await evaluate("document.querySelector('#exam-submit-confirm button[value=submit]').click()");
            }
            await until(()=>evaluate("!document.querySelector('[data-live-student]')"),"leave paper closes camera");
            await until(()=>readFile(marker+".done","utf8"),"viewer completion");
            console.log("PASS WSS reconnect, indicator, original stream and single camera permission");
        }else{
            await navigate("teacher/proctoring/dashboard?examId="+question);
            await until(()=>readFile(marker,"utf8"),"student WSS",350);
            const button="[...document.querySelectorAll('#participants button')].find(b=>b.textContent==='Xem camera')";
            for(let round=0;round<2;round++){
                if(round)await until(()=>readFile(marker+".again","utf8"),"reconnect marker");
                await until(()=>evaluate("!!"+button),"participant live control");
                const start=Date.now();
                await evaluate(button+".click()");
                await until(()=>evaluate("document.querySelector('#live-view video').videoWidth>0 && document.querySelector('#live-view video').srcObject?.getAudioTracks().length===0"),"decoded remote video",200);
                const video=await evaluate("(()=>{const v=document.querySelector('#live-view video');return {width:v.videoWidth,height:v.videoHeight,frames:v.getVideoPlaybackQuality().totalVideoFrames}})()");
                console.log("PASS real HTTPS/WSS remote video",round+1,Date.now()-start,"ms",video);
                if(!round)await until(()=>readFile(marker+".sampled","utf8"),"sender sample and live evidence",350);
                await pause(1800);
                if(!round)await evaluate("document.querySelector('#live-view button').click()");
                else{
                    await writeFile(marker+".end","ok");
                    await until(()=>evaluate("!document.querySelector('#live-view video').srcObject"),"viewer cleanup when student leaves");
                }
            }
            await writeFile(marker+".done","ok");
        }
        return;
    }
    if(process.argv.includes("--webcam-policy")){
        await navigate("teacher/exams?id="+id);
        const field="document.querySelector('[name=cameraMode]')";
        await until(()=>evaluate("!!document.querySelector('.exam-toast') && "+field+"?.value==='OFF'"),"default OFF");
        if(await evaluate(field+".form.elements.live.checked"))throw Error("live must default off");
        for(const mode of ["OPTIONAL","REQUIRED"]){
            if(process.env.LIVE_CAMERA_TEST==="1")await evaluate(field+".form.elements.live.checked=true");
            await evaluate("window.previous="+field+";previous.value="+JSON.stringify(mode)+";previous.form.elements.noFace.checked=true;previous.form.elements.manyFaces.checked=true;previous.form.elements.photo.checked=true;previous.form.querySelector('button').click()");
            await until(()=>evaluate(field+"!==window.previous && "+field+"?.value==="+JSON.stringify(mode)),"save mode "+mode);
        }
        await evaluate("document.querySelector('button[value=PUBLISHED]').click()");
        await until(()=>evaluate("!"+field+" && document.querySelector('#anti-cheat')?.textContent.includes('bắt buộc')"),"published policy");
        if(process.env.LIVE_CAMERA_TEST==="1" && !await evaluate("document.querySelector('#anti-cheat').textContent.includes('trực tiếp')"))throw Error("missing live policy after publication");
        console.log("PASS webcam OFF/OPTIONAL/REQUIRED teacher AJAX and publication");return;
    }
    if(process.argv.includes("--webcam-device")){
        await call("Page.addScriptToEvaluateOnNewDocument",{source:`
            window.workerStats={samples:[],times:[],active:0};
            window.previewCameraCalls=0;
            const getCamera=navigator.mediaDevices.getUserMedia.bind(navigator.mediaDevices);
            navigator.mediaDevices.getUserMedia=(...args)=>{previewCameraCalls++;return getCamera(...args);};
            const OriginalWorker=window.Worker;
            window.Worker=class extends OriginalWorker {
                constructor(url,...args){
                    const face=new URL(url,location.href).pathname.endsWith("/face-worker.js");
                    super(window.missingModelWorker && face?window.missingModelWorker:url,...args);
                    if(!face)return;
                    this.faceFixture=true;
                    workerStats.active++;
                    this.addEventListener("message",({data})=>{
                        if(data.type==="count"){workerStats.samples.push(data.ms);workerStats.times.push(performance.now());}
                    });
                }
                terminate(){if(this.faceFixture){this.faceFixture=false;workerStats.active--;}super.terminate();}
            };
        `});
        if(!question){
            await call("Browser.setPermission",{permission:{name:"camera"},setting:"granted",origin:origin.origin});
            await navigate("student/attempts?action=take&id="+id);
            await until(()=>evaluate("document.readyState==='complete' && !!document.querySelector('[data-camera-start]')"),"terminal paper ready");
            await evaluate("document.querySelector('[data-camera-start]').click()");
            await until(()=>evaluate("workerStats.samples.length>1"),"worker before terminal action",240);
            if(correct){
                await evaluate("window.testTrack=document.querySelector('video').srcObject.getVideoTracks()[0];window.addEventListener('pagehide',()=>sessionStorage.setItem('terminalCleanup',String(testTrack.readyState==='ended' && workerStats.active===0)))");
                if(correct===2){
                    await evaluate(`(async()=>{
                        const form=document.querySelector('#timeout');
                        const response=await fetch("proctoring/events",{method:"POST",body:new URLSearchParams({csrf:form.elements.csrf.value,attempt:form.elements.id.value,code:"FULLSCREEN_EXIT",key:crypto.randomUUID()})});
                        if(response.headers.get("X-Attempt-State")!=="FORCED_SUBMITTED")throw Error("expected server forced submission");
                    })()`);
                    await until(()=>evaluate("sessionStorage.getItem('terminalCleanup')==='true' || (window.testTrack?.readyState==='ended' && workerStats.active===0)"),"forced submission cleanup on navigation or heartbeat",400);
                }else{
                    await until(()=>evaluate("sessionStorage.getItem('terminalCleanup')==='true' && !document.querySelector('#timeout')"),"deadline navigation cleanup",600);
                }
                console.log("PASS live track and worker released at "+(correct===1?"deadline":"forced submission"));
                return;
            }
            await evaluate(`(async()=>{window.testTrack=document.querySelector('video').srcObject.getVideoTracks()[0];
                const r=await fetch(new URL("logout",${JSON.stringify(origin.href)}),{method:"POST",body:new URLSearchParams({csrf:document.querySelector('#timeout').elements.csrf.value})});
                if(!r.redirected)throw Error("logout redirect");})()`);
            await until(()=>evaluate("testTrack.readyState==='ended' && workerStats.active===0"),"real logout and heartbeat revocation",400);
            console.log("PASS server logout invalidates active exam; heartbeat stops camera and worker");return;
        }
        for(const [attempt,optional] of [[question,false],[correct,true]]){
            await navigate("student/attempts?action=take&id="+attempt);
            await until(()=>evaluate("location.search.endsWith('id="+attempt+"') && document.readyState==='complete' && !!document.querySelector('#remaining')"),"dormant paper");
            await pause(500);
            const dormant=await evaluate("({panel:!!document.querySelector('[data-webcam]'),active:workerStats.active,source:!!document.querySelector('video')?.srcObject,loaded:performance.getEntriesByType('resource').some(e=>/face-monitor|face-worker|mediapipe/.test(e.name))})");
            if(dormant.panel!==optional || dormant.active || dormant.source || dormant.loaded)throw Error("dormant policy loaded camera or AI");
        }
        await navigate("student/attempts?action=start&focus=1&exam="+id);
        const ready="document.querySelector('video')?.videoWidth>0 && !!document.querySelector('video').srcObject";
        await until(()=>evaluate("document.readyState==='complete' && document.querySelector('button[value=start]')?.disabled"),"preflight");
        const permission=setting=>call("Browser.setPermission",{permission:{name:"camera"},setting,origin:origin.origin});
        await permission("denied");
        await evaluate("document.querySelector('[data-camera-start]').click()");
        await until(()=>evaluate("document.querySelector('[data-webcam] [role=status]').textContent.includes('Bạn chưa cấp quyền')"),"denied permission");
        for(const [name,message] of [["NotFoundError","Không tìm thấy"],["NotReadableError","Camera đang bận"]]){
            await evaluate("window.getCamera ??=navigator.mediaDevices.getUserMedia.bind(navigator.mediaDevices);navigator.mediaDevices.getUserMedia=()=>Promise.reject(new DOMException('fixture',"+JSON.stringify(name)+"));document.querySelector('[data-camera-start]').click()");
            await until(()=>evaluate("document.querySelector('[data-webcam] [role=status]').textContent.includes("+JSON.stringify(message)+")"),name);
        }
        await evaluate("navigator.mediaDevices.getUserMedia=window.getCamera");
        await permission("granted");
        await evaluate("document.querySelector('[data-camera-start]').click()");
        try{await until(()=>evaluate(ready),"fake preview");}catch(e){console.log(await evaluate("({status:document.querySelector('[data-webcam] [role=status]')?.textContent,width:document.querySelector('video')?.videoWidth,stopHidden:document.querySelector('[data-camera-stop]')?.hidden,startDisabled:document.querySelector('[data-camera-start]')?.disabled,secure:window.isSecureContext,media:!!navigator.mediaDevices?.getUserMedia})"));throw e;}
        await evaluate("document.querySelector('button[value=start]').click()");
        await until(()=>evaluate("!!document.querySelector('#remaining') && "+ready),"active webcam");
        const acquisition=await until(()=>evaluate("workerStats.samples.length>=8 ? 'frames' : document.querySelector('[data-webcam] [role=status]').textContent.includes('gián đoạn') ? 'interrupted' : ''"),"camera acquisition",240);
        if(acquisition==="interrupted"){
            console.log("Edge fake camera reported track interruption; exercising the student retry button.");
            await evaluate("document.querySelector('[data-camera-start]').click()");
        }
        try{await until(()=>evaluate("window.workerStats.samples.length>=8"),"real detector on generated camera frames",240);}catch(e){console.log(await evaluate("({state:document.querySelector('#face-state')?.textContent,frames:window.workerStats?.samples.length,camera:document.querySelector('[data-webcam] [role=status]')?.textContent,contact:document.querySelector('#contact-status')?.textContent,monitor:document.querySelector('#monitor-status')?.textContent})"));throw e;}
        const previewDir="target/screenshots-webcam-floating";
        await mkdir(previewDir,{recursive:true});
        const floating=await evaluate("!!document.querySelector('.exam-camera')");
        await evaluate(`(() => {
            const original=document.querySelector('.answer');
            for(let n=0;n<4;n++){
                const copy=original.cloneNode(true);copy.removeAttribute("id");copy.dataset.previewFixture="";
                copy.querySelector("legend").textContent="Câu "+(5-n);
                original.after(copy);
            }
        })()`);
        for(const width of [390,1280]){
            await call("Emulation.setDeviceMetricsOverride",{width,height:900,deviceScaleFactor:1,mobile:false});
            if(floating)await until(()=>evaluate(`(() => {
                const p=document.querySelector('.exam-camera'), main=p.closest('main');
                const foot=[...document.querySelectorAll('.answer .answer-foot, .answer fieldset')].at(-1);
                const y=p.getBoundingClientRect().top;
                main.scrollTop=main.scrollHeight;
                const pr=p.getBoundingClientRect(), mr=main.getBoundingClientRect(), fr=foot.getBoundingClientRect();
                const overlaps=pr.left<fr.right-1 && pr.right>fr.left+1 && pr.top<fr.bottom-1 && pr.bottom>fr.top+1;
                return innerWidth===${width} && main.scrollTop>0
                    && getComputedStyle(p).position===(${width}>900?"fixed":"relative") && (${width}<=900 || pr.top===y)
                    && mr.bottom>=innerHeight-2 && !overlaps && !p.querySelector('[data-camera-stop]');
            })()`),"floating panel and clear scroll area "+width);
            else await evaluate("window.scrollTo(0,document.documentElement.scrollHeight)");
            const {data}=await call("Page.captureScreenshot",{format:"png"});
            await writeFile(join(previewDir,(floating?"after-":"before-")+width+".png"),Buffer.from(data,"base64"));
        }
        await evaluate("document.querySelectorAll('[data-preview-fixture]').forEach(node=>node.remove())");
        if(process.env.FLOATING_WEBCAM_BASELINE==="1"){console.log("PASS baseline capture");return;}
        if(floating){
            await evaluate(`(() => {
                const p=document.querySelector('.exam-camera');
                window.previewCheck={stream:p.querySelector('video').srcObject,calls:previewCameraCalls,samples:workerStats.samples.length};
                p.querySelector('[data-camera-toggle]').click();
                if(!p.hasAttribute('data-collapsed') || p.querySelector('[data-camera-status]').textContent==='')throw Error('collapse');
            })()`);
            await until(()=>evaluate("workerStats.samples.length>previewCheck.samples && workerStats.active===1"),"AI still gets frames folded");
            const gesture=await until(()=>evaluate(`(() => {
                const h=document.querySelector('[data-camera-drag]'), r=h.getBoundingClientRect();
                const x=Math.round(r.left+r.width/2),y=Math.round(r.top+r.height/2);
                return h===document.elementFromPoint(x,y) && {x,y};
            })()`),"visible drag handle after collapse");
            await call("Input.dispatchMouseEvent",{type:"mouseMoved",...gesture});
            await call("Input.dispatchMouseEvent",{type:"mousePressed",...gesture,button:"left",buttons:1,clickCount:1});
            await until(()=>evaluate("document.querySelector('.exam-camera').hasAttribute('data-dragging')"),"mouse capture");
            await call("Input.dispatchMouseEvent",{type:"mouseMoved",x:320,y:85,button:"left",buttons:1});
            await until(()=>evaluate("!!document.querySelector('.exam-camera').style.top"),"mouse position");
            await call("Input.dispatchMouseEvent",{type:"mouseReleased",x:320,y:85,button:"left",buttons:0,clickCount:1});
            const moved=await evaluate(`(() => {
                const p=document.querySelector('.exam-camera'), r=p.getBoundingClientRect();
                p.querySelector('[data-camera-toggle]').click();
                return {dock:p.dataset.dock||"",left:r.left,right:r.right,width:innerWidth,
                    same:p.querySelector('video').srcObject===previewCheck.stream,calls:previewCameraCalls,baseline:previewCheck.calls,workers:workerStats.active};
            })()`);
            if(moved.dock!=="top" || moved.left<0 || moved.right>moved.width || !moved.same
                || moved.calls!==moved.baseline || moved.workers!==1)throw Error("drag/toggle "+JSON.stringify(moved));
            const full=await call("Runtime.evaluate",{expression:"document.documentElement.requestFullscreen().then(()=>!!document.fullscreenElement)",userGesture:true,awaitPromise:true,returnByValue:true});
            if(!full.result.value || !await evaluate("document.fullscreenElement.contains(document.querySelector('.exam-camera'))"))throw Error("fullscreen preview");
            await evaluate("document.fullscreenElement ? document.exitFullscreen().then(()=>true) : true");
            await call("Emulation.setDeviceMetricsOverride",{width:390,height:900,deviceScaleFactor:1,mobile:false});
            await call("Emulation.setTouchEmulationEnabled",{enabled:true,maxTouchPoints:1});
            const touch=await evaluate("(()=>{const h=document.querySelector('[data-camera-drag]').getBoundingClientRect();return {x:Math.round(h.left+8),y:Math.round(h.top+6)}})()");
            await call("Input.dispatchTouchEvent",{type:"touchStart",touchPoints:[touch]});
            await call("Input.dispatchTouchEvent",{type:"touchMove",touchPoints:[{x:365,y:840}]});
            await call("Input.dispatchTouchEvent",{type:"touchEnd",touchPoints:[]});
            if(!await evaluate("document.querySelector('.exam-camera').dataset.dock==='bottom' && document.querySelector('.exam-camera').getBoundingClientRect().right<=innerWidth"))throw Error("touch drag");
            await call("Emulation.setTouchEmulationEnabled",{enabled:false});
            if(!await evaluate(`(() => {
                const dialog=document.querySelector("#attempt-warning"), p=document.querySelector(".exam-camera");
                dialog.hidden=false;dialog.showModal();
                const r=p.getBoundingClientRect();
                const clear=dialog.matches(":modal") && !p.contains(document.elementFromPoint(r.left+5,r.top+5));
                dialog.close();dialog.hidden=true;
                return clear;
            })()`))throw Error("warning must be above floating preview");
            await call("Emulation.setDeviceMetricsOverride",{width:1280,height:900,deviceScaleFactor:1,mobile:false});
            console.log("PASS floating webcam 390/1280 scroll, drag, fullscreen, single source and Worker during collapse");
        }
        // Feed known frames to the actual preview. The existing monitor, worker, event queue and upload remain active.
        const sample=await readFile("scripts/fixtures/astronaut.png");
        await evaluate(`(async()=>{
            window.faceReceipts=new Set();const send=window.fetch.bind(window);
            window.fetch=async(...args)=>{const r=await send(...args);
                if(String(args[0]).endsWith("proctoring/events") && r.ok)faceReceipts.add(args[1].body.get("code"));return r;};
            const img=new Image();img.src=${JSON.stringify("data:image/png;base64,"+sample.toString("base64"))};await img.decode();
            const canvas=document.createElement("canvas");canvas.width=384;canvas.height=192;
            const ctx=canvas.getContext("2d");
            window.scene=1;
            const draw=()=>{ctx.fillStyle="#444";ctx.fillRect(0,0,384,192);
                for(let n=0;n<scene;n++)ctx.drawImage(img,145,30,164,164,192*n,0,192,192);};
            draw();window.sceneTimer=setInterval(draw,80);
            const video=document.querySelector("video");window.previousStream=video.srcObject;
            window.fixtureStream=canvas.captureStream(12);video.srcObject=fixtureStream;await video.play();
        })()`);
        await until(()=>evaluate("document.querySelector('#face-state').textContent.includes('một khuôn mặt')"),"model sees single face");
        await evaluate("window.scene=0");
        await until(()=>evaluate("faceReceipts.has('NO_FACE')"),"blank frames to event API",240);
        const warningCount=await evaluate("document.querySelector('#warning-count').textContent");
        await until(()=>evaluate("document.querySelector('#attempt-ai-reminder').open && !document.querySelector('#attempt-warning').open"),"no-face reminder");
        const reminderScreens=join("target","screenshots-warning-audit");
        await mkdir(reminderScreens,{recursive:true});
        for(const width of [390,768,1280,1920]){
            await call("Emulation.setDeviceMetricsOverride",{width,height:950,deviceScaleFactor:1,mobile:false});
            if(!await evaluate("(()=>{const r=document.querySelector('#attempt-ai-reminder').getBoundingClientRect();return r.left>=0 && r.right<=innerWidth && r.bottom<=innerHeight})()"))throw Error("AI reminder bounds "+width);
            const image=await call("Page.captureScreenshot",{format:"png"});
            await writeFile(join(reminderScreens,"no-face-"+width+".png"),Buffer.from(image.data,"base64"));
        }
        await evaluate("document.querySelector('#dismiss-ai-reminder').click()");
        await pause(1000);
        if(await evaluate("document.querySelector('#attempt-ai-reminder').open"))throw Error("duplicate reminder in continuous episode");
        await evaluate("window.scene=2");
        await until(()=>evaluate("faceReceipts.has('MULTIPLE_FACES')"),"two-face frames to event API",240);
        await until(()=>evaluate("document.querySelector('#attempt-ai-reminder').open"),"multiple-faces reminder");
        const multiImage=await call("Page.captureScreenshot",{format:"png"});
        await writeFile(join(reminderScreens,"multiple-faces.png"),Buffer.from(multiImage.data,"base64"));
        await evaluate("document.querySelector('#dismiss-ai-reminder').click()");
        if(await evaluate("document.querySelector('#warning-count').textContent")!==warningCount)throw Error("AI changed warning counter");
        console.log("PASS AI reminders at 390/768/1280/1920, continuous episode dedup and unchanged warning count");
        await evaluate("document.querySelector('video').srcObject=previousStream;clearInterval(sceneTimer);fixtureStream.getTracks().forEach(t=>t.stop())");
        console.log("PASS real MediaPipe preview frames -> threshold -> event API");
        const version=await(await fetch("http://127.0.0.1:"+port+"/json/version")).json();
        const browserSocket=new WebSocket(version.webSocketDebuggerUrl);
        await once(browserSocket,"open");
        async function resources(){
            const result=once(browserSocket,"message");
            browserSocket.send(JSON.stringify({id:1,method:"SystemInfo.getProcessInfo"}));
            const [event]=await result;
            const processes=JSON.parse(event.data).result.processInfo;
            const ids=processes.map(p=>Number(p.id)).filter(n=>n>0);
            const mem=spawnSync("powershell",["-NoProfile","-Command","(Get-Process -Id "+ids.join(",")+" -ErrorAction SilentlyContinue | Measure-Object PrivateMemorySize64 -Sum).Sum"],{encoding:"utf8",windowsHide:true});
            return {cpu:processes.reduce((total,p)=>total+p.cpuTime,0),ramMiB:Number(mem.stdout.trim())/1048576,time:Date.now()};
        }
        async function answerAndContact(){
            return evaluate(`(async()=>{
                const form=document.querySelector('.answer'),opt=form.querySelector('[name=option]:not(:checked)') || form.querySelector('[name=option]');
                const revision=form.elements.revision.value,t=performance.now();opt.click();
                while(form.elements.revision.value===revision){if(performance.now()-t>10000)throw Error("save timeout");await new Promise(r=>setTimeout(r,10));}
                const saved=performance.now(),timeout=document.querySelector('#timeout');
                const response=await fetch("proctoring/heartbeat",{method:"POST",body:new URLSearchParams({csrf:timeout.elements.csrf.value,attempt:timeout.elements.id.value})});
                if(response.status!==204)throw Error("heartbeat");
                return {autosaveMs:Math.round(saved-t),heartbeatMs:Math.round(performance.now()-saved)};
            })()`);
        }
        try{
            const before=await resources();
            await pause(3000);
            const after=await resources();
            const latency=await evaluate("({meanMs:workerStats.samples.reduce((a,b)=>a+b,0)/workerStats.samples.length, fps:1000*(workerStats.times.length-1)/(workerStats.times.at(-1)-workerStats.times[0]),frames:workerStats.samples.length})");
            console.log("Edge synthetic camera metrics", {...latency,cpuCorePercent:(after.cpu-before.cpu)*100000/(after.time-before.time),edgePrivateMiB:after.ramMiB});
            console.log("AI ON interaction",await answerAndContact());
            // Isolate detector overhead while keeping preview, device, exam, Edge and viewport identical.
            await evaluate("document.querySelector('[data-webcam]').dispatchEvent(new Event('webcam:stopped'))");
            const idleBefore=await resources(), frameCount=await evaluate("workerStats.samples.length");
            await pause(3000);
            const idleAfter=await resources();
            if(!await evaluate("workerStats.active===0 && workerStats.samples.length==="+frameCount+" && document.querySelector('video').srcObject.active"))throw Error("AI-off control");
            console.log("AI OFF preview active",{cpuCorePercent:(idleAfter.cpu-idleBefore.cpu)*100000/(idleAfter.time-idleBefore.time),edgePrivateMiB:idleAfter.ramMiB,inferenceFps:0,...await answerAndContact()});
            await call("Page.reload");await until(()=>evaluate("workerStats.samples.length>=2"),"restore detector");
        }finally{browserSocket.close();}
        const verifyFaces=async function(url,image){
            const {faceTimeline}=await import(new URL("assets/js/face-monitor.js",url));
            const t=faceTimeline(5,3);
            let signals=[];
            for(let n=0;n<70;n++){
                const count=n<12?0:n<13?1:n<28?2:n<29?1:n<53?0:1;
                const signal=t.observe(count,250*n);
                if(signal)signals.push(signal);
            }
            if(signals.join()!=="NORMAL,MULTIPLE_FACES,NORMAL,NO_FACE,NORMAL")throw Error("continuous thresholds");
            const gap=faceTimeline(1,1);
            for(const tick of [0,500,2000,2600])if(gap.observe(0,tick))throw Error("stale frames advanced threshold");
            if(gap.observe(0,3000)!=="NO_FACE" || gap.observe(0,3200)!==undefined)throw Error("threshold debounce");
            gap.reset();if(gap.observe(0,3500)!==undefined)throw Error("interruption failed to reset");
            const img=new Image();img.src=image;await img.decode();
            const worker=new Worker(new URL("assets/js/face-worker.js",url));
            function exchange(data,transfer=[]){return new Promise((resolve,reject)=>{
                const timeout=setTimeout(()=>reject(Error("worker timeout")),20000);
                worker.onerror=()=>{clearTimeout(timeout);reject(Error("worker error"))};
                worker.onmessage=e=>{clearTimeout(timeout);resolve(e.data)};
                worker.postMessage(data,transfer);
            });}
            try{
                if((await exchange({type:"init"})).type!=="ready")throw Error("model load");
                const counts=[],latencies=[];
                for(const scene of ["blank","single","double","dark","occluded","roll30","roll60","background"]){
                    const canvas=document.createElement("canvas");canvas.width=384;canvas.height=192;
                    const ctx=canvas.getContext("2d");ctx.fillStyle="#444";ctx.fillRect(0,0,384,192);
                    if(scene.startsWith("roll")){ctx.translate(112,96);ctx.rotate(Number(scene.slice(4))*Math.PI/180);ctx.translate(-112,-96);}
                    if(scene==="background")ctx.drawImage(img,0,0,100,100,0,0,384,192);
                    if(scene!=="blank" && scene!=="background")ctx.drawImage(img,145,30,164,164,16,0,192,192);
                    if(scene==="double")ctx.drawImage(img,145,30,164,164,198,0,182,192);
                    if(scene==="dark"){ctx.fillStyle="rgba(0,0,0,.8)";ctx.fillRect(0,0,384,192);}
                    if(scene==="occluded"){ctx.fillStyle="#333";ctx.fillRect(40,115,136,44);}
                    const bitmap=await createImageBitmap(canvas);
                    const res=await exchange({type:"frame",time:performance.now(),frame:bitmap},[bitmap]);
                    counts.push(res.count);latencies.push(Math.round(res.ms));
                }
                return {counts,latencies};
            }finally{worker.terminate();}
        };
        const metrics=await evaluate("("+verifyFaces.toString()+")("+JSON.stringify(origin.href)+","+JSON.stringify("data:image/png;base64,"+sample.toString("base64"))+")");
        console.log("Real detector blank/single/double/dark/occluded/roll30/roll60/background",metrics);
        if(metrics.counts.slice(0,3).join()!=="0,1,2")throw Error("unexpected real model counts");
        await call("Page.reload");
        await until(()=>evaluate(ready),"restored stream");
        for(const width of [390,1280]){
            await call("Emulation.setDeviceMetricsOverride",{width,height:900,deviceScaleFactor:1,mobile:false});
            if(!await evaluate("document.documentElement.scrollWidth<=innerWidth && document.querySelector('video').getBoundingClientRect().width<=250"))throw Error("preview layout");
        }
        await evaluate("window.cam=document.querySelector('video').srcObject;cam.getVideoTracks()[0].dispatchEvent(new Event('ended'))");
        await until(()=>evaluate("cam.getTracks().every(t=>t.readyState==='ended') && !document.querySelector('video').srcObject"),"track ended");
        await evaluate("document.querySelector('[data-camera-start]').click()");
        await until(()=>evaluate(ready),"restart camera");
        await until(()=>evaluate("workerStats.active===1"),"single worker after interruption");
        await evaluate("document.querySelector('video').srcObject.getVideoTracks()[0].dispatchEvent(new Event('ended'))");
        await until(()=>evaluate("workerStats.active===0"),"released worker");
        const failing=await evaluate("(async()=>{const path=new URL('../assets/js/face-worker.js',location.href);const src=(await(await fetch(path)).text()).replace('self.location.href',JSON.stringify(path.href));const fail='const realFetch=self.fetch.bind(self);self.fetch=(url,...args)=>String(url).includes(\".tflite\")?Promise.reject(TypeError(\"missing fixture model\")):realFetch(url,...args);';return URL.createObjectURL(new Blob([fail,src],{type:'text/javascript'}))})()");
        await evaluate("window.missingModelWorker="+JSON.stringify(failing)+";document.querySelector('[data-camera-start]').click()");
        await evaluate(`window.testFetch=window.fetch;window.fetch=(url,...args)=>String(url).includes(".tflite")
            ? Promise.reject(new Error("fixture model missing")) : testFetch(url,...args)`);
        await until(()=>evaluate("document.querySelector('#face-state').textContent.includes('không khả dụng') && workerStats.active===0"),"missing model");
        await evaluate("window.fetch=window.testFetch;URL.revokeObjectURL(window.missingModelWorker);delete window.missingModelWorker;document.querySelector('video').srcObject.getVideoTracks()[0].dispatchEvent(new Event('ended'));document.querySelector('[data-camera-start]').click()");
        await until(()=>evaluate(ready),"camera after model failure");
        await evaluate("window.cam=document.querySelector('video').srcObject;window.dispatchEvent(new Event('attempt:leaving'))");
        if(!await evaluate("cam.getAudioTracks().length===0 && cam.getTracks().every(t=>t.readyState==='ended')"))throw Error("camera cleanup");
        // A disposable loopback TLS origin exercises secure-context camera permission.
        const pfxPath=join(profile,"fixture.p12"),passphrase=randomUUID();
        const key=spawnSync(join(process.env.JAVA_HOME,"bin","keytool.exe"),["-genkeypair","-alias","fixture","-keyalg","RSA","-storetype","PKCS12","-keystore",pfxPath,"-storepass",passphrase,"-dname","CN=localhost","-ext","SAN=IP:127.0.0.1,DNS:localhost","-validity","1"],{stdio:"ignore"});
        if(key.status!==0)throw Error("TLS fixture certificate");
        for(const terminal of ["forced","timeout"]){
            await call("Page.reload");
            await until(()=>evaluate("document.readyState==='complete' && !!document.querySelector('[data-webcam]')"),"paper before "+terminal);
            await evaluate("document.querySelector('[data-camera-start]').click()");
            await until(()=>evaluate(ready+" && workerStats.active===1"),"worker before "+terminal);
            await evaluate("window.terminalCam=document.querySelector('video').srcObject");
            if(terminal==="forced")await evaluate("window.dispatchEvent(new Event('attempt:contact-ended'))");
            else await evaluate("document.querySelector('#timeout').dispatchEvent(new Event('submit',{cancelable:true}))");
            if(!await evaluate("workerStats.active===0 && terminalCam.getTracks().every(t=>t.readyState==='ended')"))throw Error("terminal cleanup "+terminal);
        }
        await call("Page.reload");
        await until(()=>evaluate("document.readyState==='complete' && !!document.querySelector('[data-webcam]')"),"paper before submission");
        const markup=await evaluate("document.querySelector('[data-webcam]').outerHTML");
        await evaluate("document.querySelector('[data-camera-start]').click()");
        await until(()=>evaluate(ready),"camera before submission");
        await evaluate("window.cam=document.querySelector('video').srcObject;window.addEventListener('pagehide',()=>sessionStorage.setItem('fixtureCameraReleased',String(cam.getTracks().every(t=>t.readyState==='ended'))));document.querySelector('#confirm').click()");
        await until(()=>evaluate("!!document.querySelector('button[value=submit]') && sessionStorage.getItem('fixtureCameraReleased')==='true'"),"release at confirmation");
        await evaluate("document.querySelector('button[value=submit]').click()");
        await until(()=>evaluate("!document.querySelector('button[value=submit]') && !document.querySelector('[data-webcam]')"),"submitted");
        const module=await readFile("src/main/webapp/assets/js/webcam.js");
        const tls=https.createServer({pfx:await readFile(pfxPath),passphrase},(req,res)=>{
            const script=req.url==="/webcam.js";
            res.setHeader("Content-Type",script?"text/javascript":"text/html;charset=utf-8");
            res.end(script?module:markup+'<script type="module" src="/webcam.js"></script>');
        });
        tls.listen(0,"127.0.0.1");await once(tls,"listening");
        try{
            const secure="https://127.0.0.1:"+tls.address().port;
            await call("Security.setIgnoreCertificateErrors",{ignore:true});
            await call("Browser.setPermission",{permission:{name:"camera"},setting:"granted",origin:secure});
            await navigate(secure);
            await until(()=>evaluate("location.protocol==='https:' && document.readyState==='complete' && !!document.querySelector('[data-camera-start]')"),"TLS page");
            await evaluate("document.querySelector('[data-camera-start]').click()");
            await until(()=>evaluate(ready),"TLS video frame");
        }finally{tls.closeAllConnections();tls.close();}
        console.log("PASS HTTPS isolated module and simulated absent/busy camera");
        console.log("PASS Edge synthetic camera: denial, consent, video frame, admission, reload, interruption, cleanup, 390/1280");return;
    }
    async function verifyRejectedWrites(form, versionField, staleValue){
        await evaluate("(()=>{const f="+form+";window.savedVersion=f.elements["+JSON.stringify(versionField)+"].value;f.elements["+JSON.stringify(versionField)+"].value="+JSON.stringify(staleValue)+";f.querySelector('.btn-primary').click()})()");
        await until(()=>evaluate("!!document.querySelector('.exam-feedback a')"),"inline version conflict");
        await evaluate(form+".elements["+JSON.stringify(versionField)+"].value=window.savedVersion");
        await evaluate("window.realFetch=window.fetch;window.fetch=()=>Promise.reject(TypeError('offline'));"+form+".querySelector('.btn-primary').click()");
        await until(()=>evaluate("document.querySelector('.exam-feedback')?.textContent.includes('Chưa xác định')"),"offline before POST");
        await evaluate("window.fetch=window.realFetch");
    }
    async function markEditor(form){
        await evaluate("(()=>{const b="+form+".querySelector('.btn-primary');b.scrollIntoView({block:'center'});b.focus({preventScroll:true});window.editorMetric={top:b.getBoundingClientRect().top,start:performance.now(),resources:performance.getEntriesByType('resource').length}})()");
    }
    async function checkEditor(form,label){
        const m=await evaluate("(()=>{const b="+form+".querySelector('.btn-primary');return {deltaPx:Math.round(b.getBoundingClientRect().top-editorMetric.top),focused:document.activeElement===b,ms:Math.round(performance.now()-editorMetric.start),requests:performance.getEntriesByType('resource').length-editorMetric.resources}})()");
        console.log("METRIC "+label,m);
        if(!m.focused || Math.abs(m.deltaPx)>3)throw Error("editor focus/scroll "+label);
    }
    async function verifyExpiredSession(form){
        await call("Network.clearBrowserCookies");
        await evaluate(form+".requestSubmit("+form+".querySelector('button'))");
        await until(()=>evaluate("location.pathname.endsWith('/login')"),"expired session");
    }
    async function verifyFragmentRecovery(form, fields){
        await evaluate("window.originalFetch=window.fetch;window.writeCount=0;window.fetch=(url,opts)=>{if(opts.method?.toUpperCase()==='POST'){window.writeCount++;return window.originalFetch(url,opts)}return Promise.reject(TypeError('fixture offline'))}");
        await evaluate("(()=>{const f="+form+";"+fields+";f.querySelector('.btn-primary').click()})()");
        await until(()=>evaluate("!!document.querySelector('.exam-feedback button')"),"committed POST and failed GET");
        await evaluate("window.fetch=window.originalFetch;document.querySelector('.exam-feedback button').click()");
        await until(()=>evaluate("!document.querySelector('.exam-feedback')"),"GET recovery");
        if(!await evaluate("window.writeCount===1"))throw Error("duplicate write during reconciliation");
    }
    if(process.argv.includes("--admin-ui")){
        const form="document.querySelector('form[data-crud-write]')";
        await navigate("admin/users/new");
        await until(()=>evaluate("!!document.querySelector('.exam-toast') && !!"+form),"new account form");
        await evaluate("(()=>{const f="+form+";f.elements.name.value='UX Account';f.elements.email.value='ux@attempt.invalid';f.elements.code.value='UX_ACCOUNT';f.elements.role.value='STUDENT';f.elements.password.value=f.elements.confirm.value="+JSON.stringify(password)+";f.requestSubmit(f.querySelector('button'))})()");
        await until(()=>evaluate("location.pathname.endsWith('/admin/users')"),"account created");
        await navigate("admin/users?q=UX_ACCOUNT");
        await until(()=>evaluate("!!document.querySelector('.exam-toast') && document.querySelector('tbody')?.rows.length===1"),"filtered account");
        const editPath=await evaluate("document.querySelector('tbody a[href*=edit]').href");
        const rolesPath=await evaluate("document.querySelector('tbody a[href*=roles]').href");
        await evaluate("window.started=performance.timeOrigin;document.querySelector('#search input').value='pending filter'");
        for(const next of ["unlock","lock"]){
            await evaluate("(()=>{const f="+form+";f.closest('details').open=true;f.querySelector('button').click()})()");
            await until(()=>evaluate(form+"?.getAttribute('action')==='users/"+next+"'"),"account status "+next);
            if(!await evaluate("window.started===performance.timeOrigin && document.querySelector('#search input').value==='pending filter'"))throw Error("directory state lost");
        }
        await navigate(editPath);
        await until(()=>evaluate("!!document.querySelector('.exam-toast') && !!"+form+".elements.phone"),"profile");
        for(const width of [390,1280]){
            await call("Emulation.setDeviceMetricsOverride",{width,height:900,deviceScaleFactor:1,mobile:false});
            await markEditor(form);
            const version=await evaluate(form+".elements.version.value");
            await evaluate("window.started=performance.timeOrigin;"+form+".elements.phone.value='090000"+width+"';"+form+".querySelector('button').click()");
            await until(()=>evaluate(form+".elements.version.value!=="+JSON.stringify(version)),"profile update");
            if(!await evaluate("window.started===performance.timeOrigin && document.documentElement.scrollWidth<=innerWidth"))throw Error("profile layout/navigation");
            await checkEditor(form,"UX.3 profile "+width);
        }
        await verifyRejectedWrites(form,"version","2000-01-01T00:00:00");
        await navigate(editPath);
        await until(()=>evaluate("!!document.querySelector('.exam-toast') && !!"+form+"?.elements.phone && !document.querySelector('.exam-feedback')"),"reopen profile");
        await verifyFragmentRecovery(form,"f.elements.name.value='UX Account updated'");
        await navigate(rolesPath);
        const role="document.querySelector('input[value=TEACHER]').form.querySelector('button')";
        for(const action of ["grant","revoke"]){
            await until(()=>evaluate("!!document.querySelector('.exam-toast') && "+role+".value==="+JSON.stringify(action)),"role form");
            await evaluate("window.started=performance.timeOrigin;"+role+".click()");
            await until(()=>evaluate(role+".value!=="+JSON.stringify(action)),"role change");
            if(!await evaluate("window.started===performance.timeOrigin"))throw Error("role navigation");
        }
        await navigate(editPath);
        await until(()=>evaluate("!!document.querySelector('.exam-toast') && !!"+form+"?.elements.phone"),"profile session check");
        await verifyExpiredSession(form);
        console.log("PASS UX.3 Edge create, filtered lock/unlock, two profile edits, grant/revoke and 390/1280");
        return;
    }
    if(process.argv.includes("--academic-ui")){
        const form="document.querySelector('form[data-crud-write]')";
        async function open(path){await navigate(path);await until(()=>evaluate("!!document.querySelector('.exam-toast') && location.pathname.endsWith("+JSON.stringify(path.split("?")[0])+")"),path);}
        // 1. Subjects: create (with HTML chars for XSS check), edit 390/1280, conflict, offline, recovery, archive blocked on referenced subject, archive clean subject
        await open("admin/subjects/new");
        await evaluate("(()=>{const f="+form+";f.elements.code.value='UXSUB4';f.elements.name.value='<b>Môn UX4</b> & kiểm thử';f.elements.description.value='Mô tả ban đầu';f.requestSubmit(f.querySelector('button'))})()");
        await until(()=>evaluate("location.pathname.endsWith('/admin/subjects/detail') && document.querySelector('h1')?.textContent==='<b>Môn UX4</b> & kiểm thử'"),"subject created");
        if(await evaluate("!!document.querySelector('h1 b')"))throw Error("XSS in subject name");
        const subjectId=await evaluate("new URL(location.href).searchParams.get('id')");
        await open("admin/subjects/edit?id="+subjectId);
        for(const width of [390,1280]){
            await call("Emulation.setDeviceMetricsOverride",{width,height:900,deviceScaleFactor:1,mobile:false});
            await markEditor(form);
            const v=await evaluate(form+".elements.version.value");
            await evaluate("(()=>{const f="+form+";window.started=performance.timeOrigin;f.elements.description.value='Mô tả UX4 "+width+"';const b=f.querySelector('.btn-primary');b.click();b.click()})()");
            await until(()=>evaluate(form+".elements.version.value!=="+JSON.stringify(v)),"subject edit "+width);
            if(!await evaluate("window.started===performance.timeOrigin && document.documentElement.scrollWidth<=innerWidth"))throw Error("subject layout/navigation");
            await checkEditor(form,"UX.4 subject "+width);
        }
        await verifyRejectedWrites(form,"version","2000-01-01T00:00:00");
        await open("admin/subjects/edit?id="+subjectId);
        await until(()=>evaluate("!document.querySelector('.exam-feedback')"),"reopen subject edit");
        await verifyFragmentRecovery(form,"f.elements.description.value='Mô tả UX4 recovery'");
        // Referenced subject id=1 cannot be archived -> inline 409, no reload
        await open("admin/subjects/detail?id=1");
        await evaluate("(()=>{window.started=performance.timeOrigin;const f="+form+";f.closest('details').open=true;f.querySelector('button').click()})()");
        await until(()=>evaluate("document.querySelector('.exam-feedback')?.textContent.includes('lớp học phần')"),"referenced subject 409");
        if(!await evaluate("window.started===performance.timeOrigin"))throw Error("referenced subject reloaded");
        // Unreferenced subject archived in place
        await open("admin/subjects/detail?id="+subjectId);
        await evaluate("(()=>{window.started=performance.timeOrigin;const f="+form+";f.closest('details').open=true;f.querySelector('button').click()})()");
        await until(()=>evaluate("document.querySelector('.page-header')?.textContent.includes('ARCHIVED') && !document.querySelector('form[action=archive]')"),"subject archived in place");
        if(!await evaluate("window.started===performance.timeOrigin"))throw Error("subject archive reloaded");

        // 2. Topics: create parent + child, edit in place (stamp, double click, 409, recovery)
        await open("admin/topics/new");
        await evaluate("(()=>{const f="+form+";f.elements.subject.value='1';f.elements.subject.dispatchEvent(new Event('change'));f.elements.code.value='UXT_P';f.elements.name.value='Chủ đề cha UX4';f.elements.order.value='1';f.requestSubmit(f.querySelector('.btn-primary'))})()");
        await until(()=>evaluate("location.pathname.endsWith('/admin/topics/detail')"),"parent topic created");
        const topicId=await evaluate("new URL(location.href).searchParams.get('id')");
        await open("admin/topics/edit?id="+topicId);
        await markEditor(form);
        const oldStamp=await evaluate(form+".elements.stamp.value");
        await evaluate("(()=>{const f="+form+";window.started=performance.timeOrigin;f.elements.name.value='Chủ đề cha UX4 sửa';f.elements.order.value='2';const b=f.querySelector('.btn-primary');b.click();b.click()})()");
        await until(()=>evaluate(form+".elements.stamp.value!=="+JSON.stringify(oldStamp)),"topic updated");
        if(!await evaluate("window.started===performance.timeOrigin"))throw Error("topic edit navigated");
        await checkEditor(form,"UX.4 topic 1280");
        await verifyRejectedWrites(form,"stamp","-1");
        await open("admin/topics/edit?id="+topicId);
        await verifyFragmentRecovery(form,"f.elements.name.value='Chủ đề cha UX4 phục hồi'");

        // 3. Classes & class_students: create, edit 390/1280, join invalid code inline error, join valid student preserving filter draft, leave -> rejoin in place preserving scroll/focus/filter, archive class in place
        await open("admin/classes/new");
        await evaluate("(()=>{const f="+form+";f.elements.code.value='UXCLS4';f.elements.name.value='Lớp hành chính UX4';f.elements.year.value='2026-2027';f.requestSubmit(f.querySelector('.btn-primary'))})()");
        await until(()=>evaluate("location.pathname.endsWith('/admin/classes/detail') && document.querySelector('h1')?.textContent==='Lớp hành chính UX4'"),"class created");
        const classId=await evaluate("new URL(location.href).searchParams.get('id')");
        await open("admin/classes/edit?id="+classId);
        for(const width of [390,1280]){
            await call("Emulation.setDeviceMetricsOverride",{width,height:900,deviceScaleFactor:1,mobile:false});
            await markEditor(form);
            const v=await evaluate(form+".elements.version.value");
            await evaluate("window.started=performance.timeOrigin;"+form+".elements.name.value='Lớp UX4 "+width+"';"+form+".querySelector('.btn-primary').click()");
            await until(()=>evaluate(form+".elements.version.value!=="+JSON.stringify(v)),"class edit "+width);
            if(!await evaluate("window.started===performance.timeOrigin && document.documentElement.scrollWidth<=innerWidth"))throw Error("class edit layout/nav");
            await checkEditor(form,"UX.4 class "+width);
        }
        await open("admin/classes/detail?id="+classId);
        await evaluate("window.started=performance.timeOrigin;document.querySelector('#filters input[name=q]').value='giữ bộ lọc dở'");
        // Invalid student code shows inline feedback without reload and preserves typed code
        await evaluate("(()=>{const f=document.querySelector('form[data-form-key=class-join]');f.elements.studentCode.value='NO_SUCH_SV';f.requestSubmit(f.querySelector('button'))})()");
        await until(()=>evaluate("!!document.querySelector('form[data-form-key=class-join] .exam-feedback')"),"invalid student code feedback");
        if(!await evaluate("window.started===performance.timeOrigin && document.querySelector('#filters input[name=q]').value==='giữ bộ lọc dở' && document.querySelector('#student-code').value==='NO_SUCH_SV'"))throw Error("join error lost draft/filter");
        // Valid student join updates roster in place and keeps filter input untouched
        await evaluate("(()=>{const f=document.querySelector('form[data-form-key=class-join]');f.elements.studentCode.value='UX_SV4';f.requestSubmit(f.querySelector('button'))})()");
        await until(()=>evaluate("document.querySelector('.class-roster')?.textContent.includes('UX_SV4')"),"student joined in place");
        if(!await evaluate("window.started===performance.timeOrigin && document.querySelector('#filters input[name=q]').value==='giữ bộ lọc dở'"))throw Error("join lost filter");
        // Leave -> rejoin in place with row focus & scroll check
        for(const nextAction of ["rejoin","leave"]){
            const rowBtn="document.querySelector('tr[data-row-key] form button')";
            await evaluate("(()=>{const b="+rowBtn+";b.scrollIntoView({block:'center'});b.focus({preventScroll:true});window.rowTop=b.getBoundingClientRect().top;window.rowStart=performance.now();window.rowReq=performance.getEntriesByType('resource').length;b.click()})()");
            await until(()=>evaluate(rowBtn+"?.value==="+JSON.stringify(nextAction)),"membership "+nextAction);
            const m=await evaluate("(()=>{const b="+rowBtn+";return {deltaPx:Math.round(b.getBoundingClientRect().top-rowTop),focused:document.activeElement===b,ms:Math.round(performance.now()-rowStart),requests:performance.getEntriesByType('resource').length-rowReq,filter:document.querySelector('#filters input[name=q]').value}})()");
            console.log("METRIC UX.4 membership->"+nextAction,m);
            if(!m.focused || Math.abs(m.deltaPx)>3 || m.filter!=='giữ bộ lọc dở' || !await evaluate("window.started===performance.timeOrigin"))throw Error("membership scroll/focus/filter");
        }
        // Archive class in place -> hides join form, updates header badge to ARCHIVED, keeps filter draft
        await evaluate("(()=>{const f=document.querySelector('form[action=archive]');f.closest('details').open=true;f.querySelector('button').click()})()");
        await until(()=>evaluate("document.querySelector('[data-crud-part=header]')?.textContent.includes('ARCHIVED') && !document.querySelector('form[data-form-key=class-join]')"),"class archived in place");
        if(!await evaluate("window.started===performance.timeOrigin && document.querySelector('#filters input[name=q]').value==='giữ bộ lọc dở'"))throw Error("class archive lost filter/nav");

        // 4. Offerings & teacher reassignment & close
        await open("admin/offerings/new");
        await evaluate("(()=>{const f="+form+";f.elements.subject.value='1';f.elements.schoolClass.value='1';f.elements.year.value='2026-2027';f.elements.semester.value='2';f.elements.teacher.value='2';f.requestSubmit(f.querySelector('.btn-primary'))})()");
        await until(()=>evaluate("location.pathname.endsWith('/admin/offerings/detail')"),"offering created");
        const offeringId=await evaluate("new URL(location.href).searchParams.get('id')");
        await open("admin/offerings/edit?id="+offeringId);
        await markEditor(form);
        const offVer=await evaluate(form+".elements.version.value");
        await evaluate("window.started=performance.timeOrigin;"+form+".elements.teacher.value='2';"+form+".querySelector('.btn-primary').click()");
        await until(()=>evaluate(form+".elements.version.value!=="+JSON.stringify(offVer)),"offering reassigned");
        if(!await evaluate("window.started===performance.timeOrigin"))throw Error("offering edit navigated");
        await checkEditor(form,"UX.4 offering 1280");
        await verifyRejectedWrites(form,"version","999999");

        // 5. Enrollments: create, duplicate 409 inline, withdraw in place, then close offering in place
        await open("admin/enrollments/new");
        await evaluate("(()=>{const f="+form+";f.elements.offering.value="+JSON.stringify(offeringId)+";f.elements.student.value='3';f.requestSubmit(f.querySelector('.btn-primary'))})()");
        await until(()=>evaluate("location.pathname.endsWith('/admin/enrollments/detail') && document.body.textContent.includes('ENROLLED')"),"enrollment created");
        const enrollUrl=await evaluate("location.href");
        await open("admin/enrollments/new");
        await evaluate("(()=>{window.started=performance.timeOrigin;const f="+form+";f.elements.offering.value="+JSON.stringify(offeringId)+";f.elements.student.value='3';f.requestSubmit(f.querySelector('.btn-primary'))})()");
        await until(()=>evaluate("document.querySelector('.exam-feedback')?.textContent.includes('đã có ghi danh')"),"duplicate enrollment 409");
        if(!await evaluate("window.started===performance.timeOrigin"))throw Error("duplicate enrollment navigated");
        await navigate(enrollUrl);
        await until(()=>evaluate("!!document.querySelector('.exam-toast') && !!document.querySelector('[formaction=withdraw]')"),"enrollment detail");
        await evaluate("window.started=performance.timeOrigin;document.querySelector('[formaction=withdraw]').click()");
        await until(()=>evaluate("document.querySelector('[data-crud-region=enrollment-detail]')?.textContent.includes('WITHDRAWN') && !document.querySelector('[formaction=withdraw]')"),"enrollment withdrawn in place");
        if(!await evaluate("window.started===performance.timeOrigin"))throw Error("withdraw navigated");

        // Close offering in place
        await open("admin/offerings/detail?id="+offeringId);
        await evaluate("(()=>{window.started=performance.timeOrigin;const f=document.querySelector('form[action=close]');f.closest('details').open=true;f.querySelector('button').click()})()");
        await until(()=>evaluate("document.querySelector('[data-crud-region=offering-detail]')?.textContent.includes('CLOSED') && !document.querySelector('form[action=close]')"),"offering closed in place");
        if(!await evaluate("window.started===performance.timeOrigin"))throw Error("offering close navigated");

        // Verify expired session redirect on academic edit form
        await open("admin/subjects/edit?id=1");
        await verifyExpiredSession(form);
        console.log("PASS UX.4 Edge subjects, topics, classes/members, offerings, enrollments in-place CRUD, 409, recovery, 390/1280 and session expiry");
        return;
    }
    if(process.argv.includes("--ux5-ui")){
        const detailPath="teacher/proctoring/reviews/detail?attempt="+id;
        await navigate(detailPath);
        await until(()=>evaluate("!!document.querySelector('.exam-toast') && document.querySelectorAll('.event-card.pending').length===5"),"ux5 review detail");
        const ids=await evaluate("[...document.querySelectorAll('.event-card.pending')].map(el=>el.id)");
        const card=i=>"document.getElementById("+JSON.stringify(ids[i])+")";

        // 1. Client-side inline validation (aria-invalid + feedback + error toast) & Escape dismiss
        await evaluate(`(()=>{const c=${card(0)};c.querySelector('details').open=true;c.querySelector('button[type=submit]').click()})()`);
        await until(()=>evaluate(`${card(0)}.querySelector('select[name=decision]')?.getAttribute('aria-invalid')==='true' && !!${card(0)}.querySelector('.exam-feedback[data-validation=true]') && document.querySelector('.exam-toast')?.classList.contains('is-error')`),"inline validation");
        await evaluate("document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))");
        if(!await evaluate("document.querySelector('.exam-toast').hidden===true"))throw Error("Escape did not dismiss toast");
        await evaluate(`(()=>{const s=${card(0)}.querySelector('select[name=decision]');s.value='VALID_EVENT';s.dispatchEvent(new Event('change',{bubbles:true}))})()`);
        await until(()=>evaluate(`!${card(0)}.querySelector('[aria-invalid]') && !${card(0)}.querySelector('.exam-feedback')`),"validation cleared");

        // 2. Open sibling <details> + unsaved draft, observe loading state, prevent double submit, preserve scroll/focus & XSS escape
        await evaluate(`(()=>{
            const c1=${card(1)};c1.querySelector('details').open=true;
            c1.querySelector('select[name=decision]').value='WARNING';
            c1.querySelector('textarea[name=reason]').value='Bản nháp sự kiện 2 chưa lưu';
            const c0=${card(0)};c0.scrollIntoView({block:'center'});
            c0.querySelector('textarea[name=reason]').value='<b>Xác nhận UX5</b> & ghi chú';
            window.started=performance.timeOrigin;
            window.rowTop=c0.getBoundingClientRect().top;
            window.reqStart=performance.getEntriesByType('resource').length;
            window.t0=performance.now();
            window.ux5Posts=0;window.loadingObserved=false;
            window.realFetch=window.fetch.bind(window);
            window.fetch=async (u,o)=>{
                if(o?.method?.toLowerCase()==='post'){
                    window.ux5Posts++;
                    const f=c0.querySelector('form');
                    const b=f.querySelector('button[type=submit]');
                    if(f.getAttribute('aria-busy')==='true' && b.dataset.loading==='true') window.loadingObserved=true;
                    await new Promise(r=>setTimeout(r,150));
                }
                return window.realFetch(u,o);
            };
            const btn=c0.querySelector('button[type=submit]');
            btn.focus({preventScroll:true});btn.click();btn.click();
        })()`);
        await until(()=>evaluate(`${card(0)}?.classList.contains('reviewed')`),"event 1 reviewed");
        await evaluate("window.fetch=window.realFetch");
        const m1=await evaluate(`(()=>{
            const c0=${card(0)},c1=${card(1)},t=document.querySelector('.exam-toast');
            return {
                sameDoc:window.started===performance.timeOrigin,
                posts:window.ux5Posts,
                loading:window.loadingObserved,
                toastTone:t.classList.contains('is-success') && !t.hidden,
                escaped:c0.querySelector('.review-history')?.textContent.includes('<b>Xác nhận UX5</b> & ghi chú') && !c0.querySelector('.review-history b'),
                focused:document.activeElement===c0,
                deltaPx:Math.round(c0.getBoundingClientRect().top-window.rowTop),
                ms:Math.round(performance.now()-window.t0),
                requests:performance.getEntriesByType('resource').length-window.reqStart,
                siblingOpen:c1.querySelector('details')?.open===true,
                siblingDecision:c1.querySelector('select[name=decision]')?.value,
                siblingDraft:c1.querySelector('textarea[name=reason]')?.value
            };
        })()`);
        console.log("METRIC UX.5 review-detail 1280",m1);
        if(!m1.sameDoc || m1.posts!==1 || !m1.loading || !m1.toastTone || !m1.escaped || !m1.focused || Math.abs(m1.deltaPx)>3
            || !m1.siblingOpen || m1.siblingDecision!=='WARNING' || m1.siblingDraft!=='Bản nháp sự kiện 2 chưa lưu')
            throw Error("UX.5 review-detail 1280 check failed: "+JSON.stringify(m1));

        // 3. Responsive 390px review in-place & 1280px check
        await call("Emulation.setDeviceMetricsOverride",{width:390,height:900,deviceScaleFactor:1,mobile:false});
        if(!await evaluate("document.documentElement.scrollWidth<=innerWidth"))throw Error("review-detail 390 overflow before");
        await evaluate(`(()=>{const c1=${card(1)};window.t390=performance.now();window.req390=performance.getEntriesByType('resource').length;c1.querySelector('button[type=submit]').click()})()`);
        await until(()=>evaluate(`${card(1)}?.classList.contains('reviewed')`),"event 2 reviewed 390");
        const m390=await evaluate("({sameDoc:window.started===performance.timeOrigin,overflow:document.documentElement.scrollWidth>innerWidth,ms:Math.round(performance.now()-window.t390),requests:performance.getEntriesByType('resource').length-window.req390})");
        console.log("METRIC UX.5 review-detail 390",m390);
        if(!m390.sameDoc || m390.overflow)throw Error("UX.5 review-detail 390 failed");
        await call("Emulation.setDeviceMetricsOverride",{width:1280,height:900,deviceScaleFactor:1,mobile:false});
        if(!await evaluate("document.documentElement.scrollWidth<=innerWidth"))throw Error("review-detail 1280 overflow");

        // 4. 409 conflict with text/plain message + warning toast on stale review form (event 3)
        await evaluate(`(async()=>{
            const f=${card(2)}.querySelector('form');
            const data=new URLSearchParams(new FormData(f));
            data.set('decision','VALID_EVENT');data.set('reason','concurrent tab');
            const r=await fetch(f.getAttribute('action'),{method:'POST',headers:{'X-Partial-Update':'crud-form'},body:data});
            if(r.status!==204)throw Error('seed conflict '+r.status);
            ${card(2)}.querySelector('details').open=true;
            f.elements.decision.value='FALSE_POSITIVE';
            f.querySelector('button[type=submit]').click();
        })()`);
        await until(()=>evaluate(`${card(2)}.querySelector('.exam-feedback.is-warning')?.textContent.includes('đã được xem xét') && document.querySelector('.exam-toast')?.classList.contains('is-warning') && !!${card(2)}.querySelector('.exam-feedback a')`),"review 409 warning");
        if(!await evaluate("window.started===performance.timeOrigin"))throw Error("review 409 navigated");

        // 5. Committed POST + failed GET fragment recovery (event 4)
        await navigate(detailPath);
        await until(()=>evaluate("!!document.querySelector('.exam-toast') && document.querySelectorAll('.event-card.pending').length===2"),"reopen review detail");
        await evaluate(`(()=>{
            const c3=${card(3)};c3.querySelector('details').open=true;
            c3.querySelector('select[name=decision]').value='VALID_EVENT';
            window.origFetch=window.fetch.bind(window);window.ux5Writes=0;
            window.fetch=(u,o)=>{if(o?.method?.toUpperCase()==='POST'){window.ux5Writes++;return window.origFetch(u,o);}return Promise.reject(TypeError('offline get'));};
            c3.querySelector('button[type=submit]').click();
        })()`);
        await until(()=>evaluate(`${card(3)}.querySelector('.exam-feedback.is-warning button') && document.querySelector('.exam-toast')?.classList.contains('is-warning')`),"review committed GET fail");
        await evaluate(`window.fetch=window.origFetch;${card(3)}.querySelector('.exam-feedback button').click()`);
        await until(()=>evaluate(`${card(3)}?.classList.contains('reviewed') && document.querySelector('.exam-toast')?.classList.contains('is-success')`),"review GET recovery");
        if(!await evaluate("window.ux5Writes===1"))throw Error("review GET recovery retried POST");

        // 6. Expired session redirect on event 5
        await call("Network.clearBrowserCookies");
        await evaluate(`(()=>{const c4=${card(4)};c4.querySelector('details').open=true;c4.querySelector('select[name=decision]').value='VALID_EVENT';c4.querySelector('button[type=submit]').click()})()`);
        await until(()=>evaluate("location.pathname.endsWith('/login')"),"review expired session");
        console.log("PASS UX.5 Edge review-detail partial update, validation, Escape, 3-tone toast, loading, dirty/open preservation, 409, GET recovery, 390/1280 and session expiry");
        return;
    }
    if(process.argv.includes("--ux5-admin")){
        await navigate("admin/users/roles?id=1");
        await until(()=>evaluate("!!document.querySelector('.exam-toast') && !!document.querySelector('input[name=confirm]')"),"admin roles page");
        await evaluate("(()=>{window.started=performance.timeOrigin;const f=document.querySelector('input[name=confirm]').form;f.elements.confirm.checked=true;f.querySelector('button').click()})()");
        await until(()=>evaluate("!!document.querySelector('.exam-feedback.is-warning') && document.querySelector('.exam-toast')?.classList.contains('is-warning')"),"last admin 409 warning");
        const msg=await evaluate("document.querySelector('.exam-feedback').textContent");
        if(!await evaluate("window.started===performance.timeOrigin") || msg.includes("Phiên bản hoặc trạng thái đã thay đổi"))
            throw Error("Expected detailed text/plain 409 message on changeRole, got: "+msg);
        console.log("PASS UX.5 Edge admin changeRole text/plain 409 + warning toast:",msg.trim());
        return;
    }
    if(process.argv.includes("--catalog-ui")){
        const form="document.querySelector('form[data-crud-write]')";
        async function open(path){await navigate(path);await until(()=>evaluate("!!document.querySelector('.exam-toast') && !!"+form+" && location.pathname.endsWith("+JSON.stringify(path.split("?")[0])+")"),path);}
        async function edit(fields){
            const old=await evaluate(form+".elements.stamp.value");
            await evaluate("(()=>{const f="+form+";window.started=performance.timeOrigin;"+fields+";const b=f.querySelector('.btn-primary');b.click();b.click()})()");
            await until(()=>evaluate(form+".elements.stamp.value!=="+JSON.stringify(old)),"catalog stamp");
            if(!await evaluate("window.started===performance.timeOrigin"))throw Error("catalog navigation");
        }
        await open("teacher/banks/edit?id=1");
        const screenshot=join(profile,"catalog.png");
        await writeFile(screenshot,Buffer.from((await call("Page.captureScreenshot")).data,"base64"));
        console.log("UX.2 bank editor screenshot",screenshot);
        await evaluate("(()=>{const f="+form+";window.originalStamp=f.elements.stamp.value;f.elements.stamp.value='-1';f.elements.description.value='pending bank';f.querySelector('.btn-primary').click()})()");
        try{await until(()=>evaluate("!!document.querySelector('.exam-feedback a')"),"catalog version conflict");}
        catch(e){console.log(await evaluate("({path:location.pathname,notice:document.querySelector('.exam-feedback')?.textContent,invalid:[...document.querySelectorAll(':invalid')].map(x=>x.name),scripts:[...document.scripts].map(s=>s.src.split('/').pop())})"));throw e;}
        if(!await evaluate(form+".elements.description.value==='pending bank'"))throw Error("lost bank draft");
        await evaluate(form+".elements.stamp.value=window.originalStamp");
        await edit("f.elements.description.value='UX bank test'");
        await verifyRejectedWrites(form,"stamp","-1");
        await open("teacher/banks/edit?id=1");
        await until(()=>evaluate("!document.querySelector('.exam-feedback')"),"reopen bank");
        await verifyFragmentRecovery(form,"f.elements.description.value='UX bank recovery'");
        await open("teacher/questions/new");
        await evaluate("(()=>{const f="+form+";f.elements.bank.value='1';f.elements.content.value='UX catalog original';f.elements.option[0].value='First';f.elements.option[1].value='Second';f.elements.correct[0].checked=true;f.querySelector('.btn-primary').click()})()");
        await until(()=>evaluate("location.pathname.endsWith('/detail') && !!document.querySelector('[formaction$=publish]')"),"question created");
        const questionId=await evaluate("new URL(location.href).searchParams.get('id')");
        await open("teacher/questions/edit?id="+questionId);
        for(const width of [390,1280]){
            await call("Emulation.setDeviceMetricsOverride",{width,height:900,deviceScaleFactor:1,mobile:false});
            await markEditor(form);
            await edit("f.elements.content.value='UX catalog "+width+"';f.elements.difficulty.value='HARD'");
            if(!await evaluate("document.documentElement.scrollWidth<=innerWidth"))throw Error("catalog overflow");
            await checkEditor(form,"UX.2 question "+width);
        }
        await navigate("teacher/questions/detail?id="+questionId);
        await until(()=>evaluate("!!document.querySelector('.exam-toast') && !!document.querySelector('[formaction$=publish]')"),"publish form");
        await evaluate("window.started=performance.timeOrigin;document.querySelector('[formaction$=publish]').click()");
        await until(()=>evaluate("document.querySelector('.page-header').textContent.includes('PUBLISHED')"),"published");
        await evaluate("document.querySelector('[formaction$=archive]').click()");
        await until(()=>evaluate("document.querySelector('.page-header').textContent.includes('ARCHIVED')"),"archived");
        if(!await evaluate("window.started===performance.timeOrigin"))throw Error("question status navigation");
        await open("teacher/banks/edit?id=1");
        await verifyExpiredSession(form);
        console.log("PASS UX.2 Edge bank edit, question create, consecutive versions, publish/archive, double click and 390/1280");return;
    }
    if(process.argv.includes("--policy-config")){
        await navigate("teacher/exams?q=fixture&sort=oldest&page=1");
        await until(()=>evaluate("!!document.querySelector('button[value=create]')"),"create form");
        await evaluate("(()=>{const b=document.querySelector('button[value=create]');b.form.elements.title.value='Fallback UI fixture';b.scrollIntoView({block:'center'})})()");
        const coords=await evaluate("(()=>{const r=document.querySelector('button[value=create]').getBoundingClientRect();return {x:r.x+r.width/2,y:r.y+r.height/2}})()");
        await call("Emulation.setScriptExecutionDisabled",{value:true});
        await call("Input.dispatchMouseEvent",{type:"mousePressed",button:"left",clickCount:1,...coords});
        await call("Input.dispatchMouseEvent",{type:"mouseReleased",button:"left",clickCount:1,...coords});
        await pause(1000);
        await call("Emulation.setScriptExecutionDisabled",{value:false});
        await until(()=>evaluate("document.querySelector('h1')?.textContent==='Fallback UI fixture'"),"native POST/PRG");
        await navigate("teacher/exams?q=fixture&sort=oldest&page=1");
        await until(()=>evaluate("!!document.querySelector('button[value=create]')"),"return list");
        await evaluate("(()=>{const b=document.querySelector('button[value=create]');b.form.elements.title.value='Invalid fixture';b.form.elements.count.value=2;b.click()})()");
        await until(()=>evaluate("!!document.querySelector('.exam-feedback')"),"invalid create inline");
        if(!await evaluate("location.search.includes('sort=oldest') && document.querySelector('[name=title]').value==='Invalid fixture'"))throw Error("list state lost");
        await evaluate("document.querySelector('[name=count]').value=''");
        const authStatuses=await evaluate(`(async()=>{
            const f=document.querySelector('button[value=create]').form;
            const data=new URLSearchParams(new FormData(f));
            data.set('csrf','invalid-fixture');
            const opts={method:'POST',headers:{'X-Partial-Update':'exam-form'},body:data};
            return [(await fetch(location.href,opts)).status,(await fetch(location.href,{...opts,credentials:'omit'})).status];
        })()`);
        if(authStatuses.join(",")!=="403,401")throw Error("CSRF/session status "+authStatuses);
        async function submit(action,fields,done){
            const selector='button[name=action][value="'+action+'"]';
            await until(()=>evaluate("!!document.querySelector("+JSON.stringify(selector)+")"),action);
            await evaluate("(()=>{const b=document.querySelector("+JSON.stringify(selector)+");for(const [k,v] of Object.entries("+JSON.stringify(fields)+")){const i=b.form.elements[k];if(i.type==='checkbox')i.checked=v;else i.value=v;}b.click();if(b.value==='create')b.click()})()");
            try { await until(()=>evaluate(done),action+" saved"); }
            catch(error) {
                console.error("Fixture action",action,await evaluate("({title:document.title,feedback:document.querySelector('.exam-feedback')?.textContent,notice:document.querySelector('.exam-toast')?.textContent})"));
                throw error;
            }
        }
        await submit("create",{title:"Policy UI fixture",policy:""},"document.querySelector('h1')?.textContent==='Policy UI fixture'");
        if(!await evaluate("document.querySelector('[name=enforced]').disabled"))throw Error("enforcement available without rules");
        // A stale form must keep its draft and must never retry its write.
        await evaluate("(()=>{const f=document.querySelector('[value=edit]').form;window.uxStamp=f.elements.stamp.value;f.elements.stamp.value='0';f.elements.title.value='Unsaved fixture';f.requestSubmit(f.querySelector('button[value=edit]'))})()");
        await until(()=>evaluate("!!document.querySelector('.exam-feedback a')"),"inline conflict");
        if(!await evaluate("document.querySelector('[name=title]').value==='Unsaved fixture'"))throw Error("409 lost draft");
        await evaluate("(()=>{const f=document.querySelector('[value=edit]').form;f.elements.stamp.value=window.uxStamp;f.elements.title.value=f.elements.title.defaultValue})()");
        await submit("customizePolicy",{policyName:"UI 2/1",focus:true,tabs:2,fullscreen:true,exits:1,paste:true},"document.querySelector('#anti-cheat')?.textContent.includes('UI 2/1')");
        await evaluate(`(() => {
            const filter=document.querySelector("[data-exam-question-filter]");
            filter.scrollIntoView({block:"center"});
            window.pickerView={time:performance.timeOrigin,top:filter.getBoundingClientRect().top};
            document.querySelector('[data-exam-region="picker"] [name="position"]').value="9";
            filter.elements.bank.value="no-filter-fixture-matches";
            filter.requestSubmit();
        })()`);
        await until(()=>evaluate("location.search.includes('bank=no-filter-fixture-matches') && document.querySelector('[data-exam-region=picker] select').options.length===0"),"filtered picker");
        if(!await evaluate(`performance.timeOrigin===window.pickerView.time
            && Math.abs(document.querySelector('[data-exam-question-filter]').getBoundingClientRect().top-window.pickerView.top)<4
            && document.querySelector('[data-exam-region=picker] [name=position]').value==='9'`))throw Error("filter moved scroll or lost draft");
        await evaluate("(()=>{const f=document.querySelector('[data-exam-question-filter]');f.elements.bank.value='';f.requestSubmit()})()");
        await until(()=>evaluate("document.querySelector('[data-exam-region=picker] select').options.length>0"),"reset picker filter");
        console.log("PASS question filter preserves document, scroll and manual position");
        await evaluate("window.uxDocument=performance.timeOrigin;window.uxShift=0;window.uxErrors=0;addEventListener('error',()=>window.uxErrors++);new PerformanceObserver(list=>{for(const e of list.getEntries())if(!e.hadRecentInput)window.uxShift+=e.value}).observe({type:'layout-shift'});document.querySelector('[name=title]').value='Bản nhập chưa lưu'");
        await evaluate("(()=>{const b=document.querySelector('button[value=add]');b.scrollIntoView({block:'center'});b.focus({preventScroll:true});window.uxTop=b.getBoundingClientRect().top;window.uxStart=performance.now()})()");
        const initialRequests=await evaluate("performance.getEntriesByType('resource').length");
        const chosenVersion=await evaluate("document.querySelector('[data-exam-region=picker] select').value");
        await submit("add",{position:"",points:""},"document.querySelector('.exam-item-form [name=position]')?.value==='1'");
        const anchorMetric=await evaluate("({delta:Math.round(document.querySelector('button[value=add]').getBoundingClientRect().top-window.uxTop),ms:Math.round(performance.now()-window.uxStart),focus:document.activeElement.value})");
        console.log("METRIC UX.1 add",JSON.stringify(anchorMetric));
        if(Math.abs(anchorMetric.delta)>3 || anchorMetric.focus!=="add")throw Error("add scroll/focus");
        if(await evaluate("[...document.querySelector('[data-exam-region=picker] select').options].some(o=>o.value==="+JSON.stringify(chosenVersion)+")"))throw Error("included version still selectable");
        await submit("revise",{position:2,points:8},"document.querySelector('.exam-item-form [name=points]').defaultValue==='8.00'");
        await submit("remove",{},"!document.querySelector('button[value=remove]')");
        if(!await evaluate("[...document.querySelector('[data-exam-region=picker] select').options].some(o=>o.value==="+JSON.stringify(chosenVersion)+")"))throw Error("removed version missing from picker");
        await submit("add",{position:1,points:10},"!!document.querySelector('button[value=remove]')");
        if(!await evaluate("performance.timeOrigin===window.uxDocument && document.querySelector('[name=title]').value==='Bản nhập chưa lưu'"))
            throw Error("In-place update lost document or draft");
        console.log("METRIC UX.1 add/revise/remove/add: document navigations=0, resource requests="+
            (await evaluate("performance.getEntriesByType('resource').length")-initialRequests));
        console.log("METRIC UX.1 sequence",await evaluate("({layoutShift:window.uxShift,uncaughtWindowErrors:window.uxErrors})"));
        await evaluate("document.querySelector('[name=title]').value=document.querySelector('[name=title]').defaultValue");
        const renderedTitle="<b>Fixture</b> & bài thi";
        await submit("edit",{title:renderedTitle,duration:32},"document.querySelector('.inline-meta').textContent.includes('32 phút')");
        if(!await evaluate("document.querySelector('h1').textContent==="+JSON.stringify(renderedTitle)+" && !document.querySelector('h1 b')"))
            throw Error("fragment title escaping");
        await submit("edit",{title:"Policy UI fixture"},"document.querySelector('h1').textContent==='Policy UI fixture'");
        await evaluate("window.uxWrites=0;window.uxFetch=window.fetch;window.fetch=async (...args)=>{if(args[1]?.method?.toLowerCase()==='post'){window.uxWrites++;await new Promise(r=>setTimeout(r,250));}return window.uxFetch(...args)}");
        await evaluate("(()=>{const b=document.querySelector('button[value=edit]');b.form.elements.duration.value=33;b.click();b.click()})()");
        await until(()=>evaluate("document.querySelector('.inline-meta').textContent.includes('33 phút')"),"slow save");
        if(!await evaluate("window.uxWrites===1 && performance.timeOrigin===window.uxDocument"))throw Error("duplicate submit");
        await evaluate("window.fetch=window.uxFetch");
        await evaluate("document.querySelector('[name=title]').value='Bản cấu hình cũ'");
        await submit("customizePolicy",{policyName:"UX revised template",focus:true,tabs:2,fullscreen:true,exits:1,paste:true},"document.querySelector('#anti-cheat').textContent.includes('UX revised template')");
        if(!await evaluate("document.querySelector('[value=edit]').form.dataset.conflict==='true' && document.querySelector('[name=title]').value==='Bản cấu hình cũ'"))throw Error("dirty config was rebased over policy change");
        await evaluate("document.querySelector('[name=title]').value=document.querySelector('[name=title]').defaultValue");
        await call("Page.reload");
        await until(()=>evaluate("!!document.querySelector('button[value=edit]') && !document.querySelector('[data-conflict]')"),"reconcile draft");
        // Keep server-side fixture intact for network failures injected before delivery.
        for(const failure of ["offline","503","bad-json","fragment","lost-response"]){
            await evaluate(`(()=>{
                const real=window.fetch.bind(window);
                window.realFixtureFetch=real;
                window.uxPostCount=0;
                window.fetch=async (url,opts)=>{
                    if(opts.method.toLowerCase()==='post'){
                        window.uxPostCount++;
                        if('${failure}'==='offline')throw TypeError('fixture offline');
                        if('${failure}'==='503')return new Response('',{status:503});
                        if('${failure}'==='bad-json')return new Response('invalid');
                        const response=await real(url,opts);
                        if('${failure}'==='lost-response')throw TypeError('fixture response lost');
                        return response;
                    }
                    if('${failure}'==='fragment')throw TypeError('fixture GET unavailable');
                    return real(url,opts);
                };
                document.querySelector('button[value=edit]').click();
            })()`);
            await until(()=>evaluate("!!document.querySelector('.exam-feedback')"),failure);
            if(!await evaluate("window.uxPostCount===1"))throw Error("POST retried: "+failure);
            const message=await evaluate("document.querySelector('.exam-feedback').textContent");
            if(failure==="fragment"){
                if(!message.includes("Đã lưu"))throw Error("lost committed outcome");
                await evaluate("window.fetch=window.realFixtureFetch;document.querySelector('.exam-feedback button').click()");
                await until(()=>evaluate("!document.querySelector('.exam-feedback')"),"partial GET recovery");
                if(!await evaluate("window.uxPostCount===1"))throw Error("GET recovery repeated POST");
            }
            await call("Page.reload");
            await until(()=>evaluate("!!document.querySelector('button[value=edit]') && !window.uxPostCount"),"refresh official data");
        }
        console.log("PASS UX.1 stale stamp, retained draft, slow double-click, network before/after commit, malformed JSON, 503 and fragment recovery by GET");
        await submit("enforcement",{enforced:true,limit:3,penalty:2},"document.querySelector('#anti-cheat')?.textContent.includes('sau 3 cảnh báo')");
        await evaluate("(()=>{const f=document.querySelector('[value=enforcement]').form;f.elements.penalty.value=999;f.requestSubmit(f.querySelector('button'));})()");
        await until(()=>evaluate("document.querySelector('[value=enforcement]').form.querySelector('.exam-feedback')?.textContent.includes('Điểm trừ')"),"inline penalty validation");
        await evaluate("(()=>{const p=document.querySelector('[value=enforcement]').form.elements.penalty;p.value=p.defaultValue})()");
        for(const width of [390,1280]){
            await call("Emulation.setDeviceMetricsOverride",{width,height:900,deviceScaleFactor:1,mobile:false});
            await evaluate("document.querySelector('#anti-cheat').scrollIntoView()");
            const shot=await call("Page.captureScreenshot",{format:"png"});
            await writeFile(join("target","policy-"+width+".png"),Buffer.from(shot.data,"base64"));
            if(!await evaluate("document.documentElement.scrollWidth<=innerWidth"))throw Error("exam horizontal overflow");
        }
        await submit("PUBLISHED",{},"!!document.querySelector('button[value=CLOSED]') && !document.querySelector('[name=enforced]')");
        if(process.env.EXAM_UI_ONLY==="1"){
            for(const scope of ["COURSE","STUDENT","CLASS"]){
                await evaluate(`(()=>{const f=[...document.querySelectorAll('details form')].find(f=>f.elements.scope.value==='${scope}');f.closest('details').open=true;f.elements.opens.value='2080-01-01T00:00';f.elements.closes.value='2080-01-01T12:00';f.querySelector('[value=assign]').click()})()`);
                await until(()=>evaluate("!!document.querySelector('button[value=cancel]')"),scope+" assignment");
                await evaluate("document.querySelector('button[value=cancel]').click()");
                await until(()=>evaluate("!document.querySelector('button[value=cancel]')"),scope+" cancellation");
            }
        }
        await evaluate("(()=>{const f=[...document.forms].find(f=>f.elements.scope?.value==='PUBLIC');f.closest('details').open=true;f.elements.opens.value='2080-01-01T00:00';f.elements.closes.value='2090-01-01T00:00';f.querySelector('[value=assign]').click()})()");
        const assigned="!!document.querySelector('button[value=cancel]')";
        await until(()=>evaluate(assigned+" || !!document.querySelector('[name=confirmOverlap]')"),"assign student");
        if(!await evaluate(assigned))await evaluate("document.querySelector('[name=confirmOverlap]').click()");
        await until(()=>evaluate(assigned),"assignment saved");
        await evaluate("window.uxPublished=performance.timeOrigin");
        async function publicSchedule(action,closing,done) {
            const opening=action==="assign"?"2020-01-01T00:00":"2080-01-01T00:00";
            await evaluate(`(()=>{const f=[...document.forms].find(f=>f.elements.scope?.value==='PUBLIC' && f.elements.closes);f.closest('details').open=true;f.elements.opens.value='${opening}';f.elements.closes.value='${closing}';f.querySelector('[value=${action}]').click()})()`);
            await until(()=>evaluate(done+" || !!document.querySelector('dialog[open] [name=confirmOverlap]')"),action);
            if(!await evaluate(done))await evaluate("document.querySelector('dialog[open] [name=confirmOverlap]').click()");
            await until(()=>evaluate(done),action+" committed");
        }
        await publicSchedule("reschedule","2089-01-01T00:00","document.querySelector('[data-exam-region=calendar]').textContent.includes('2089')");
        await evaluate("document.querySelector('button[value=cancel]').click()");
        await until(()=>evaluate("!document.querySelector('button[value=cancel]')"),"cancel saved");
        await publicSchedule("assign","2090-01-01T00:00",assigned);
        if(!await evaluate("window.uxPublished===performance.timeOrigin && document.querySelector('details[open] form').elements.scope.value==='PUBLIC'"))throw Error("assignment panel reset");
        // Clear this isolated browser profile, keeping the Java runner's teacher session valid.
        await call("Network.clearBrowserCookies");
        await evaluate("document.querySelector('button[value=cancel]').click()");
        await until(()=>evaluate("location.pathname.endsWith('/login') && !!document.querySelector('input[type=password]')"),"expired session login");
        console.log("PASS Edge policy create, thresholds 2/1, enforcement 3/2, published snapshot and assignment");return;
    }
    if(process.argv.includes("--policy-student")){
        await navigate("student/attempts?action=start&focus=1&exam="+id);
        await until(()=>evaluate("document.body.textContent.includes('ẩn trang quá 2 lần')"),"student rules");
        await evaluate("document.querySelector('button[value=start]').click()");
        await until(()=>evaluate("document.querySelector('#warning-count')?.textContent.includes('0 / 3')"),"initial server count");
        for(let n=1;n<=5;n++){
            await evaluate("Object.defineProperty(document,'hidden',{configurable:true,value:true});document.dispatchEvent(new Event('visibilitychange'));delete document.hidden;document.dispatchEvent(new Event('visibilitychange'))");
            await pause(2400);
            if(n===3 || n===4)await until(()=>evaluate("document.querySelector('#warning-count')?.textContent.includes('"+(n-2)+" / 3')"),"server warning count "+n);
            if(n===3){
                await call("Page.reload");
                await until(()=>evaluate("document.querySelector('#warning-count')?.textContent.includes('1 / 3')"),"count survives reload");
            }
        }
        await until(()=>evaluate("document.body.textContent.includes('Lượt thi đã kết thúc theo ngưỡng')"),"terminal");
        console.log("PASS student UI 2/1/3/2 with simulated visibility changes, server warning count after reload, forced finish");return;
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
    if(process.argv.includes("--dashboard-webcam")){
        await navigate("teacher/proctoring/dashboard?examId="+id);
        await until(()=>evaluate("document.querySelector('#rt-status')?.textContent.includes('Real-time đang hoạt động') && !!document.querySelector('#participants tbody tr')"),"webcam observer ready");
        const baseline=await evaluate("performance.timeOrigin");
        await until(()=>readFile(join("target","dashboard-"+id+"-webcam-ready"),"utf8"),"webcam marker");
        await writeFile(join("target","dashboard-"+id+"-webcam-ready.ok"),"ok");
        await until(()=>evaluate("document.querySelector('#participants').textContent.includes('1 tín hiệu AI') && document.querySelector('#events').textContent.includes('NO_FACE')"),"webcam live invalidation");
        if(await evaluate("performance.timeOrigin")!==baseline)throw Error("webcam dashboard reloaded");
        console.log("PASS live webcam event and count in Edge without navigation");return;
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
            const raw=await until(()=>readFile(file,"utf8"),name+" fixture",name==="forced"?1500:375);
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
    const confirmed=()=>evaluate("document.querySelector('#contact-status')?.dataset.state==='online'");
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
        await until(()=>evaluate("document.querySelector('#contact-status').dataset.state==='problem'"),"503 feedback");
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
        await until(()=>evaluate("window.contactTab?.document.querySelector('#contact-status')?.dataset.state==='online'"),"second tab shared login");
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
    await until(()=>evaluate("document.querySelector('#contact-status').textContent.toLowerCase().includes('ngoại tuyến')"),"browser offline indication");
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
