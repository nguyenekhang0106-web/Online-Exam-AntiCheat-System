import {createServer} from "node:https";
import {spawn, spawnSync} from "node:child_process";
import {once} from "node:events";
import {mkdir, mkdtemp, readFile, writeFile} from "node:fs/promises";
import {join} from "node:path";
import {setTimeout as pause} from "node:timers/promises";

let input = "";
for await (const part of process.stdin) input += part;
const {base, password, screenshotDir} = JSON.parse(input);
const origin = new URL(base);
if (origin.protocol !== "http:" || origin.hostname !== "127.0.0.1"
    || !/^jdbc:mysql:\/\/127\.0\.0\.1:\d{4,5}\/role_test_[\da-f]{32}\?sslMode=REQUIRED$/.test(process.env.DB_URL || "")) {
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
            document.querySelector('.page-subtitle')?.textContent?.includes(${JSON.stringify(item.updatedName)})
        `), "updated name persisted on /account without re-login " + item.role);

        // Return to /profile and change password via AJAX, then logout & verify login with new password!
        await tab.eval("document.querySelector('.topbar-right a[href$=\"/profile\"]').click()");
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
} finally {
    try { cdp?.close(); } catch {}
    edge.kill();
    avatarServer.close();
}
