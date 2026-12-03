(() => {
    const header = document.querySelector("[data-exam-header]");
    const navigator = document.querySelector(".exam-navigator");
    const paper = navigator.closest("main");
    const summary = navigator.querySelector("summary");
    const qNav = navigator.querySelector(".q-nav");
    const monitorPopover = document.querySelector(".exam-monitor-popover");
    const questions = [...paper.querySelectorAll("form.answer")];
    const links = new Map([...navigator.querySelectorAll(".q-pill")].map(link => [link.hash.slice(1),link]));
    const mobile = matchMedia("(max-width: 900px)");
    let active, frame;

    function mark() {
        frame = undefined;
        const threshold = header.getBoundingClientRect().bottom + (mobile.matches ? summary.offsetHeight : 0) + 28;
        const scroll = paper.scrollHeight > paper.clientHeight + 2 && getComputedStyle(paper).overflowY === "auto"
            ? paper : document.scrollingElement;
        const atEnd = scroll.scrollTop > 0 && scroll.scrollHeight - scroll.clientHeight - scroll.scrollTop < 4;
        const current = atEnd ? questions.at(-1) : questions.findLast(question => question.getBoundingClientRect().top <= threshold) || questions[0];
        const link = links.get(current?.getAttribute("id"));
        if (link === active) return;
        active?.removeAttribute("aria-current");
        active = link;
        active?.setAttribute("aria-current","location");
        if (active && qNav && navigator.open && qNav.scrollHeight > qNav.clientHeight + 2) {
            const navRect = qNav.getBoundingClientRect();
            const pillRect = active.getBoundingClientRect();
            if (pillRect.top < navRect.top + 4) {
                qNav.scrollTop += pillRect.top - navRect.top - 6;
            } else if (pillRect.bottom > navRect.bottom - 4) {
                qNav.scrollTop += pillRect.bottom - navRect.bottom + 6;
            }
        }
    }
    function schedule() {
        if (frame === undefined) frame = requestAnimationFrame(mark);
    }
    function measure() {
        paper.style.setProperty("--exam-header-height", header.offsetHeight + "px");
        paper.style.setProperty("--exam-nav-offset", (mobile.matches ? navigator.offsetHeight + 4 : 0) + "px");
        schedule();
    }
    function responsive() {
        navigator.open = !mobile.matches;
        measure();
    }
    paper.addEventListener("click", event => {
        const link = event.target.closest(".q-nav .q-pill, [data-listening-audio-link]");
        if (!link || event.button !== 0 || event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;
        const question = document.getElementById(link.hash.slice(1));
        if (!question) return;
        event.preventDefault();
        if (mobile.matches && navigator.contains(link)) navigator.open = false;
        question.scrollIntoView({block:"start"});
        question.focus({preventScroll:true});
        schedule();
    });
    const sizes = new ResizeObserver(measure);
    sizes.observe(header);
    sizes.observe(navigator);
    sizes.observe(paper.querySelector(".exam-questions"));
    if (monitorPopover) {
        document.addEventListener("click", event => {
            if (monitorPopover.open && !monitorPopover.contains(event.target)) monitorPopover.open = false;
        });
        document.addEventListener("keydown", event => {
            if (event.key === "Escape" && monitorPopover.open) monitorPopover.open = false;
        });
    }
    window.addEventListener("scroll",schedule,{passive:true});
    paper.addEventListener("scroll",schedule,{passive:true});
    mobile.addEventListener("change",responsive);
    responsive();
})();
