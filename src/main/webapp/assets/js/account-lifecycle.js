"use strict";

const email = document.querySelector("#account-email");
if (email) {
    const error = document.querySelector("#account-email-error");
    const icon = document.createElement("span");
    icon.setAttribute("aria-hidden", "true");
    icon.textContent = "⚠ ";
    email.addEventListener("invalid", () => {
        error.replaceChildren(icon, email.validity.valueMissing ? "Nhập địa chỉ email." : "Email không hợp lệ.");
        error.hidden = false;
        email.setAttribute("aria-invalid", "true");
    });
    email.addEventListener("input", () => {
        email.removeAttribute("aria-invalid");
        error.hidden = true;
    });
}

const otp = document.querySelector("[data-account-otp]");
if (otp) {
    otp.addEventListener("input", () => { otp.value = otp.value.replace(/[^0-9]/g, "").slice(0, 6); });
    otp.addEventListener("paste", event => {
        const value = event.clipboardData?.getData("text");
        if (!value) return;
        event.preventDefault();
        otp.value = value.replace(/[^0-9]/g, "").slice(0, 6);
    });
}

const resend = document.querySelector("[data-resend-seconds]");
if (resend) {
    const until = Date.now() + Number(resend.dataset.resendSeconds) * 1000;
    const updateCountdown = () => {
        const seconds = Math.max(0, Math.ceil((until - Date.now()) / 1000));
        if (!resend.form.dataset.submitting) {
            resend.disabled = seconds > 0;
            resend.textContent = seconds > 0 ? `Gửi lại mã (${seconds}s)` : "Gửi lại mã";
        }
        if (seconds > 0) setTimeout(updateCountdown, 250);
    };
    updateCountdown();
    window.addEventListener("pageshow", event => { if (event.persisted) setTimeout(updateCountdown, 0); });
}

for (const form of document.querySelectorAll("[data-account-form]")) {
    const button = form.querySelector("button:not([type=button])");
    const confirmation = form.elements.confirmation;
    const initialLabel = button.textContent;
    if (confirmation) {
        const match = () => confirmation.setCustomValidity(confirmation.value && confirmation.value !== form.elements.password.value
            ? "Xác nhận mật khẩu không khớp." : "");
        confirmation.addEventListener("input", match);
        form.elements.password.addEventListener("input", match);
    }
    form.addEventListener("submit", event => {
        if (form.dataset.submitting || button.disabled) { event.preventDefault(); return; }
        form.dataset.submitting = "true";
        form.setAttribute("aria-busy", "true");
        button.disabled = true;
        button.textContent = "Đang xử lý…";
    });
    window.addEventListener("pageshow", event => {
        if (!event.persisted || !form.dataset.submitting) return;
        delete form.dataset.submitting;
        form.removeAttribute("aria-busy");
        button.disabled = false;
        button.textContent = initialLabel;
    });
}
