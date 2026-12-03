"use strict";
(() => {
    const key = "dut-online-exam.theme";
    const root = document.documentElement;
    const system = matchMedia("(prefers-color-scheme: dark)");
    const labels = {light: "Sáng", dark: "Tối", system: "Theo hệ thống"};
    let mode = "system";
    try {
        const saved = localStorage.getItem(key);
        if (Object.hasOwn(labels, saved)) mode = saved;
        root.toggleAttribute("data-sidebar-condensed", localStorage.getItem("dut-online-exam.sidebar") === "1");
    } catch {
        // The document still supports changing theme when storage is unavailable.
    }
    const apply = () => {
        root.dataset.theme = mode === "system" ? (system.matches ? "dark" : "light") : mode;
        root.dataset.themeMode = mode;
        for (const control of document.querySelectorAll("[data-theme-picker]")) {
            const summary = control.querySelector("summary");
            summary.setAttribute("aria-label", "Giao diện · " + labels[mode]);
            summary.title = "Giao diện · " + labels[mode];
            for (const button of control.querySelectorAll("[data-theme-value]")) {
                button.setAttribute("aria-pressed", String(button.dataset.themeValue === mode));
            }
        }
    };
    apply();
    document.addEventListener("DOMContentLoaded", apply, {once: true});
    system.addEventListener("change", () => { if (mode === "system") apply(); });
    window.addEventListener("storage", event => {
        if (event.key !== key) return;
        mode = Object.hasOwn(labels, event.newValue) ? event.newValue : "system";
        apply();
    });

    // Keep controls inside the active document and fullscreen root.
    document.addEventListener("click", event => {
        const button = event.target.closest("[data-theme-value]");
        const picker = event.target.closest("[data-theme-picker]");
        for (const open of document.querySelectorAll("[data-theme-picker][open]")) {
            if (open !== picker) open.open = false;
        }
        if (!button || !picker || !Object.hasOwn(labels, button.dataset.themeValue)) return;
        mode = button.dataset.themeValue;
        try { localStorage.setItem(key, mode); } catch {}
        apply();
        picker.open = false;
        picker.querySelector("summary").focus();
    });
    document.addEventListener("keydown", event => {
        const picker = event.target.closest("[data-theme-picker][open]");
        if (event.key !== "Escape" || !picker) return;
        picker.open = false;
        picker.querySelector("summary").focus();
    });
})();
