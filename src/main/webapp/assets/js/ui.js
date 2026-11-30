"use strict";
(() => {
    const toggle = document.querySelector("[data-nav-toggle]");
    const backdrop = document.querySelector("[data-nav-backdrop]");
    const setOpen = open => {
        document.body.classList.toggle("nav-open", open);
        if (toggle) toggle.setAttribute("aria-expanded", String(open));
    };
    if (toggle) {
        toggle.addEventListener("click", () => setOpen(!document.body.classList.contains("nav-open")));
    }
    if (backdrop) {
        backdrop.addEventListener("click", () => setOpen(false));
    }
    document.addEventListener("keydown", e => {
        if (e.key === "Escape") setOpen(false);
    });
})();

function computeInitials(fullName, roleCode) {
    if (fullName) {
        const cleaned = String(fullName).trim();
        if (cleaned) {
            const parts = cleaned.split(/\s+/);
            const firstLetter = word => {
                for (const ch of word) {
                    if (/\p{L}|\p{N}/u.test(ch)) return ch;
                }
                return "";
            };
            const first = firstLetter(parts[0]);
            if (parts.length >= 2) {
                const last = firstLetter(parts[parts.length - 1]);
                if (first || last) return (first + last).toUpperCase();
            }
            if (first) {
                const chars = [...cleaned].filter(ch => /\p{L}|\p{N}/u.test(ch));
                return chars.slice(0, 2).join("").toUpperCase();
            }
        }
    }
    if (roleCode === "ADMIN") return "AD";
    if (roleCode === "TEACHER") return "GV";
    return "SV";
}

function validateSafeHttpsUrl(raw) {
    const trimmed = String(raw || "").trim();
    if (!trimmed) return {empty: true, valid: true, url: ""};
    if (trimmed.length > 500 || /[\u0000-\u001F\u007F\s<>"'`]/.test(trimmed)) {
        return {empty: false, valid: false, message: "URL ảnh đại diện chứa ký tự không hợp lệ hoặc quá 500 ký tự."};
    }
    try {
        const parsed = new URL(trimmed);
        if (parsed.protocol !== "https:") {
            return {empty: false, valid: false, message: "URL ảnh đại diện phải bắt đầu bằng https://."};
        }
        if (parsed.username || parsed.password || !parsed.hostname) {
            return {empty: false, valid: false, message: "URL ảnh đại diện không hợp lệ."};
        }
        return {empty: false, valid: true, url: parsed.href};
    } catch {
        return {empty: false, valid: false, message: "URL ảnh đại diện không đúng định dạng https://."};
    }
}

function bindAvatarBox(box, onStatus) {
    if (!box) return;
    const img = box.querySelector("img[data-avatar-img]");
    if (!img) {
        box.classList.remove("is-loaded", "is-error");
        return;
    }
    if (img.dataset.avatarBound === img.getAttribute("src")) return;
    img.dataset.avatarBound = img.getAttribute("src") || "";
    box.classList.remove("is-loaded", "is-error");

    const markLoaded = () => {
        if (img.naturalWidth > 0) {
            box.classList.add("is-loaded");
            box.classList.remove("is-error");
            if (onStatus) onStatus("loaded");
        } else {
            markError();
        }
    };
    const markError = () => {
        box.classList.remove("is-loaded");
        box.classList.add("is-error");
        if (onStatus) onStatus("error");
    };

    img.addEventListener("load", markLoaded, {once: true});
    img.addEventListener("error", markError, {once: true});
    if (img.complete) {
        if (img.naturalWidth > 0) markLoaded();
        else if (img.getAttribute("src")) markError();
    }
}

function initAvatars(root = document) {
    for (const box of root.querySelectorAll("[data-avatar-box]")) {
        const isPreview = box.hasAttribute("data-avatar-preview-box");
        const statusEl = isPreview ? document.querySelector("[data-avatar-preview-status]") : null;
        bindAvatarBox(box, state => {
            if (!statusEl) return;
            if (state === "loaded") {
                statusEl.textContent = "Xem trước ảnh đại diện hợp lệ.";
                statusEl.classList.remove("is-warn");
            } else if (state === "error") {
                statusEl.textContent = "Không tải được ảnh từ URL này — đang hiển thị chữ viết tắt họ tên.";
                statusEl.classList.add("is-warn");
            }
        });
    }
}

function syncSidebarFromProfile() {
    const syncSource = document.querySelector("[data-profile-sync]");
    if (!syncSource) return;
    const name = syncSource.dataset.syncName || "";
    const initials = syncSource.dataset.syncInitials || "";
    const avatar = syncSource.dataset.syncAvatar || "";

    for (const nameEl of document.querySelectorAll("[data-sidebar-name]")) {
        if (name) nameEl.textContent = name;
    }
    for (const linkEl of document.querySelectorAll("[data-sidebar-user-link]")) {
        if (name) linkEl.title = name + " · Thông tin cá nhân";
    }
    for (const box of document.querySelectorAll("[data-sidebar-avatar]")) {
        const initEl = box.querySelector("[data-avatar-initials]");
        if (initEl && initials) initEl.textContent = initials;
        let img = box.querySelector("img[data-avatar-img]");
        if (avatar) {
            if (!img) {
                img = document.createElement("img");
                img.className = "avatar-img";
                img.dataset.avatarImg = "";
                img.alt = "";
                img.referrerPolicy = "no-referrer";
                img.decoding = "async";
                box.append(img);
            }
            if (img.getAttribute("src") !== avatar) {
                delete img.dataset.avatarBound;
                img.setAttribute("src", avatar);
            }
            bindAvatarBox(box);
        } else {
            if (img) img.remove();
            box.classList.remove("is-loaded", "is-error");
        }
    }
}

function initProfileControls() {
    const nameInput = document.getElementById("profile-full-name");
    const urlInput = document.getElementById("profile-avatar-url");
    const previewBox = document.querySelector("[data-avatar-preview-box]");
    const previewStatus = document.querySelector("[data-avatar-preview-status]");
    const previewBtn = document.querySelector("[data-avatar-preview-btn]");
    const clearInputBtn = document.querySelector("[data-avatar-clear-input]");

    if (urlInput && !urlInput.dataset.profileBound) {
        urlInput.dataset.profileBound = "1";
        const roleFallback = nameInput?.dataset.roleFallback || "STUDENT";

        const applyPreview = (loadRemote = false) => {
            if (!previewBox) return;
            const initEl = previewBox.querySelector("[data-avatar-initials]");
            if (initEl && nameInput) {
                initEl.textContent = computeInitials(nameInput.value, roleFallback);
            }
            const check = validateSafeHttpsUrl(urlInput.value);
            if (!check.valid) {
                urlInput.setCustomValidity(check.message);
                const oldImg = previewBox.querySelector("img[data-avatar-img]");
                if (oldImg) oldImg.remove();
                previewBox.classList.remove("is-loaded");
                if (previewStatus) {
                    previewStatus.textContent = check.message;
                    previewStatus.classList.add("is-warn");
                }
                return;
            }
            urlInput.setCustomValidity("");
            if (check.empty) {
                const oldImg = previewBox.querySelector("img[data-avatar-img]");
                if (oldImg) oldImg.remove();
                previewBox.classList.remove("is-loaded", "is-error");
                if (previewStatus) {
                    previewStatus.textContent = "Chưa đặt ảnh đại diện — đang hiển thị chữ viết tắt họ tên.";
                    previewStatus.classList.remove("is-warn");
                }
                return;
            }
            if (!loadRemote) return;
            let img = previewBox.querySelector("img[data-avatar-img]");
            if (!img) {
                img = document.createElement("img");
                img.className = "avatar-img";
                img.dataset.avatarImg = "";
                img.alt = "";
                img.referrerPolicy = "no-referrer";
                img.decoding = "async";
                previewBox.append(img);
            }
            delete img.dataset.avatarBound;
            img.setAttribute("src", check.url);
            if (previewStatus) {
                previewStatus.textContent = "Đang tải ảnh xem trước…";
                previewStatus.classList.remove("is-warn");
            }
            bindAvatarBox(previewBox, state => {
                if (!previewStatus) return;
                if (state === "loaded") {
                    previewStatus.textContent = "Xem trước ảnh đại diện hợp lệ.";
                    previewStatus.classList.remove("is-warn");
                } else {
                    previewStatus.textContent = "Không tải được ảnh từ URL này — đang hiển thị chữ viết tắt họ tên.";
                    previewStatus.classList.add("is-warn");
                }
            });
        };

        nameInput?.addEventListener("input", () => applyPreview(false));
        urlInput.addEventListener("input", () => applyPreview(false));
        urlInput.addEventListener("change", () => applyPreview(true));
        previewBtn?.addEventListener("click", () => applyPreview(true));
        clearInputBtn?.addEventListener("click", () => {
            urlInput.value = "";
            urlInput.dispatchEvent(new Event("input", {bubbles: true}));
            urlInput.focus();
        });
    }

    const newPwd = document.getElementById("profile-new-password");
    const confirmPwd = document.getElementById("profile-confirm-password");
    if (newPwd && confirmPwd && !confirmPwd.dataset.pwdBound) {
        confirmPwd.dataset.pwdBound = "1";
        const checkMatch = () => {
            if (confirmPwd.value && newPwd.value !== confirmPwd.value) {
                confirmPwd.setCustomValidity("Xác nhận mật khẩu mới không khớp.");
            } else {
                confirmPwd.setCustomValidity("");
            }
        };
        newPwd.addEventListener("input", checkMatch);
        confirmPwd.addEventListener("input", checkMatch);
    }
}

function initModeSelects() {
    for (const modeSelect of document.querySelectorAll("select[name='mode']")) {
        if (modeSelect.dataset.modeBound) continue;
        modeSelect.dataset.modeBound = "1";
        const form = modeSelect.closest("form");
        const countInput = form ? form.querySelector("input[name='count']") : null;
        if (!countInput) continue;
        const sync = () => {
            const random = modeSelect.value === "RANDOM_PER_ATTEMPT";
            countInput.placeholder = random ? "Ví dụ: 40" : "Bỏ trống khi chọn cố định";
            countInput.required = random;
        };
        modeSelect.addEventListener("change", sync);
        sync();
    }
}

function initTopicParents() {
    for (const parent of document.querySelectorAll("select[data-topic-parent]")) {
        if (parent.dataset.topicBound) continue;
        parent.dataset.topicBound = "1";
        const subject = parent.form?.elements.namedItem("subject");
        if (!subject) continue;
        const syncParentChoices = () => {
            for (const option of parent.querySelectorAll("option[data-subject]")) {
                const matches = option.dataset.subject === subject.value;
                option.hidden = !matches;
                option.disabled = !matches;
                if (!matches && option.selected) parent.value = "";
            }
            parent.disabled = !subject.value;
        };
        subject.addEventListener("change", syncParentChoices);
        syncParentChoices();
    }
}

initModeSelects();
initTopicParents();
initAvatars();
initProfileControls();
document.addEventListener("crud:updated", () => {
    initModeSelects();
    initTopicParents();
    initAvatars();
    initProfileControls();
    syncSidebarFromProfile();
});
