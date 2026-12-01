"use strict";

// Keep the authorized same-origin endpoint as the renewal source. Never store
// the final signed URL or reuse it as the src for a new load.
(() => {
    const state = new WeakMap();
    const get = element => {
        if (!state.has(element)) state.set(element, {
            source: element.getAttribute("src"), loaded: Date.now(), retryAt: 0, pending: false
        });
        return state.get(element);
    };
    function renew(element, entry) {
        if (entry.pending || Date.now() < entry.retryAt) return;
        entry.retryAt = Date.now() + 15000;
        entry.loaded = Date.now();
        const url = new URL(entry.source, location.href);
        url.searchParams.set("mediaRefresh", String(entry.loaded));
        if (!(element instanceof HTMLAudioElement)) {
            element.src = url.href;
            return;
        }
        const time = element.currentTime;
        const playing = !element.paused;
        const preload = element.preload;
        entry.pending = true;
        element.preload = "metadata";
        const settled = event => {
            element.removeEventListener("loadedmetadata", settled);
            element.removeEventListener("error", settled);
            entry.pending = false;
            element.preload = preload;
            if (event.type === "loadedmetadata") {
                if (time > 0) element.currentTime = time;
                if (playing) element.play().catch(() => {});
            }
        };
        element.addEventListener("loadedmetadata", settled);
        element.addEventListener("error", settled);
        element.src = url.href;
        element.load();
    }
    for (const name of ["loadstart", "play", "seeking", "stalled", "error"]) {
        document.addEventListener(name, event => {
            const element = event.target;
            if (!(element instanceof Element) || !element.matches("[data-question-media]")) return;
            const entry = get(element);
            if (name === "error" || (name !== "loadstart" && Date.now() - entry.loaded >= 90000)) renew(element, entry);
        }, true);
    }
    document.querySelectorAll("[data-question-media]").forEach(get);
})();
