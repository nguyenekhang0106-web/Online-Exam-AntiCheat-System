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
    const input = document.createElement("canvas");
    const context = input.getContext("2d", {alpha:false});
    const assets = new URL("../vendor/mediapipe/",import.meta.url);
    let worker, detector, watchdog, mode, pending, initialized, closed;
    let lastCapture=-Infinity, frameEpoch=0;
    const labels={NO_FACE:"AI · không thấy mặt",MULTIPLE_FACES:"AI · nhiều khuôn mặt",NORMAL:"AI · một khuôn mặt"};
    function dispose(){
        clearTimeout(watchdog);
        worker?.terminate();
        detector?.close();
        worker = detector = pending = initialized = undefined;
    }
    function invalidate(){
        frameEpoch++;
        timeline.reset();
        delete status.dataset.faceState;
        if (initialized) status.textContent = "AI đang chờ khung hình camera.";
    }
    function stop(message){
        closed=true;
        dispose();
        invalidate();
        panel.removeEventListener("webcam:stopped",onStop);
        panel.removeEventListener("webcam:frames-lost",invalidate);
        panel.removeEventListener("webcam:frame",frame);
        status.textContent=message;
    }
    function onStop(){stop("Chờ webcam.");}
    function timeout(ms,action){clearTimeout(watchdog);watchdog=setTimeout(action,ms);}
    function unavailable(){
        if(closed)return;
        stop("AI không khả dụng trên thiết bị này.");
        panel.dispatchEvent(new Event("webcam:ai-unavailable"));
    }
    function count(value,time,epoch){
        clearTimeout(watchdog);
        pending=undefined;
        if(document.hidden || epoch!==frameEpoch || performance.now()-time>1000){
            invalidate();
            return;
        }
        if(!status.dataset.faceState) status.textContent="AI đang hoạt động.";
        const state=timeline.observe(value,time);
        if(!state)return;
        status.textContent=labels[state];
        status.dataset.faceState=state;
        panel.dispatchEvent(new CustomEvent("face:state",{detail:{version:1,state}}));
    }
    async function frame({detail:time}){
        if(closed || pending || time-lastCapture < (mode==="worker"?250:500))return;
        if(!mode){start();return;}
        if(!initialized)return;
        const epoch=frameEpoch;
        lastCapture=time;
        try {
            const scale=Math.min(1,320/Math.max(video.videoWidth,video.videoHeight));
            const width=Math.max(1,Math.round(video.videoWidth*scale));
            const height=Math.max(1,Math.round(video.videoHeight*scale));
            if(input.width!==width || input.height!==height){input.width=width;input.height=height;}
            context.drawImage(video,0,0,width,height);
        } catch {
            invalidate();
            return;
        }
        if(mode==="main"){
            try{count(detector.detectForVideo(input,time).detections.length,time,epoch);}
            catch{unavailable();}
            return;
        }
        const target=worker;
        pending={time,epoch};
        timeout(5000,fallback);
        let bitmap;
        try {
            bitmap=await createImageBitmap(input);
            if(closed || worker!==target || epoch!==frameEpoch){
                if(worker===target){pending=undefined;clearTimeout(watchdog);}
                return;
            }
            target.postMessage({type:"frame",time,frame:bitmap},[bitmap]);
            bitmap=undefined; // Ownership has moved to the worker.
        }catch{if(!closed && worker===target)fallback();}
        finally{bitmap?.close();}
    }
    async function fallback(){
        if(closed || mode==="main")return;
        dispose();
        invalidate();
        mode="main";
        status.textContent="Đang khôi phục AI ở chế độ tương thích…";
        timeout(15000,unavailable);
        try{
            const vision=await loadVision(assets);
            if(closed)return;
            const files=await vision.FilesetResolver.forVisionTasks(new URL("wasm",assets).href);
            if(closed)return;
            const local=await vision.FaceDetector.createFromOptions(files,{
                baseOptions:{modelAssetPath:new URL("blaze_face_short_range.tflite",assets).href,delegate:"CPU"},
                canvas:document.createElement("canvas"),runningMode:"VIDEO",minDetectionConfidence:0.5
            });
            if(closed){local.close();return;}
            detector=local;
            ready();
        }catch{unavailable();}
    }
    function ready(){
        clearTimeout(watchdog);
        initialized=true;
        status.textContent="AI đang chờ khung hình camera.";
    }
    function start(){
        mode="worker";
        if(!context || typeof WebAssembly!=="object"){unavailable();return;}
        status.textContent="Đang khởi tạo AI…";
        if(typeof Worker!=="function" || typeof OffscreenCanvas!=="function" || typeof createImageBitmap!=="function"){
            fallback();
            return;
        }
        try{
            const url=new URL("./face-worker.js",import.meta.url);
            url.search=new URL(import.meta.url).search;
            const target=worker=new Worker(url);
            target.onerror=()=>{if(worker===target)fallback();};
            target.onmessage=({data})=>{
                if(worker!==target || closed)return;
                if(data.type==="unavailable")fallback();
                if(data.type==="ready")ready();
                if(data.type==="count" && pending && pending.time===data.time)count(data.count,data.time,pending.epoch);
            };
            timeout(15000,fallback);
            target.postMessage({type:"init"});
        }catch{fallback();}
    }
    panel.addEventListener("webcam:stopped",onStop);
    panel.addEventListener("webcam:frames-lost",invalidate);
    panel.addEventListener("webcam:frame",frame);
}

let visionBundle;
// The pinned vendor bundle exports CommonJS symbols. Expose a temporary namespace only while it loads.
function loadVision(assets){
    visionBundle ??= new Promise((resolve,reject)=>{
        const previous=Object.getOwnPropertyDescriptor(window,"exports");
        const bundle={};
        Object.defineProperty(window,"exports",{configurable:true,writable:true,value:bundle});
        const script=document.createElement("script");
        const settle=()=>{
            clearTimeout(timer);
            if(previous)Object.defineProperty(window,"exports",previous);
            else delete window.exports;
            script.remove();
            if(bundle.FaceDetector && bundle.FilesetResolver)resolve(bundle);
            else reject(new Error("MediaPipe bundle unavailable"));
        };
        const timer=setTimeout(settle,10000);
        script.onload=script.onerror=settle;
        script.src=new URL("vision_bundle.js",assets).href;
        document.head.append(script);
    }).catch(error=>{visionBundle=undefined;throw error;});
    return visionBundle;
}
