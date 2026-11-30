"use strict";

for (const button of document.querySelectorAll("[data-password-visibility]")) {
    const input = document.getElementById(button.getAttribute("aria-controls"));
    if (!(input instanceof HTMLInputElement) || input.type !== "password") continue;

    button.hidden = false;
    button.addEventListener("click", () => {
        const showing = input.type === "password";
        input.type = showing ? "text" : "password";
        const label = showing ? "Ẩn mật khẩu" : "Hiện mật khẩu";
        if (button.hasAttribute("aria-label")) {
            button.setAttribute("aria-label", label);
            button.classList.toggle("is-showing", showing);
        } else {
            button.textContent = label;
        }
    });
}
