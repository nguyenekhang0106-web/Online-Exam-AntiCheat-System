"use strict";
const forms = Array.from(document.querySelectorAll("form.answer"));
const pending = new Map();
const dirty = new Set();
const timer = document.querySelector("#remaining");
const end = performance.now() + Number(timer.dataset.seconds) * 1000;
const draftExpiry = Date.now() + Number(timer.dataset.seconds) * 1000;
function draftKey(form) {
    return "exam-draft:" + location.pathname + ":" + form.elements.id.value + ":" + form.elements.question.value;
}
function selectedOptions(form) {
    return Array.from(form.querySelectorAll("input[name=option]:checked"), input => input.value);
}
function remember(form) {
    if (!form.elements.focus) return null;
    const draft = JSON.stringify({revision:form.elements.revision.value, options:selectedOptions(form), expires:draftExpiry});
    try { localStorage.setItem(draftKey(form),draft); return draft; }
    catch { return null; }
}
function clearDraft(form, expected) {
    try {
        const key = draftKey(form);
        if (expected === undefined || localStorage.getItem(key) === expected) localStorage.removeItem(key);
    } catch { /* Storage may be unavailable in some browser modes. */ }
}
function clearAttemptDrafts() {
    for (const form of forms) if (form.elements.focus) clearDraft(form);
}
function restoreDraft(form) {
    if (!form.elements.focus) return;
    try {
        const raw = localStorage.getItem(draftKey(form));
        if (!raw) return;
        const draft = JSON.parse(raw);
        if (draft.expires <= Date.now() || JSON.stringify(draft.options) === JSON.stringify(selectedOptions(form))) {
            clearDraft(form,raw);
            return;
        }
        const options = [...form.querySelectorAll("input[name=option]")];
        if (!Array.isArray(draft.options) || !draft.options.every(value => options.some(input => input.value === value))) return;
        for (const input of options) input.checked = draft.options.includes(input.value);
        dirty.add(form);
        form.querySelector("output").textContent = draft.revision === form.elements.revision.value
            ? "Đã khôi phục lựa chọn chưa gửi. Bấm Lưu để xác nhận với máy chủ."
            : "Máy chủ có phiên bản mới. Kiểm tra lựa chọn đã khôi phục rồi bấm Lưu nếu muốn dùng lựa chọn này.";
    } catch { /* Restore remains optional when storage is blocked. */ }
}
function syncNav(form) {
    const pill = document.querySelector('.q-pill[href="#' + form.id + '"]');
    if (pill) pill.classList.toggle("is-answered", Boolean(form.querySelector(":checked")));
}
async function save(form) {
    if (pending.has(form)) return pending.get(form);
    const output = form.querySelector("output");
    const work = (async () => {
        do {
            dirty.delete(form);
            output.textContent = "Đang lưu…";
            const draft = remember(form);
            try {
                const response = await fetch("attempts", {
                    method: "POST", headers: {Accept: "application/json"},
                    body: new URLSearchParams(new FormData(form))
                });
                if (response.headers.get("X-Attempt-State") === "FORCED_SUBMITTED") {
                    window.dispatchEvent(new Event("attempt:terminal"));
                    location.replace("attempts?action=take&id=" + encodeURIComponent(form.elements.id.value) +
                        (form.elements.focus ? "&focus=1" : ""));
                    return;
                }
                if (!response.ok || !response.headers.get("Content-Type")?.includes("application/json")) {
                    throw new Error(response.status === 409 ? "Dữ liệu đã thay đổi hoặc hết giờ. Hãy tải lại." : "Chưa lưu được. Kiểm tra kết nối và phiên đăng nhập.");
                }
                form.elements.revision.value = (await response.json()).revision;
                if (draft !== null) clearDraft(form,draft);
                const answered = Boolean(form.querySelector(":checked"));
                syncNav(form);
                output.textContent = answered ? "Đã lưu" : "Đã lưu · Chưa trả lời";
            } catch (error) {
                dirty.add(form);
                output.textContent = error instanceof TypeError
                    ? (draft ? "Mất kết nối. Lựa chọn tạm giữ trên thiết bị. Bấm Lưu để thử lại." : "Mất kết nối. Hãy bấm Lưu để thử lại.")
                    : error.message;
                break;
            }
        } while (dirty.has(form));
    })();
    pending.set(form, work);
    try { await work; } finally { pending.delete(form); }
}
for (const form of forms) {
    restoreDraft(form);
    syncNav(form);
    form.addEventListener("change", () => { syncNav(form); dirty.add(form); remember(form); save(form); });
    form.addEventListener("submit", event => { event.preventDefault(); save(form); });
}
window.addEventListener("attempt:terminal", clearAttemptDrafts);
document.querySelector("#timeout").addEventListener("submit", clearAttemptDrafts);
document.querySelector("#confirm").addEventListener("click", async event => {
    event.preventDefault();
    const target = event.currentTarget.href;
    await Promise.all([...pending.values()]);
    if (dirty.size) {
        dirty.values().next().value.scrollIntoView();
        return;
    }
    window.dispatchEvent(new Event("attempt:leaving"));
    location.assign(target);
});
const tick = setInterval(() => {
    const seconds = Math.max(0, Math.ceil((end - performance.now()) / 1000));
    timer.textContent = Math.floor(seconds / 60) + ":" + String(seconds % 60).padStart(2,"0");
    if (!seconds) { clearInterval(tick); document.querySelector("#timeout").requestSubmit(); }
}, 250);
