// Only consecutive observations of fresh frames count towards a rule.
export function faceTimeline(noneSeconds, manySeconds) {
    let last, since, candidate, emitted;
    function reset(){ last=since=candidate=emitted=undefined; }
    return {reset, observe(count,time){
        if(last!==undefined && (time<=last || time-last>1000))reset();
        last=time;
        const code=count===0?"NO_FACE":count===1?"NORMAL":"MULTIPLE_FACES";
        if(candidate!==code){candidate=code;since=time;}
        const seconds=code==="NO_FACE"?noneSeconds:code==="MULTIPLE_FACES"?manySeconds:0;
        if(code!=="NORMAL" && (!seconds || time-since<seconds*1000))return;
        if(emitted===code)return;
        emitted=code;
        return code;
    }};
}
export function monitorFaces(panel,video,status){
    const timeline=faceTimeline(Number(status.dataset.none),Number(status.dataset.many));
    let worker,callback,watchdog,lastCapture=-Infinity,lastMedia=-1,pending=false,closed=false;
    const labels={NO_FACE:"Không phát hiện khuôn mặt.",MULTIPLE_FACES:"Phát hiện nhiều khuôn mặt.",NORMAL:"Phát hiện một khuôn mặt."};
    function stop(message){
        closed=true;
        clearTimeout(watchdog);
        if(callback!==undefined)video.cancelVideoFrameCallback?.(callback);
        worker?.terminate();
        timeline.reset();
        panel.removeEventListener("webcam:stopped",onStop);
        status.textContent=message;
    }
    function onStop(){stop("Camera đã dừng hoặc bị gián đoạn.");}
    function timeout(ms,action){clearTimeout(watchdog);watchdog=setTimeout(action,ms);}
    const fail=()=>{if(closed)return;stop("AI không khả dụng.");panel.dispatchEvent(new Event("webcam:ai-unavailable"));};
    function next(){callback=video.requestVideoFrameCallback(frame);}
    async function frame(time,metadata){
        if(closed)return;
        next();
        if(pending || time-lastCapture<250 || metadata.mediaTime===lastMedia || video.readyState<2)return;
        lastCapture=time;lastMedia=metadata.mediaTime;pending=true;
        timeout(5000,fail);
        try {
            const bitmap=await createImageBitmap(video);
            if(closed){bitmap.close();return;}
            worker.postMessage({type:"frame",time,frame:bitmap},[bitmap]);
        }catch{if(!closed)fail();}
    }
    panel.addEventListener("webcam:stopped",onStop);
    status.textContent="Đang khởi tạo AI…";
    try{
        if(typeof video.requestVideoFrameCallback!=="function" || typeof createImageBitmap!=="function"){
            fail();
            return;
        }
        worker=new Worker(new URL("./face-worker.js",import.meta.url));
        worker.onerror=fail;
        worker.onmessage=({data})=>{
            if(closed)return;
            if(data.type==="unavailable"){fail();return;}
            if(data.type==="ready"){status.textContent="Đang chờ khung hình mới.";next();}
            if(data.type==="count"){
                pending=false;
                if(performance.now()-data.time<=1000){
                    const state=timeline.observe(data.count,data.time);
                    if(state){
                        status.textContent=labels[state];
                        panel.dispatchEvent(new CustomEvent("face:state",{detail:{version:1,state}}));
                    }
                }else{timeline.reset();status.textContent="AI chưa nhận được khung hình kịp thời.";}
            }
            timeout(1500,()=>{timeline.reset();status.textContent="Đang chờ khung hình mới.";});
        };
        timeout(15000,fail);
        worker.postMessage({type:"init"});
    }catch{fail();}
}
