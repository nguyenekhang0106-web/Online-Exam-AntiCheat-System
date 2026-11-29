// Classic worker: the MediaPipe WASM loader uses importScripts.
self.exports = {};
const base = new URL("../vendor/mediapipe/", self.location.href);
let detector;
onmessage = async ({data}) => {
    try {
        if (data.type === "init") {
            importScripts(new URL("vision_bundle.js", base).href);
            const files = await exports.FilesetResolver.forVisionTasks(new URL("wasm", base).href);
            detector = await exports.FaceDetector.createFromOptions(files, {
                baseOptions: {modelAssetPath:new URL("blaze_face_short_range.tflite",base).href,delegate:"CPU"},
                runningMode:"VIDEO", minDetectionConfidence:0.5
            });
            postMessage({type:"ready"});
        } else if (data.type === "frame") {
            const start = performance.now();
            const result = detector.detectForVideo(data.frame,data.time);
            postMessage({type:"count",count:result.detections.length,time:data.time,ms:performance.now()-start});
        }
    } catch {
        postMessage({type:"unavailable"});
    } finally {
        data.frame?.close();
    }
};
