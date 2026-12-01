const panel = document.querySelector(".exam-camera");
const paper = panel.closest("main");
const handle = panel.querySelector("[data-camera-drag]");
const toggle = panel.querySelector("[data-camera-toggle]");
const header = paper.querySelector("[data-exam-header]");
const nav = paper.querySelector(".exam-navigator");
const questions = paper.querySelector(".exam-questions");
const topbar = document.querySelector(".topbar");
const workspace = paper.closest(".workspace");
const desktop = matchMedia("(min-width: 901px)");
const inset = 10;
let drag, left;

function clamp(n, min, max) {
    return Math.max(min, Math.min(n, Math.max(min, max)));
}
function horizontal(n) {
    return clamp(n, Math.max(0, workspace.getBoundingClientRect().left) + inset,
        document.documentElement.clientWidth - panel.offsetWidth - inset);
}
function layout() {
    const top = Math.max(0, topbar?.getBoundingClientRect().bottom ?? 0);
    panel.style.setProperty("--camera-top", top + "px");
    if (!drag) {
        if (desktop.matches) {
            const navRect = nav?.getBoundingClientRect();
            if (navRect && navRect.width > 0) {
                panel.style.width = Math.round(navRect.width) + "px";
            }
            if (left !== undefined) {
                panel.style.left = horizontal(left) + "px";
                panel.style.right = "auto";
            } else if (navRect && navRect.width > 0) {
                panel.style.left = Math.round(navRect.left) + "px";
                panel.style.right = "auto";
            }
        } else {
            panel.style.width = "";
            if (left !== undefined) {
                panel.style.left = horizontal(left) + "px";
                panel.style.right = "auto";
            } else {
                panel.style.left = "";
                panel.style.right = "";
            }
        }
    }
    const camRect = panel.getBoundingClientRect();
    const navRect = nav?.getBoundingClientRect();
    const qRect = questions?.getBoundingClientRect();
    if (desktop.matches && navRect) {
        const overlapsNavCol = panel.dataset.dock !== "top"
            && camRect.left < navRect.right - 2
            && camRect.right > navRect.left + 2
            && camRect.top > navRect.top + 100;
        const maxNav = overlapsNavCol
            ? Math.max(180, Math.floor(camRect.top - navRect.top - 12))
            : Math.max(220, Math.floor(innerHeight - navRect.top - 16));
        paper.style.setProperty("--exam-nav-max-h", maxNav + "px");
    } else {
        paper.style.removeProperty("--exam-nav-max-h");
    }
    const overlapsQuestions = qRect && camRect.left < qRect.right - 2 && camRect.right > qRect.left + 2;
    if (overlapsQuestions) {
        if (panel.dataset.dock === "top") {
            paper.style.setProperty("--camera-q-top", Math.ceil(panel.offsetHeight + 16) + "px");
            paper.style.setProperty("--camera-q-bottom", "0px");
        } else {
            paper.style.setProperty("--camera-q-top", "0px");
            paper.style.setProperty("--camera-q-bottom", Math.ceil(panel.offsetHeight + 20) + "px");
        }
    } else {
        paper.style.setProperty("--camera-q-top", "0px");
        paper.style.setProperty("--camera-q-bottom", "0px");
    }
}
const resize = new ResizeObserver(layout);
resize.observe(panel);
resize.observe(paper);
if (nav) resize.observe(nav);
if (header) resize.observe(header);
if (topbar) resize.observe(topbar);
window.addEventListener("resize", layout);
desktop.addEventListener("change", layout);
document.addEventListener("fullscreenchange", layout);
layout();

toggle.addEventListener("click", () => {
    const collapsed = panel.toggleAttribute("data-collapsed");
    toggle.setAttribute("aria-expanded", String(!collapsed));
    toggle.textContent = collapsed ? "Mở rộng" : "Thu gọn";
    layout();
});
handle.addEventListener("pointerdown", event => {
    if (!event.isPrimary || event.button !== 0) return;
    const rect = panel.getBoundingClientRect();
    drag = {id:event.pointerId, x:event.clientX - rect.left, y:event.clientY - rect.top};
    handle.setPointerCapture(event.pointerId);
    panel.setAttribute("data-dragging", "");
});
handle.addEventListener("pointermove", event => {
    if (event.pointerId !== drag?.id) return;
    left = horizontal(event.clientX - drag.x);
    const top = clamp(event.clientY - drag.y, (topbar?.getBoundingClientRect().bottom || 0) + inset, innerHeight - panel.offsetHeight - inset);
    Object.assign(panel.style, {left:left+"px", top:top+"px", right:"auto", bottom:"auto"});
});
function dock(event) {
    if (event.pointerId !== drag?.id) return;
    const rect = panel.getBoundingClientRect();
    if (panel.style.top) panel.dataset.dock = rect.top + rect.height / 2 < innerHeight / 2 ? "top" : "bottom";
    drag = null;
    panel.removeAttribute("data-dragging");
    panel.style.top = panel.style.bottom = "";
    layout();
}
handle.addEventListener("pointerup", dock);
handle.addEventListener("pointercancel", dock);
handle.addEventListener("lostpointercapture", dock);
