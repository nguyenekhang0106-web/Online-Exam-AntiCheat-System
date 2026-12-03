import { createHash } from "node:crypto";
import { open, readFile, rename, stat, unlink, writeFile } from "node:fs/promises";
import { dirname, resolve, sep } from "node:path";

// Only the private package and a target-specific checkpoint contain answer keys or IDs.
const [manifestPath, mode = "dry-run", baseArg, subjectArg] = process.argv.slice(2);
if (!manifestPath || !["dry-run", "draft", "publish"].includes(mode)) {
    throw Error("Usage: node scripts/import-toeic-listening.mjs MANIFEST [dry-run|draft|publish BASE SUBJECT_ID]");
}
const manifest = JSON.parse(await readFile(manifestPath, "utf8"));
const directory = dirname(resolve(manifestPath));
const assets = new Map();
const digest = data => createHash("sha256").update(data).digest("hex");
const asset = async (name, extension, limit) => {
    const file = resolve(directory, name || "");
    if (!file.startsWith(directory + sep) || !file.endsWith(extension)) throw Error("Invalid media path");
    const size = (await stat(file)).size;
    if (!size || size > limit * 1024 * 1024) throw Error("Media outside upload limits");
    if (assets.has(name)) return;
    const bytes = await readFile(file);
    const valid = extension === ".wav"
        ? bytes.length > 44 && bytes.toString("ascii", 0, 4) === "RIFF"
            && bytes.toString("ascii", 8, 12) === "WAVE"
            && bytes.toString("ascii", 36, 40) === "data" && bytes.readUInt32LE(40) === bytes.length - 44
        : bytes.toString("hex", 0, 8) === "89504e470d0a1a0a";
    if (!valid) throw Error("Invalid media signature");
    assets.set(name, { file, size, sha: digest(bytes) });
};
if (manifest.items?.length !== 100) throw Error("The complete bank must contain 100 items");
for (const [i, item] of manifest.items.entries()) {
    const number = i + 1;
    const part = number < 7 ? 1 : number < 32 ? 2 : number < 71 ? 3 : 4;
    const first = part < 3 ? number : 32 + 3 * Math.floor((number - 32) / 3);
    const choices = part === 2 ? 3 : 4;
    if (item.number !== number || item.part !== part || item.groupFirst !== first ||
        !item.stem?.trim() || item.choices?.length !== choices || new Set(item.choices).size !== choices ||
        item.choices.some(text => !text?.trim()) ||
        !Number.isInteger(item.key) || item.key < 0 || item.key >= choices ||
        Boolean(item.audio) !== (number === first) || (part === 1 && !item.image)) {
        throw Error(`Incomplete or invalid item ${number}`);
    }
    if (item.audio) await asset(item.audio, ".wav", 20);
    if (item.image) await asset(item.image, ".png", 5);
    item.content = (part >= 3 ? `[[LISTENING:${first}-${first + 2}]]\n` : "")
            + `Part ${part} · ${item.stem}`;
}
if (new Set(manifest.items.map(item => item.content)).size !== 100) {
    // Parts 1 and 2 repeat directions, so use stable item numbers for catalog lookup.
    for (const item of manifest.items.filter(item => item.part <= 2)) {
        item.content += ` (Item ${item.number})`;
    }
}
if (new Set(manifest.items.map(item => item.content)).size !== 100) throw Error("Duplicate item text");
const audioFiles = manifest.items.filter(item => item.audio).map(item => item.audio);
if (new Set(audioFiles).size !== 54) throw Error("Expected one audio file for each of the 54 listening units");
const packageHash = digest(JSON.stringify(manifest.items) + JSON.stringify([...assets].map(([name, value]) => [name, value.sha])));
const bankName = `TOEIC Listening — ${packageHash.slice(0, 12)}`;
console.log(JSON.stringify({ counts: [6, 25, 39, 30], audio: 54,
    images: [...assets.keys()].filter(name => name.endsWith(".png")).length,
    bytes: [...assets.values()].reduce((sum, item) => sum + item.size, 0), packageHash }));
if (mode === "dry-run") process.exit(0);

if (!baseArg) throw Error("A target base URL is required");
const base = new URL(baseArg);
const production = base.href === "https://dut-online-exam.duckdns.org/online-exam/";
if (!production && !/^http:\/\/127\.0\.0\.1:\d+\/online-exam\/$/.test(base.href)) throw Error("Unexpected target");
if (!/^[1-9]\d*$/.test(subjectArg || "")) throw Error("Use the verified active subject ID");
if (production && process.env.TOEIC_PRODUCTION_APPROVAL !== "DEV_VERIFIED") throw Error("Production requires verified DEV results");
const checkpointPath = resolve(directory, `checkpoint-${production ? "prod" : base.port}-${subjectArg}-${packageHash.slice(0, 12)}.json`);
const checkpointLock = await open(checkpointPath + ".lock", "wx");
let checkpoint;
let cookie;
const hidden = (html, field) => html.match(new RegExp(`name="${field}" value="([^"]+)"`))?.[1];
const write = async () => {
    await writeFile(checkpointPath + ".new", JSON.stringify(checkpoint, null, 2));
    await rename(checkpointPath + ".new", checkpointPath);
};
const request = async (path, body) => {
    const url = new URL(path, base);
    if (url.origin !== base.origin || !url.pathname.startsWith(base.pathname)) throw Error("Unexpected request route");
    const response = await fetch(url, { method: body ? "POST" : "GET", body, redirect: "manual",
        headers: cookie ? { Cookie: cookie } : {}, signal: AbortSignal.timeout(120_000) });
    const updated = response.headers.getSetCookie().find(line => line.startsWith("JSESSIONID="));
    if (updated) cookie = updated.split(";")[0];
    return response;
};
const expected = async (path, status = 200, body) => {
    const response = await request(path, body);
    if (response.status !== status) throw Error(`${path.split("?")[0]} returned HTTP ${response.status}, expected ${status}`);
    return response;
};
const idFrom = response => {
    const value = response.headers.get("Location") || response.headers.get("X-CRUD-Location");
    const id = new URL(value, base).searchParams.get("id");
    if (!/^[1-9]\d*$/.test(id || "")) throw Error("Invalid saved ID");
    return id;
};
const toFields = input => new URLSearchParams(input);
const hashKey = item => {
    const id = digest(`${packageHash}:${subjectArg}:${item.number}`).slice(0, 32);
    return id.replace(/^(........)(....)(....)(....)(............)$/, "$1-$2-$3-$4-$5");
};
const rules = ["WINDOW_BLUR", "COPY_ATTEMPT", "CUT_ATTEMPT", "PASTE_ATTEMPT", "NO_FACE", "MULTIPLE_FACES",
    "KEYBOARD_SHORTCUT", "PAGE_RELOAD", "CONCURRENT_TAB_DETECTED", "CONCURRENT_SESSION_DETECTED"];
const specifications = [
    { title: "TOEIC Listening (Full Anti-Cheat)", camera: true },
    { title: "TOEIC Listening (No Webcam)", camera: false }
];
const htmlText = raw => raw.replace(/&(?:amp|lt|gt|quot|#39|#x27);/g, entity =>
    ({ "&amp;": "&", "&lt;": "<", "&gt;": ">", "&quot;": '"', "&#39;": "'", "&#x27;": "'" }[entity]));

try {
    checkpoint = JSON.parse(await readFile(checkpointPath, "utf8").catch(error => {
        if (error.code !== "ENOENT") throw error;
        return '{"bank":null,"questions":{},"exams":{}}';
    }));
    const login = await (await expected("login")).text();
    const token = hidden(login, "csrf");
    const password = process.env.TOEIC_TEACHER_PASSWORD;
    const email = process.env.TOEIC_TEACHER_EMAIL;
    delete process.env.TOEIC_TEACHER_PASSWORD;
    if (!token || !email || !password) throw Error("Teacher credentials must be supplied securely");
    await expected("login", 302, toFields({ csrf: token, email, password }));
    const account = await (await expected("teacher/account")).text();
    const csrf = hidden(account, "csrf");
    if (!csrf) throw Error("Teacher session not established");
    const form = values => toFields({ csrf, ...values });
    if (mode === "draft" && !checkpoint.bank) {
        checkpoint.bank = "pending";
        await write();
        checkpoint.bank = idFrom(await expected("teacher/banks/new", 303, form({
            name: bankName, subject: subjectArg, visibility: "PRIVATE",
            description: "Nội dung luyện tập nguyên bản. Giọng tổng hợp Kokoro-82M, Apache-2.0. Hình ảnh được tạo riêng."
        })));
        await write();
    }
    if (!/^\d+$/.test(checkpoint.bank || "")) throw Error("Verify bank receipt before resuming");

    if (mode === "draft") {
        for (const item of manifest.items) {
            if (!checkpoint.questions[item.number]) {
                const saveKey = hashKey(item);
                const receipt = await request(`teacher/questions/save-result?saveKey=${saveKey}`);
                let id;
                if (receipt.status === 204) id = idFrom(receipt);
                else if (receipt.status === 404) {
                    const body = new FormData();
                    for (const [key, value] of Object.entries({ csrf, saveKey, bank: checkpoint.bank,
                        type: "SINGLE_CHOICE", difficulty: item.part < 3 ? "EASY" : "MEDIUM",
                        content: item.content, points: "1.00", correct: item.key })) body.append(key, value);
                    for (const option of item.choices) body.append("option", option);
                    for (const [name, file] of [["questionAudio", item.audio], ["questionImage", item.image]]) {
                        if (file) body.append(name, new Blob([await readFile(assets.get(file).file)],
                            { type: file.endsWith(".wav") ? "audio/wav" : "image/png" }), file.split("/").at(-1));
                    }
                    id = idFrom(await expected("teacher/questions/new", 303, body));
                } else throw Error(`Question ${item.number} receipt HTTP ${receipt.status}`);
                checkpoint.questions[item.number] = { id, published: false };
                await write();
            }
            const row = checkpoint.questions[item.number];
            if (row.published) continue;
            const detail = await (await expected(`teacher/questions/detail?id=${row.id}`)).text();
            if (detail.includes('/questions/publish"')) {
                const stamp = hidden(detail, "stamp");
                if (!stamp) throw Error(`Question ${item.number} stamp missing`);
                await expected("teacher/questions/publish", 303, form({ id: row.id, stamp }));
            } else if (!detail.includes(">PUBLISHED<")) throw Error("Unexpected question status");
            row.published = true;
            await write();
        }
    }
    for (const { title, camera } of specifications) {
        const key = camera ? "full" : "noWebcam";
        const examRequest = async fields => {
            const response = await fetch(new URL("teacher/exams", base), { method: "POST", redirect: "manual",
                headers: { Cookie: cookie, "X-Partial-Update": "exam-form" }, body: form(fields), signal: AbortSignal.timeout(30_000) });
            if (response.status !== 200) throw Error(`Exam action ${fields.action} failed (HTTP ${response.status})`);
            return response.json();
        };
        let exam = checkpoint.exams[key];
        if (!exam && mode === "draft") {
            checkpoint.exams[key] = { pending: true };
            await write();
            const instructions = `Đề luyện tập TOEIC-style nguyên bản, phần Listening, 100 câu trong 45 phút, 2 lượt. Bài thi có toàn màn hình, giám sát chuyển tab, mất focus, clipboard, phím tắt giới hạn, tải lại và nhiều cửa sổ hoặc nhiều phiên. Mỗi lượt bị buộc nộp khi đạt 8 cảnh báo chính thức và bị trừ 2 điểm trên thang 100 khi buộc nộp. ${camera ?
                "Webcam bắt buộc. AI ghi nhận mặt vắng hoặc nhiều khuôn mặt, có thể chụp ảnh minh chứng và giảng viên có thể xem camera trực tiếp. Live Camera không thu âm và không ghi thành video."
                : "Đề không yêu cầu webcam và không chạy AI khuôn mặt, chụp ảnh webcam hoặc truyền camera trực tiếp."} Dùng tai nghe hoặc loa. Part 3 và 4 dùng chung một đoạn nghe cho mỗi nhóm ba câu. Điểm chỉ dùng để luyện tập.`;
            const saved = await examRequest({ action:"create", subject:subjectArg, title, duration:"45", attempts:"2",
                pass:"0", mode:"FIXED", scorePolicy:"HIGHEST", resultRelease:"IMMEDIATE", answerRelease:"NEVER", instructions });
            exam = checkpoint.exams[key] = { id:saved.examId, stamp:saved.stamp, added:0, configured:false, published:false };
            if (!/^\d+$/.test(exam.id) || !/^\d+$/.test(exam.stamp) || exam.stamp === "0") {
                const detail = await (await expected(`teacher/exams?id=${exam.id}`)).text();
                exam.stamp = hidden(detail, "stamp");
            }
            await write();
        }
        if (!exam?.id) throw Error(`Verify exam receipt for ${key} before resuming`);
        const update = async (action, values = {}) => {
            const saved = await examRequest({ id:exam.id, stamp:exam.stamp, action, ...values });
            exam.stamp = saved.stamp;
        };
        if (mode === "draft" && !exam.configured) {
            const detail = await (await expected(`teacher/exams?id=${exam.id}&bank=${encodeURIComponent(bankName)}`)).text();
            const versions = new Map([...detail.matchAll(/<option value="(\d+)">([^<]*)<\/option>/g)]
                .map(match => [htmlText(match[2]).replaceAll("\r\n", "\n"), match[1]]));
            const included = new Set([...detail.matchAll(/name="version" value="(\d+)"/g)].map(match => match[1]));
            if (included.size !== exam.added) throw Error("Exam contents changed since checkpoint");
            for (const item of manifest.items.slice(exam.added)) {
                const version = versions.get(`${bankName} · ${item.content}`);
                if (!version) throw Error(`Question version ${item.number} missing from the bank picker`);
                await update("add", { version, position:item.number, points:"1.00" });
                exam.added++;
                await write();
            }
            await update("customizePolicy",{ focus:"on", tabs:"0", fullscreen:"on", exits:"0", paste:"on", policyName:`${title} — Original practice` });
            await update("enforcement", { enforced:"on", limit:"8", penalty:"2.00", reloadWarningAt:"2",
                ...Object.fromEntries(rules.map(rule => [`mode_${rule}`,!camera && ["NO_FACE","MULTIPLE_FACES"].includes(rule) ? "OFF" : "OFFICIAL"])) });
            await update("webcam", { cameraMode:camera?"REQUIRED":"OFF", noFaceSeconds:"5", manyFaceSeconds:"3",
                ...(camera ? { noFace:"on", manyFaces:"on", photo:"on", live:"on" } : {}) });
            exam.configured = true;
            await write();
        }
        if (mode === "publish" && !exam.published) {
            if (!exam.configured || exam.added !== 100) throw Error("Exam is incomplete");
            if (!exam.transitioned) {
                await update("PUBLISHED");
                exam.transitioned = true;
                await write();
            }
            const current = Date.now();
            await update("assign", { scope:"PUBLIC", target:exam.id, limit:"2", confirmOverlap:"yes",
                opens:new Date(current-60_000).toISOString().slice(0,23),
                closes:new Date(current + 30*86_400_000).toISOString().slice(0,23) });
            exam.published = true;
            await write();
        }
        console.log(`${title}: examId=${exam.id}, published=${exam.published}`);
    }
    await expected("logout", 302, form({}));
} finally {
    await checkpointLock.close();
    await unlink(checkpointPath + ".lock");
}
