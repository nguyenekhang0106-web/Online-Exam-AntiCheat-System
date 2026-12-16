"use strict";

(() => {
    const root = document.querySelector(".review");
    const index = root.querySelector(".rv-index");
    const cards = [...root.querySelectorAll("[data-response]")];
    const jumps = [...index.querySelectorAll("[data-jump]")];
    const filter = root.querySelector("#review-filter");
    const prev = root.querySelector("#rv-prev");
    const next = root.querySelector("#rv-next");
    const player = root.querySelector("#rv-player");
    const compact = matchMedia("(max-width: 900px)");
    let matches = [], current = -1, source;

    function media(card) {
        const image = card?.querySelector("img[data-image-src]");
        if (image && !image.hasAttribute("src")) {
            image.dataset.questionMedia = "";
            image.src = image.dataset.imageSrc;
        }
        // Adjacent questions may share one clip. Keep the same element and playhead.
        if (card?.dataset.audioSrc === source) return;
        const old = player.querySelector("audio");
        if (old) {
            old.pause();
            delete old.dataset.questionMedia;
            old.removeAttribute("src");
            old.load();
        }
        player.replaceChildren();
        source = card?.dataset.audioSrc;
        player.hidden = !source;
        if (!source) return;
        const audio = document.createElement("audio");
        audio.controls = true;
        audio.preload = "metadata";
        audio.dataset.questionMedia = "";
        audio.setAttribute("aria-label", card.dataset.clip);
        player.append(card.dataset.clip, audio);
        audio.src = source;
    }

    function show(number, navigate = false) {
        const card = cards[number];
        const position = matches.indexOf(number);
        if (cards[current]) {
            cards[current].hidden = true;
            jumps[current].removeAttribute("aria-current");
        }
        current = number;
        prev.disabled = position <= 0;
        next.disabled = position < 0 || position === matches.length - 1;
        root.querySelector("#rv-empty").hidden = !!card;
        media(card);
        if (!card) return;
        card.hidden = false;
        jumps[current].setAttribute("aria-current", "true");
        if (compact.matches) index.open = false;
        if (!navigate) return;
        const nav = index.querySelector("nav");
        const rect = jumps[current].getBoundingClientRect();
        const bounds = nav.getBoundingClientRect();
        if (rect.top < bounds.top || rect.bottom > bounds.bottom)
            nav.scrollTop += rect.top - bounds.top - nav.clientHeight / 2;
        card.querySelector("h2").focus({preventScroll:true});
        const content = root.querySelector(".rv-content");
        const top = content.getBoundingClientRect().top;
        if (top < 70 || top > innerHeight / 2) content.scrollIntoView({block:"start"});
    }

    function applyFilter() {
        const value = filter.value;
        matches = [];
        cards.forEach((card, i) => {
            const state = card.dataset.response;
            const match = !value || state === value || (value === "answered" && state !== "blank");
            jumps[i].hidden = !match;
            if (match) matches.push(i);
        });
        for (const grid of index.querySelectorAll(".rv-grid")) {
            grid.hidden = !grid.querySelector("button:not([hidden])");
            const title = grid.previousElementSibling;
            if (title?.matches("h3")) title.hidden = grid.hidden;
        }
        index.querySelector("nav").scrollTop = 0;
        root.querySelector("#rv-count").textContent = matches.length;
        show(matches[0]);
    }

    index.addEventListener("click", event => {
        const button = event.target.closest("[data-jump]");
        if (button) show(Number(button.dataset.jump), true);
    });
    compact.addEventListener("change", () => { index.open = !compact.matches; });
    filter.addEventListener("change", applyFilter);
    prev.addEventListener("click", () => show(matches[matches.indexOf(current)-1], true));
    next.addEventListener("click", () => show(matches[matches.indexOf(current)+1], true));
    window.addEventListener("pagehide", () => media(null));
    window.addEventListener("pageshow", event => { if (event.persisted) location.reload(); });
    index.open = !compact.matches;
    applyFilter();
})();
