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
    async function evaluate(expression){const r=await call("Runtime.evaluate",{expression,returnByValue:true,awaitPromise:true});if(r.exceptionDetails)throw Error("Browser evaluation failed");return r.result.value;}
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
        await evaluate("window.uxDocument=performance.timeOrigin;window.uxShift=0;window.uxErrors=0;addEventListener('error',()=>window.uxErrors++);new PerformanceObserver(list=>{for(const e of list.getEntries())if(!e.hadRecentInput)window.uxShift+=e.value}).observe({type:'layout-shift'});document.querySelector('[name=title]').value='Bản nhập chưa lưu'");
        await evaluate("(()=>{const b=document.querySelector('button[value=add]');b.scrollIntoView({block:'center'});b.focus({preventScroll:true});window.uxTop=b.getBoundingClientRect().top;window.uxStart=performance.now()})()");
        const initialRequests=await evaluate("performance.getEntriesByType('resource').length");
        const chosenVersion=await evaluate("document.querySelector('[data-exam-region=picker] select').value");
        await submit("add",{position:1,points:10},"!!document.querySelector('button[value=remove]')");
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
        await navigate("student/attempts?action=start&exam="+id);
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
