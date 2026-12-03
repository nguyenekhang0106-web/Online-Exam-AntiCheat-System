"use strict";
(() => {
    const toggle = document.querySelector("[data-nav-toggle]");
    const collapse = document.querySelector("[data-sidebar-toggle]");
    const account = document.querySelector("[data-account-menu]");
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
    if (collapse) {
        const root = document.documentElement;
        const key = "dut-online-exam.sidebar";
        const sync = condensed => {
            root.toggleAttribute("data-sidebar-condensed", condensed);
            collapse.setAttribute("aria-pressed", String(condensed));
            const label = condensed ? "Mở rộng điều hướng" : "Thu gọn điều hướng";
            collapse.setAttribute("aria-label", label);
            collapse.title = label;
        };
        sync(root.hasAttribute("data-sidebar-condensed"));
        collapse.addEventListener("click", () => {
            const condensed = !root.hasAttribute("data-sidebar-condensed");
            sync(condensed);
            try { localStorage.setItem(key, condensed ? "1" : "0"); } catch {}
        });
        for (const link of document.querySelectorAll(".sidebar-nav a")) {
            link.title = link.textContent.trim();
            if (link.classList.contains("is-active")) link.setAttribute("aria-current", "page");
        }
    }
    if (account) {
        document.addEventListener("click", event => {
            if (!account.contains(event.target)) account.open = false;
        });
    }
    document.addEventListener("keydown", e => {
        if (e.key !== "Escape") return;
        if (document.body.classList.contains("nav-open")) {
            setOpen(false);
            toggle?.focus();
        }
        if (account?.open) {
            account.open = false;
            account.querySelector("summary").focus();
        }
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
    const boundSource = img.dataset.avatarBound;
    box.classList.remove("is-loaded", "is-error");

    const markLoaded = () => {
        if (img.getAttribute("src") !== boundSource || !box.contains(img)) return;
        if (img.naturalWidth > 0) {
            box.classList.add("is-loaded");
            box.classList.remove("is-error");
            if (onStatus) onStatus("loaded");
        } else {
            markError();
        }
    };
    const markError = () => {
        if (img.getAttribute("src") !== boundSource || !box.contains(img)) return;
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

function setAvatarPreviewStatus(status, state, source) {
    if (!status) return;
    const managed = source?.startsWith("/");
    status.textContent = state === "loaded"
        ? "Xem trước ảnh đại diện hợp lệ."
        : managed
            ? "Không tải được ảnh đã lưu. Bạn có thể thử lại hoặc chọn ảnh khác."
            : "Không tải được ảnh từ URL này. Liên kết có thể đã hết hạn hoặc máy chủ ảnh chặn tải.";
    status.classList.toggle("is-warn", state === "error");
}

function initAvatars(root = document) {
    for (const box of root.querySelectorAll("[data-avatar-box]")) {
        const isPreview = box.hasAttribute("data-avatar-preview-box");
        const statusEl = isPreview ? document.querySelector("[data-avatar-preview-status]") : null;
        bindAvatarBox(box, state => setAvatarPreviewStatus(statusEl, state,
            box.querySelector("[data-avatar-img]")?.getAttribute("src")));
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
            const stored = document.querySelector("[data-profile-sync]")?.dataset.syncAvatar;
            const source = check.empty && stored?.startsWith("/") ? stored : check.url;
            if (!source) {
                const oldImg = previewBox.querySelector("img[data-avatar-img]");
                if (oldImg) oldImg.remove();
                previewBox.classList.remove("is-loaded", "is-error");
                if (previewStatus) {
                    previewStatus.textContent = "Chưa đặt ảnh đại diện — đang hiển thị chữ viết tắt họ tên.";
                    previewStatus.classList.remove("is-warn");
                }
                return;
            }
            if (!loadRemote && !check.empty) return;
            let img = previewBox.querySelector("img[data-avatar-img]");
            if (!loadRemote && img?.getAttribute("src") === source) return;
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
            img.setAttribute("src", source);
            if (previewStatus) {
                previewStatus.textContent = "Đang tải ảnh xem trước…";
                previewStatus.classList.remove("is-warn");
            }
            bindAvatarBox(previewBox, state => setAvatarPreviewStatus(previewStatus, state, source));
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

    const fileInput = document.getElementById("profile-avatar-file");
    if (fileInput && !fileInput.dataset.profileBound) {
        fileInput.dataset.profileBound = "1";
        const canvas = fileInput.form.querySelector("[data-avatar-file-preview]");
        const status = fileInput.form.querySelector("[data-avatar-file-status]");
        const preview = async () => {
            const file = fileInput.files[0];
            canvas.hidden = status.hidden = true;
            if (!file || file.size > Number(fileInput.dataset.maxBytes)) return;
            try {
                // Bound the preview output. The server independently checks the actual image and pixel count.
                const bitmap = await createImageBitmap(file, {resizeWidth: 192});
                try {
                    if (fileInput.files[0] !== file) return;
                    const side = Math.min(bitmap.width, bitmap.height);
                    canvas.getContext("2d").drawImage(bitmap, (bitmap.width - side) / 2,
                        (bitmap.height - side) / 2, side, side, 0, 0, canvas.width, canvas.height);
                    canvas.hidden = false;
                } finally {
                    bitmap.close();
                }
            } catch {
                if (fileInput.files[0] === file) {
                    status.textContent = "Trình duyệt chưa xem trước được ảnh. Máy chủ sẽ kiểm tra tệp khi tải lên.";
                    status.hidden = false;
                }
            }
        };
        fileInput.addEventListener("change", preview);
        if (fileInput.files.length) preview();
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
