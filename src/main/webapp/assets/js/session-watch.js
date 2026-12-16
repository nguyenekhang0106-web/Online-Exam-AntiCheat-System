(() => {
    "use strict";
    const {root, view} = document.currentScript.dataset;
    const channel = typeof BroadcastChannel === "function" ? new BroadcastChannel(root+"session") : null;
    if (!view) {
        channel?.postMessage("check");
        channel?.close();
        return;
    }
    const original = window.fetch.bind(window);
    let leaving = false, pending, scheduled;
    function expired() {
        if (leaving) return;
        leaving = true;
        window.dispatchEvent(new Event("attempt:terminal"));
        for (const audio of document.querySelectorAll("audio")) audio.pause();
        const target = root+"login?expired=1";
        try { window.top.location.replace(target); }
        catch { location.replace(target); }
    }
    function observe(url, status) {
        if (status === 401 && url && new URL(url, location.href).origin === location.origin) expired();
    }
    window.fetch = async (...args) => {
        const result = await original(...args);
        observe(result.url, result.status);
        return result;
    };
    const send = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.send = function(...args) {
        this.addEventListener("load", () => observe(this.responseURL, this.status), {once:true});
        return send.apply(this,args);
    };
    async function check() {
        if (pending || leaving || document.hidden) return;
        pending = true;
        try {
            const result = await original(root+"session/status", {
                cache:"no-store", redirect:"error", signal:AbortSignal.timeout(10000)
            });
            if (result.status === 401 || (result.status === 204 && result.headers.get("X-Login-View") !== view)) expired();
            else if (result.status === 204) document.documentElement.style.visibility="";
        } catch { /* A network outage does not establish expiry. */ }
        finally { pending=false; }
    }
    function schedule() {
        clearTimeout(scheduled);
        scheduled = setTimeout(check,100);
    }
    if (channel) channel.onmessage = schedule;
    window.addEventListener("focus",schedule);
    document.addEventListener("visibilitychange",schedule);
    window.addEventListener("pagehide",event=>{
        if(event.persisted)document.documentElement.style.visibility="hidden";
    });
    window.addEventListener("pageshow",event=>{ if(event.persisted)schedule(); });
    setInterval(check,60000);
})();
