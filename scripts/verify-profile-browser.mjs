import {createServer} from "node:https";
import {spawn, spawnSync} from "node:child_process";
import {once} from "node:events";
import {mkdir, mkdtemp, readFile, writeFile} from "node:fs/promises";
import {join} from "node:path";
import {setTimeout as pause} from "node:timers/promises";

let input = "";
for await (const part of process.stdin) input += part;
const {base, password, screenshotDir, mode, studentSession, legacyPassword} = JSON.parse(input);
const origin = new URL(base);
const publicDev = mode === "public-dev" && origin.href === "http://127.0.0.1:18080/online-exam/";
if (!publicDev && (mode === "public-dev" || origin.protocol !== "http:" || origin.hostname !== "127.0.0.1"
    || !/^jdbc:mysql:\/\/127\.0\.0\.1:\d{4,5}\/role_test_[\da-f]{32}\?sslMode=REQUIRED$/.test(process.env.DB_URL || ""))) {
    throw Error("Scratch fixture required");
}

await mkdir(screenshotDir, {recursive: true});

// Generate an ephemeral self-signed TLS cert via OpenSSL or JDK keytool -> PKCS12? Node https supports pfx!
const certDir = await mkdtemp(join(process.cwd(), "target", "avatar-tls-"));
const p12Path = join(certDir, "avatar.p12");
const keytool = join(process.env.JAVA_HOME, "bin", "keytool.exe");
const kt = spawnSync(keytool, [
    "-genkeypair", "-alias", "avatar", "-keyalg", "RSA", "-keysize", "2048",
    "-storetype", "PKCS12", "-keystore", p12Path, "-storepass", "changeit",
    "-dname", "CN=127.0.0.1", "-ext", "SAN=IP:127.0.0.1", "-validity", "2"
], {windowsHide: true});
if (kt.status !== 0) throw Error("keytool failed for avatar HTTPS fixture");
const pfx = await readFile(p12Path);
const pngBytes = await readFile("scripts/fixtures/astronaut.png");

const imageHits = [];
const avatarServer = createServer({pfx, passphrase: "changeit"}, (req, res) => {
    imageHits.push({
        url: req.url,
        referer: req.headers.referer || null,
        ua: req.headers["user-agent"] || ""
    });
    if (req.url === "/valid-avatar.png") {
        res.writeHead(200, {"Content-Type": "image/png", "Cache-Control": "no-store"});
        res.end(pngBytes);
    } else {
        res.writeHead(404, {"Content-Type": "text/plain"});
        res.end("not found");
    }
});
await new Promise(resolve => avatarServer.listen(0, "127.0.0.1", resolve));
const avatarPort = avatarServer.address().port;
const validAvatarUrl = `https://127.0.0.1:${avatarPort}/valid-avatar.png`;
const brokenAvatarUrl = `https://127.0.0.1:${avatarPort}/broken-404.png`;

const profileDir = await mkdtemp(join(process.cwd(), "target", "profile-edge-"));
const edge = spawn(join(process.env["ProgramFiles(x86)"], "Microsoft", "Edge", "Application", "msedge.exe"), [
    "--headless",
    "--ignore-certificate-errors",
    "--disable-gpu",
    "--disable-extensions",
    "--no-first-run",
    ...(mode === "lifecycle" ? ["--use-fake-device-for-media-stream", "--use-fake-ui-for-media-stream"] : []),
    "--remote-debugging-port=0",
    "--remote-debugging-address=127.0.0.1",
    "--user-data-dir=" + profileDir,
    "about:blank"
], {stdio: "ignore", windowsHide: true});

async function until(fn, label, checks = 150, delayMs = 100) {
    let lastErr;
    for (let i = 0; i < checks; i++) {
        try {
            const v = await fn();
            if (v) return v;
        } catch (err) {
            lastErr = err;
        }
        await pause(delayMs);
    }
    throw Error("Profile browser check failed: " + label + (lastErr ? " (" + lastErr.message + ")" : ""));
}

let cdp;
try {
    const port = await until(async () => (await readFile(join(profileDir, "DevToolsActivePort"), "utf8")).split(/\r?\n/)[0], "Edge startup");
    const ver = await (await fetch("http://127.0.0.1:" + port + "/json/version")).json();
    cdp = new WebSocket(ver.webSocketDebuggerUrl);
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
            }, 20000);
            pending.set(id, {resolve, reject, timer});
            cdp.send(JSON.stringify(sessionId ? {id, sessionId, method, params} : {id, method, params}));
        });
    }

    async function newRoleTab() {
        const {browserContextId} = await send("Target.createBrowserContext");
        const {targetId} = await send("Target.createTarget", {url: "about:blank", browserContextId});
        const {sessionId} = await send("Target.attachToTarget", {targetId, flatten: true});
        let docNavs = 0;
        cdp.addEventListener("message", ev => {
            const m = JSON.parse(ev.data);
            if (m.sessionId === sessionId && m.method === "Page.frameNavigated" && !m.params.frame.parentId) {
                docNavs++;
            }
        });
        await send("Page.enable", {}, sessionId);
        await send("Network.enable", {}, sessionId);
        await send("Runtime.enable", {}, sessionId);
        return {
            sessionId,
            getDocNavs: () => docNavs,
            call: (m, p = {}) => send(m, p, sessionId),
            eval: async expr => {
                const r = await send("Runtime.evaluate", {expression: expr, returnByValue: true, awaitPromise: true}, sessionId);
                if (r.exceptionDetails) throw Error("Eval failed: " + (r.exceptionDetails.exception?.description || r.exceptionDetails.text));
                return r.result.value;
            },
            goto: path => send("Page.navigate", {url: new URL(path, origin).href}, sessionId)
        };
    }

    async function lifecycle() {
        if (process.env.ACCOUNT_SMTP_SECURITY !== "LOOPBACK_TEST") throw Error("SMTP sink required");
        const email = "browser@example.invalid", original = "BrowserFixture#2026", recovered = "BrowserRecovered#2026";
        const applicant = await newRoleTab(), admin = await newRoleTab(), recovery = await newRoleTab();
        const layout = (tab, width) => tab.call("Emulation.setDeviceMetricsOverride", {width, height: 920, deviceScaleFactor: 1, mobile: width === 390});
        async function shots(tab, page) {
            for (const width of [390, 1280]) {
                await layout(tab, width);
                await until(() => tab.eval(`(() => {
                    const sidebar = document.querySelector('.sidebar')?.getBoundingClientRect();
                    const sidebarReady = !sidebar || (${width} === 390 ? sidebar.right <= 1 : Math.abs(sidebar.left) <= 1);
                    return sidebarReady && window.innerWidth === ${width} && document.documentElement.scrollWidth <= ${width};
                })()`), `${page} viewport ${width} after sidebar transition`);
                const shot = await tab.call("Page.captureScreenshot", {format: "png"});
                await writeFile(join(screenshotDir, `${page}-${width}.png`), Buffer.from(shot.data, "base64"));
            }
        }
        const has = (tab, selector) => tab.eval(`!!document.querySelector(${JSON.stringify(selector)})`);
        const click = async (tab, selector) => {
            await until(() => has(tab, selector), selector);
            await tab.eval(`document.querySelector(${JSON.stringify(selector)}).click()`);
        };
        const fill = (tab, fields) => tab.eval(`(() => {
            for (const [name, value] of Object.entries(${JSON.stringify(fields)})) {
                const field = document.querySelector('[name=' + name + ']');
                field.value = value;
                field.dispatchEvent(new Event('input', {bubbles: true}));
            }
        })()`);
        const page = (tab, title) => until(() => tab.eval(`document.querySelector('h1')?.textContent === ${JSON.stringify(title)}`), title);
        async function pasteCode(tab, count, mailbox = email) {
            const port = Number(process.env.ACCOUNT_SMTP_PORT) + 1;
            const code = await until(async () => {
                const res = await fetch(`http://127.0.0.1:${port}/?email=${encodeURIComponent(mailbox)}`, {
                    headers: {Authorization: `Bearer ${process.env.ACCOUNT_TEST_SINK_TOKEN}`}
                });
                const messages = (await res.text()).trim().split("\n");
                return messages.length === count && /^[0-9]{6}$/.test(messages.at(-1)) ? messages.at(-1) : null;
            }, "OTP delivered to test sink");
            await tab.eval(`(() => {
                const field = document.querySelector('[data-account-otp]');
                const data = new DataTransfer();
                data.setData('text', ${JSON.stringify(code.slice(0, 3) + " " + code.slice(3))});
                field.dispatchEvent(new ClipboardEvent('paste', {clipboardData: data, bubbles: true, cancelable: true}));
            })()`);
            if (!await tab.eval("document.querySelector('[data-account-otp]').value.length === 6 && document.querySelector('[data-resend-seconds]').disabled")) {
                throw Error("OTP paste or resend state did not apply");
            }
            // Allow the delivery worker to mark the generation ready after SMTP DATA.
            await pause(600);
            await click(tab, "form.auth-form button.btn-primary");
        }

        await applicant.goto("login");
        await page(applicant, "Đăng nhập");
        await shots(applicant, "login");
        await click(applicant, "a[href$='/register']");
        await page(applicant, "Đăng ký tài khoản");
        await shots(applicant, "register");
        await fill(applicant, {email: "email-khong-hop-le"});
        await until(() => applicant.eval(`(() => {
            const email = document.querySelector('#account-email');
            const error = document.querySelector('#account-email-error');
            return !email.checkValidity() && email.getAttribute('aria-invalid') === 'true'
                && !error.hidden && error.textContent.includes('Email không hợp lệ')
                && error.getBoundingClientRect().top >= email.getBoundingClientRect().bottom;
        })()`), "Inline accessible email validation");
        await shots(applicant, "register-email-error");
        await fill(applicant, {name: "Sinh viên Edge", email, phone: "0912345678", password: original, confirmation: original});
        await click(applicant, "form.auth-form button.btn-primary");
        await page(applicant, "Xác thực email");
        await shots(applicant, "otp");
        await pasteCode(applicant, 1);
        await page(applicant, "Đang chờ phê duyệt");
        await shots(applicant, "pending");

        await admin.goto("login");
        await page(admin, "Đăng nhập");
        await fill(admin, {email: "admin.profile@test.invalid", password});
        await click(admin, "form.auth-form button.btn-primary");
        await click(admin, "a[href$='/admin/registrations']");
        await page(admin, "Yêu cầu đăng ký");
        await shots(admin, "admin-list");
        await until(() => admin.eval("document.body.textContent.includes('browser@example.invalid')"), "Admin sees verified request");
        await admin.eval("[...document.querySelectorAll('article h2 a')].find(a => a.textContent === 'Sinh viên Edge').click()");
        await until(() => has(admin, "select[name=classId]"), "Admin detail form");
        await shots(admin, "admin-detail");
        await fill(admin, {classId: "1", studentCode: "SVEDGE01"});
        await click(admin, "form.auth-form button.btn-primary");
        await until(() => admin.eval("document.body.textContent.includes('Nhật ký quyết định')"), "Admin approves and sees decision");

        await recovery.goto("login");
        await click(recovery, "a[href$='/forgot-password']");
        await page(recovery, "Quên mật khẩu");
        await shots(recovery, "recovery");
        await fill(recovery, {email});
        await click(recovery, "form.auth-form button.btn-primary");
        await page(recovery, "Xác thực email");
        await pasteCode(recovery, 2);
        await page(recovery, "Đặt lại mật khẩu");
        await shots(recovery, "reset");
        await fill(recovery, {password: recovered, confirmation: "WrongFixture#2026"});
        if (!await recovery.eval("!document.querySelector('[name=confirmation]').checkValidity()")) throw Error("Confirmation mismatch accepted");
        await fill(recovery, {confirmation: recovered});
        await click(recovery, "form.auth-form button.btn-primary");
        await page(recovery, "Đăng nhập");
        await fill(recovery, {email, password: recovered});
        await click(recovery, "form.auth-form button.btn-primary");
        await until(() => recovery.eval("location.pathname.endsWith('/student/account')"), "Recovered account logs in as student");
        console.log("PASS Edge registration/paste/countdown/pending, ADMIN approval, reset/validation and login at 390/1280 px");

        const sender = await newRoleTab(), viewer = await newRoleTab(), resetWhileLive = await newRoleTab();
        await sender.call("Network.setCookie", {name: "JSESSIONID", value: studentSession, url: origin.href, httpOnly: true});
        await sender.goto("student/account");
        await until(() => sender.eval("location.pathname.endsWith('/student/account') && !!document.querySelector('main')"), "Seeded student session");
        await viewer.goto("login");
        await page(viewer, "Đăng nhập");
        const oldEmail = "legacy@example.invalid";
        await fill(viewer, {email: oldEmail, password: legacyPassword});
        await click(viewer, "form.auth-form button.btn-primary");
        await until(() => viewer.eval("location.pathname.endsWith('/teacher/account') && !!document.querySelector('main')"), "Legacy teacher viewer");

        await resetWhileLive.goto("forgot-password");
        await page(resetWhileLive, "Quên mật khẩu");
        await fill(resetWhileLive, {email: oldEmail});
        await click(resetWhileLive, "form.auth-form button.btn-primary");
        await page(resetWhileLive, "Xác thực email");
        await pasteCode(resetWhileLive, 2, oldEmail);
        await page(resetWhileLive, "Đặt lại mật khẩu");

        const context = origin.pathname.replace(/\/$/, "");
        await sender.eval(`(async () => {
            const panel = document.createElement('section');
            panel.dataset.webcam = '';
            panel.innerHTML = '<video autoplay muted playsinline></video><p data-live-student="901" data-endpoint="${context}/ws/live"></p>';
            document.querySelector('main').append(panel);
            const clone = MediaStreamTrack.prototype.clone;
            window.fixtureClones = [];
            MediaStreamTrack.prototype.clone = function () {
                const copy = clone.call(this);
                window.fixtureClones.push(copy);
                return copy;
            };
            window.fixtureCamera = await navigator.mediaDevices.getUserMedia({video: true, audio: false});
            const video = panel.querySelector('video');
            video.srcObject = window.fixtureCamera;
            await video.play();
            await import('${context}/assets/js/live-camera.js');
        })()`);
        await viewer.eval(`(async () => {
            const panel = document.createElement('section');
            panel.id = 'live-view';
            panel.dataset.endpoint = '${context}/ws/live';
            panel.innerHTML = '<video autoplay muted playsinline></video>';
            document.querySelector('main').append(panel);
            await import('${context}/assets/js/live-camera.js');
        })()`);
        await until(() => viewer.eval(`(() => {
            const live = window.liveCamera;
            const current = live.getSession(901);
            if (current?.stream) {
                window.fixturePeer = current.pc;
                document.querySelector('#live-view video').srcObject ||= current.stream;
                return document.querySelector('#live-view video').videoWidth > 0;
            }
            if (!current) live.watch({exam: 901, attempt: 901, name: 'Fixture'});
            return false;
        })()`), "Receiving fake camera video via application WebRTC", 240);
        await until(() => sender.eval("window.fixtureClones.length > 0 && document.querySelector('[data-live-student]').textContent.length > 0"), "Student watching indicator");
        const finalPassword = "LegacyBrowserFresh#2026";
        await fill(resetWhileLive, {password: finalPassword, confirmation: finalPassword});
        await click(resetWhileLive, "form.auth-form button.btn-primary");
        await page(resetWhileLive, "Đăng nhập");
        await until(() => viewer.eval("window.liveCamera.count() === 0 && window.fixturePeer.connectionState === 'closed'"), "Reset closes receiving WebRTC peer");
        await until(() => sender.eval(`window.fixtureClones.every(track => track.readyState === 'ended')
            && window.fixtureCamera.getVideoTracks()[0].readyState === 'live'
            && !document.querySelector('[data-live-student]').textContent`), "Reset stops sender clone and retains original camera");
        await sender.eval("window.fixtureCamera.getTracks().forEach(track => track.stop())");
        console.log("PASS real WebRTC fake-camera video, reset closes receiving peer and stops cloned sender track while retaining source");
    }

    if (mode === "public-dev") {
        const tab = await newRoleTab();
        for (const [route, title] of [["login", "Đăng nhập"], ["register", "Đăng ký tài khoản"], ["forgot-password", "Quên mật khẩu"]]) {
            await tab.goto(route);
            await until(() => tab.eval(`document.querySelector('h1')?.textContent === ${JSON.stringify(title)}`), `DEV ${route}`);
            for (const width of [390, 1280]) {
                await tab.call("Emulation.setDeviceMetricsOverride", {width, height: 920, deviceScaleFactor: 1, mobile: width === 390});
                await until(() => tab.eval(`window.innerWidth === ${width} && document.documentElement.scrollWidth <= ${width}`), `DEV ${route} at ${width}`);
                if (route === "login") {
                    await until(() => tab.eval("!document.querySelector('.login-password-toggle')?.hidden"), "login eye initialized");
                    const verified = await tab.eval(`(() => {
                        const field = document.querySelector('#login-password');
                        const button = document.querySelector('.login-password-toggle');
                        const forgot = document.querySelector('.login-recovery');
                        const register = document.querySelector('.login-registration a');
                        const submit = document.querySelector('button[type=submit], .auth-form .btn-primary');
                        const inside = field.getBoundingClientRect().right >= button.getBoundingClientRect().right;
                        button.click();
                        const shown = field.type === 'text' && button.getAttribute('aria-label') === 'Ẩn mật khẩu' && button.matches('.is-showing');
                        button.click();
                        return inside && shown && field.type === 'password' && button.getAttribute('aria-label') === 'Hiện mật khẩu'
                            && forgot.getBoundingClientRect().top > field.getBoundingClientRect().bottom
                            && register.getBoundingClientRect().top > submit.getBoundingClientRect().bottom;
                    })()`);
                    if (!verified) throw Error(`DEV login layout/eye at ${width}`);
                }
                const shot = await tab.call("Page.captureScreenshot", {format: "png"});
                await writeFile(join(screenshotDir, `${route}-${width}.png`), Buffer.from(shot.data, "base64"));
            }
        }
        console.log("PASS DEV public login/register/forgot-password, accessible eye toggle and Edge 390/1280; no form submission");
    } else if (mode === "lifecycle") await lifecycle();
    else {
    const roles = [
        {
            role: "STUDENT",
            email: "student.profile@test.invalid",
            initialName: "Trần Thị Minh Ánh",
            updatedName: "Trần Thị Minh Ánh (Đã cập nhật)",
            newPhone: "0912345678",
            expectedReadonly: ["SV2026001", "CNTT01", "IT101"],
            newPassword: password + "-NewStu#1"
        },
        {
            role: "TEACHER",
            email: "teacher.profile@test.invalid",
            initialName: "PGS.TS Nguyễn Hoàng Nam",
            updatedName: "PGS.TS Nguyễn Hoàng Nam — Khoa CNTT",
            newPhone: "+84 988 777 666",
            expectedReadonly: ["GV2026001", "IT101"],
            newPassword: password + "-NewTch#2"
        },
        {
            role: "ADMIN",
            email: "admin.profile@test.invalid",
            initialName: "Lê Quản Trị Hệ Thống",
            updatedName: "Lê Quản Trị Hệ Thống Cấp Cao — Đại Học Quốc Gia Kiểm Thử Tên Rất Dài Không Tràn Khung Sidebar",
            newPhone: "028 3800 9999",
            expectedReadonly: ["AD2026001", "Quản trị hệ thống"],
            newPassword: password + "-NewAdm#3"
        }
    ];

    for (const item of roles) {
        const tab = await newRoleTab();
        await tab.call("Emulation.setDeviceMetricsOverride", {width: 1280, height: 920, deviceScaleFactor: 1, mobile: false});

        // 1. Login and verify real fullName appears in Sidebar & Dashboard greeting instead of generic role name!
        await tab.goto("login");
        await until(() => tab.eval("!!document.querySelector('input[name=password]')"), "login form " + item.role);
        if (item.role === "STUDENT") {
            for (const width of [1280, 390]) {
                await tab.call("Emulation.setDeviceMetricsOverride", {width, height: 844, deviceScaleFactor: 1, mobile: width === 390});
                await until(() => tab.eval(`window.innerWidth === ${width} && !document.querySelector('[data-password-visibility]').hidden`), `login layout ${width}`);
                const toggled = await tab.eval(`(() => {
                    const field = document.querySelector('#login-password');
                    const button = document.querySelector('[data-password-visibility]');
                    field.value = 'test fixture';
                    button.click();
                    const visible = field.type === 'text' && button.getAttribute('aria-label') === 'Ẩn mật khẩu';
                    button.click();
                    const hidden = field.type === 'password' && field.value === 'test fixture'
                        && button.getAttribute('aria-label') === 'Hiện mật khẩu';
                    field.value = '';
                    return visible && hidden && document.documentElement.scrollWidth <= ${width};
                })()`);
                if (!toggled) throw Error(`Password toggle or login overflow at ${width}px`);
                const shot = await tab.call("Page.captureScreenshot", {format: "png"});
                await writeFile(join(screenshotDir, `login-${width}.png`), Buffer.from(shot.data, "base64"));
            }
            await tab.call("Emulation.setDeviceMetricsOverride", {width: 1280, height: 920, deviceScaleFactor: 1, mobile: false});
            console.log("PASS Login password visibility and layout at 390/1280 px");
        }
        await tab.eval(`(() => {
            document.querySelector('input[name=email]').value = ${JSON.stringify(item.email)};
            document.querySelector('input[name=password]').value = ${JSON.stringify(password)};
            document.querySelector('form').requestSubmit();
        })()`);
        await until(() => tab.eval("location.pathname.endsWith('/account')"), "account landing " + item.role);

        const sidebarNameOnAccount = await tab.eval("document.querySelector('[data-sidebar-name]')?.textContent?.trim()");
        if (sidebarNameOnAccount !== item.initialName) {
            throw Error(`Expected real fullName '${item.initialName}' in sidebar, got '${sidebarNameOnAccount}'`);
        }

        // 2. Click sidebar avatar/name (.user-chip) to navigate to My Profile!
        await tab.eval("document.querySelector('[data-sidebar-user-link]').click()");
        await until(() => tab.eval("location.pathname.endsWith('/profile') && !!document.querySelector('[data-crud-region=\"my-profile\"]')"), "open profile via sidebar click " + item.role);

        const blockedInline = await tab.eval(`new Promise(resolve => {
            const timer = setTimeout(() => resolve(false), 1500);
            document.addEventListener('securitypolicyviolation', event => {
                if (event.blockedURI !== 'inline' || !event.effectiveDirective.startsWith('script-src')) return;
                clearTimeout(timer);
                resolve(document.documentElement.dataset.profileCspProbe === undefined);
            });
            const probe = document.createElement('script');
            probe.textContent = "document.documentElement.dataset.profileCspProbe = 'ran'";
            document.head.appendChild(probe);
            probe.remove();
        })`);
        if (!blockedInline) throw Error("Profile CSP did not block inline script for " + item.role);

        // Verify read-only identity & academic data
        for (const token of item.expectedReadonly) {
            const present = await tab.eval(`document.body.textContent.includes(${JSON.stringify(token)})`);
            if (!present) throw Error(`Missing read-only token '${token}' on ${item.role} profile`);
        }
        // Ensure no editable inputs exist for role, code, or login email
        const hasForbiddenInputs = await tab.eval(`
            !!document.querySelector('main form input[name="role"], main form input[name="code"], main form input[name="email"], main form select[name="role"]')
        `);
        if (hasForbiddenInputs) throw Error("Read-only fields exposed as form inputs!");

        // 3. AJAX Update Personal Info + Valid HTTPS Avatar (0 document navigations + Sidebar live sync + 0 Referer leak!)
        const navsBefore = tab.getDocNavs();
        const hitsBefore = imageHits.length;
        await tab.eval(`(() => {
            const f = document.querySelector('form[data-form-key="personal-info"]');
            f.elements.name.value = ${JSON.stringify(item.updatedName)};
            f.elements.phone.value = ${JSON.stringify(item.newPhone)};
            f.elements.avatarUrl.value = ${JSON.stringify(validAvatarUrl)};
            f.querySelector('button[value="profile"]').click();
        })()`);

        await until(() => tab.eval(`
            !document.querySelector('.exam-toast')?.hidden &&
            document.querySelector('[data-sidebar-name]')?.textContent?.trim() === ${JSON.stringify(item.updatedName)} &&
            document.querySelector('[data-sidebar-avatar]')?.classList.contains('is-loaded') &&
            document.querySelector('.profile-avatar')?.classList.contains('is-loaded')
        `), "AJAX profile update + valid HTTPS avatar loaded in profile & sidebar " + item.role);

        if (tab.getDocNavs() !== navsBefore) {
            throw Error("Expected 0 full page navigations during AJAX profile update");
        }
        const recentHits = imageHits.slice(hitsBefore);
        if (recentHits.length === 0) throw Error("Expected browser to load valid HTTPS avatar");
        if (recentHits.some(h => h.referer !== null)) {
            throw Error("Referer leaked on external avatar fetch: " + JSON.stringify(recentHits));
        }
        if (recentHits.some(h => h.ua.toLowerCase().includes("java"))) {
            throw Error("Backend fetched avatar URL (SSRF violation)!");
        }

        // Capture both layouts for each role.
        const overflow1280 = await tab.eval("document.documentElement.scrollWidth > window.innerWidth");
        if (overflow1280) throw Error("Horizontal overflow at 1280px for " + item.role);
        const shot1280 = await tab.call("Page.captureScreenshot", {format: "png"});
        await writeFile(join(screenshotDir, `profile-${item.role.toLowerCase()}-1280.png`), Buffer.from(shot1280.data, "base64"));

        await tab.call("Emulation.setDeviceMetricsOverride", {width: 390, height: 844, deviceScaleFactor: 2, mobile: true});
        await pause(180);
        if (!await tab.eval("window.innerWidth === 390 && document.documentElement.scrollWidth <= 390")) {
            throw Error("Incorrect viewport or horizontal overflow at 390px for " + item.role);
        }
        const shot390 = await tab.call("Page.captureScreenshot", {format: "png"});
        await writeFile(join(screenshotDir, `profile-${item.role.toLowerCase()}-390.png`), Buffer.from(shot390.data, "base64"));
        await tab.eval("document.querySelector('[data-nav-toggle]').click()");
        await until(() => tab.eval("document.querySelector('[data-nav-toggle]').getAttribute('aria-expanded') === 'true'"), "mobile sidebar opens " + item.role);
        await tab.call("Input.dispatchKeyEvent", {type: "keyDown", key: "Escape", code: "Escape"});
        await tab.call("Input.dispatchKeyEvent", {type: "keyUp", key: "Escape", code: "Escape"});
        await until(() => tab.eval("document.querySelector('[data-nav-toggle]').getAttribute('aria-expanded') === 'false'"), "mobile sidebar closes on Escape " + item.role);
        await tab.call("Emulation.setDeviceMetricsOverride", {width: 1280, height: 920, deviceScaleFactor: 1, mobile: false});

        // 4. Broken HTTPS Avatar URL -> verify clean fallback to initials on both Profile & Sidebar!
        if (item.role === "STUDENT") {
            await tab.eval(`(() => {
                const f = document.querySelector('form[data-form-key="personal-info"]');
                f.elements.avatarUrl.value = ${JSON.stringify(brokenAvatarUrl)};
                f.querySelector('button[value="profile"]').click();
            })()`);
            await until(() => tab.eval(`
                document.querySelector('.profile-avatar')?.classList.contains('is-error') &&
                !document.querySelector('.profile-avatar')?.classList.contains('is-loaded') &&
                document.querySelector('[data-sidebar-avatar]')?.classList.contains('is-error') &&
                document.querySelector('.profile-avatar [data-avatar-initials]')?.textContent?.trim().length >= 1
            `), "broken avatar falls back to initials");

            // Click 'Gỡ ảnh đã lưu' (clearAvatar) -> clears avatarUrl to empty & shows initials without error state
            await tab.eval(`document.querySelector('button[value="clearAvatar"]').click()`);
            await until(() => tab.eval(`
                document.querySelector('#profile-avatar-url')?.value === '' &&
                !document.querySelector('.profile-avatar img') &&
                !document.querySelector('[data-sidebar-avatar] img')
            `), "clearAvatar removes image and restores clean initials");

            // Restore valid HTTPS avatar on STUDENT for persistence check after Tomcat restart
            await tab.eval(`(() => {
                const f = document.querySelector('form[data-form-key="personal-info"]');
                f.elements.avatarUrl.value = ${JSON.stringify(validAvatarUrl)};
                f.querySelector('button[value="profile"]').click();
            })()`);
            await until(() => tab.eval("document.querySelector('.profile-avatar')?.classList.contains('is-loaded')"), "restore valid avatar on STUDENT");
        }

        // 5. Navigate to /account to verify sidebar keeps updated fullName & avatar across pages without re-login!
        await tab.goto(item.role.toLowerCase() + "/account");
        await until(() => tab.eval(`
            location.pathname.endsWith('/account') &&
            document.querySelector('[data-sidebar-name]')?.textContent?.trim() === ${JSON.stringify(item.updatedName)} &&
            document.querySelector('[data-sidebar-avatar]')?.classList.contains('is-loaded') &&
            document.querySelector('#dashboard-heading')?.textContent?.includes(${JSON.stringify(item.updatedName)})
        `), "updated name persisted on /account without re-login " + item.role);

        // Return to /profile and change password via AJAX, then logout & verify login with new password!
        await tab.eval(`(() => {
            document.querySelector('[data-account-menu] summary').click();
            document.querySelector('[data-account-menu][open] a[href$="/profile"]').click();
        })()`);
        await until(() => tab.eval("location.pathname.endsWith('/profile') && !!document.querySelector('form[data-form-key=\"password-change\"]')"), "open profile via topbar " + item.role);

        // Wrong current password -> 400 error feedback
        await tab.eval(`(() => {
            const f = document.querySelector('form[data-form-key="password-change"]');
            f.elements.currentPassword.value = 'WrongCurrentPassword!123';
            f.elements.newPassword.value = ${JSON.stringify(item.newPassword)};
            f.elements.confirmPassword.value = ${JSON.stringify(item.newPassword)};
            f.querySelector('button[value="password"]').click();
        })()`);
        await until(() => tab.eval("document.querySelector('form[data-form-key=\"password-change\"] .exam-feedback')?.textContent?.includes('không chính xác')"), "wrong current password rejected");

        // Correct password change -> 204 success + form cleared
        await tab.eval(`(() => {
            const f = document.querySelector('form[data-form-key="password-change"]');
            f.elements.currentPassword.value = ${JSON.stringify(password)};
            f.elements.newPassword.value = ${JSON.stringify(item.newPassword)};
            f.elements.confirmPassword.value = ${JSON.stringify(item.newPassword)};
            f.querySelector('button[value="password"]').click();
        })()`);
        await until(() => tab.eval(`
            document.querySelector('.exam-toast')?.dataset.tone === 'success' &&
            document.querySelector('form[data-form-key="password-change"] input[name="currentPassword"]')?.value === ''
        `), "password changed via AJAX " + item.role);

        // Logout via sidebar logout button!
        await tab.eval("document.querySelector('.logout-form button').click()");
        await until(() => tab.eval("location.pathname.endsWith('/login')"), "logout from profile " + item.role);

        // Verify login with NEW password succeeds and retains updated profile!
        await tab.eval(`(() => {
            document.querySelector('input[name=email]').value = ${JSON.stringify(item.email)};
            document.querySelector('input[name=password]').value = ${JSON.stringify(item.newPassword)};
            document.querySelector('form').requestSubmit();
        })()`);
        await until(() => tab.eval(`
            location.pathname.endsWith('/account') &&
            document.querySelector('[data-sidebar-name]')?.textContent?.trim() === ${JSON.stringify(item.updatedName)}
        `), "re-login with new password " + item.role);

        console.log("PASS Profile browser E2E for " + item.role + " (CSP, AJAX, HTTPS avatar, no referrer, sidebar/topbar, password change, logout & 390/1280)");
    }
    }
} finally {
    try { cdp?.close(); } catch {}
    edge.kill();
    avatarServer.close();
}
