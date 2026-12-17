(() => {
    const header = document.querySelector("[data-exam-header]");
    const navigator = document.querySelector(".exam-navigator");
    const paper = navigator.closest("main");
    const summary = navigator.querySelector("summary");
    const qNav = navigator.querySelector(".q-nav");
    const monitorPopover = document.querySelector(".exam-monitor-popover");
    const questions = [...paper.querySelectorAll("form.answer")];
    const layout = paper.querySelector(".exam-paper");
    const size = Number(layout.dataset.pageSize);
    const paging = paper.querySelector("[data-exam-page-nav]");
    const shelf = paper.querySelector(".exam-audio-shelf");
    const clips = [...paper.querySelectorAll(".exam-audio-shelf .exam-audio")];
    const pages = [];
    const pageByQuestion = new Map();
    const pageKey = "exam-page:" + location.pathname + ":" + layout.dataset.paperId;
    const pageExpiry = Date.now() + Number(document.querySelector("#remaining").dataset.seconds) * 1000;
    let page = 0;
    if (size && questions.length) {
        let current = [];
        for (const [index,question] of questions.entries()) {
            const number = Number(question.dataset.questionOrder);
            const groupLength = Number(question.dataset.groupEnd) - number + 1;
            const startsGroup = questions[index-1]?.dataset.groupEnd !== question.dataset.groupEnd;
            if (current.length === size || (layout.dataset.keepAudioGroups === "true" && current.length
                    && startsGroup && groupLength <= size && current.length + groupLength > size)) {
                pages.push(current);
                current = [];
            }
            pageByQuestion.set(question.id, pages.length);
            current.push(question);
        }
        pages.push(current);
    }
    const links = new Map([...navigator.querySelectorAll(".q-pill")].map(link => [link.hash.slice(1),link]));
    const mobile = matchMedia("(max-width: 900px)");
    let active, frame;

    function mark() {
        frame = undefined;
        const threshold = header.getBoundingClientRect().bottom + (mobile.matches ? summary.offsetHeight : 0) + 28;
        const scroll = paper.scrollHeight > paper.clientHeight + 2 && getComputedStyle(paper).overflowY === "auto"
            ? paper : document.scrollingElement;
        const atEnd = scroll.scrollTop > 0 && scroll.scrollHeight - scroll.clientHeight - scroll.scrollTop < 4;
        const visible = pages.length ? pages[page] : questions;
        const current = atEnd && !pages.length ? visible.at(-1)
            : visible.findLast(question => question.getBoundingClientRect().top <= threshold) || visible[0];
        setActive(current);
    }
    function setActive(current) {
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
    function refreshClips() {
        if (!pages.length) return;
        const first = Number(pages[page][0].dataset.questionOrder);
        const last = Number(pages[page].at(-1).dataset.questionOrder);
        for (const clip of clips) {
            const audio = clip.querySelector("audio");
            const inPage = Number(clip.dataset.audioFirst) <= last && Number(clip.dataset.audioLast) >= first;
            clip.hidden = !inPage && audio.paused;
            // Atomic moves preserve playback. Older engines keep the shared player on the shelf.
            if (clip.hidden || !shelf.moveBefore) continue;
            const order = Math.max(first, Number(clip.dataset.audioFirst));
            const options = inPage ? pages[page][order-first].querySelector(".option-list") : null;
            const parent = options?.parentElement || shelf;
            if (clip.parentElement !== parent) parent.moveBefore(clip, options);
        }
    }
    function showPage(index) {
        page = index;
        try { sessionStorage.setItem(pageKey,String(page)); } catch {}
        try { localStorage.setItem(pageKey,JSON.stringify({page,expires:pageExpiry})); } catch {}
        const visible = pages[page];
        for (const question of questions) question.hidden = pageByQuestion.get(question.id) !== page;
        const previous = paging.querySelector("[data-prev-page]");
        const next = paging.querySelector("[data-next-page]");
        previous.disabled = page === 0;
        next.disabled = page === pages.length - 1;
        paging.querySelector("[data-exam-page-status]").textContent =
            `Trang ${page+1}/${pages.length} · Câu ${visible[0].dataset.questionOrder}–${visible.at(-1).dataset.questionOrder}`;
        refreshClips();
        layout.dispatchEvent(new Event("exam:page",{bubbles:true}));
    }
    function go(question, fromPager = false) {
        if (pages.length && pageByQuestion.get(question.id) !== page) showPage(pageByQuestion.get(question.id));
        const target = fromPager ? paging : question;
        target.scrollIntoView({block:"start"});
        HTMLElement.prototype.focus.call(question,{preventScroll:true});
        setActive(question);
        schedule();
    }
    paper.addEventListener("click", event => {
        const link = event.target.closest(".q-nav .q-pill, [data-listening-audio-link]");
        if (!link || event.button !== 0 || event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;
        const question = document.getElementById(link.hash.slice(1));
        if (!question) return;
        event.preventDefault();
        if (mobile.matches && navigator.contains(link)) navigator.open = false;
        go(question);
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
    if (pages.length) {
        let savedPage;
        try { savedPage = sessionStorage.getItem(pageKey); } catch {}
        if (savedPage == null) {
            try {
                const saved = JSON.parse(localStorage.getItem(pageKey));
                if (saved?.expires > Date.now() && Number.isInteger(saved.page)) savedPage = saved.page;
                else localStorage.removeItem(pageKey);
            } catch {}
        }
        const anchor = location.hash.slice(1);
        const reload = performance.getEntriesByType("navigation")[0]?.type === "reload";
        const restored = savedPage !== null && savedPage !== undefined && pages[Number(savedPage)] ? Number(savedPage) : undefined;
        const selected = reload && restored !== undefined ? restored : pageByQuestion.get(anchor) ?? restored ?? 0;
        paging.hidden = false;
        showPage(selected);
        if (pageByQuestion.has(anchor) && pageByQuestion.get(anchor) === selected) go(document.getElementById(anchor));
        else if (selected > 0) go(pages[selected][0], true);
        paging.querySelector("[data-prev-page]").addEventListener("click", () => go(pages[page-1][0],true));
        paging.querySelector("[data-next-page]").addEventListener("click", () => go(pages[page+1][0],true));
        for (const clip of clips) {
            clip.querySelector("audio").addEventListener("pause", refreshClips);
            clip.querySelector("audio").addEventListener("ended", refreshClips);
        }
        window.addEventListener("attempt:terminal",() => {
            try { sessionStorage.removeItem(pageKey); } catch {}
            try { localStorage.removeItem(pageKey); } catch {}
        },{once:true});
    }
})();
