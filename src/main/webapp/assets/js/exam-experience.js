(() => {
    function update(form) {
        const config = form.querySelector("[data-exam-experience]");
        if (!config) return;
        const sequential=form.elements.navigation?.value==="SEQUENTIAL";
        if(sequential){
            form.elements.pageSize.value="1";
            form.elements.audioPaging.value="FIXED";
        }
        for(const field of [form.elements.pageSize,form.elements.audioPaging]){
            for(const choice of field.options)choice.disabled=sequential && !choice.selected;
        }
        for (const label of form.querySelectorAll("[data-experience-custom]")) {
            const input = label.querySelector("input");
            label.hidden = form.elements[label.dataset.experienceCustom].value !== "CUSTOM";
            input.disabled = label.hidden;
            input.required = !label.hidden;
        }
        const questions = form.elements.mode.value === "RANDOM_PER_ATTEMPT"
            ? Number(form.elements.count.value) : Number(document.querySelector("[data-source-count]")?.dataset.sourceCount || 0);
        const preset = form.elements.pageSize.value;
        const size = Number(preset === "CUSTOM" ? form.elements.pageSizeCustom.value : preset);
        config.querySelector("[data-experience-estimate]").textContent = questions < 1
            ? "Số trang dự kiến sẽ hiện khi đề có câu hỏi."
            : preset !== "0" && size < 1 ? "Nhập số câu mỗi trang để xem dự kiến."
            : `${questions} câu · ${size && form.elements.audioPaging.value === "GROUP" ? "ít nhất " : ""}${size ? Math.ceil(questions / size) : 1} trang dự kiến`;
    }

    function init() {
        document.querySelectorAll("[data-exam-experience]").forEach(node => update(node.closest("form")));
    }
    document.addEventListener("input", event => {
        if (event.target.form) update(event.target.form);
    });
    document.addEventListener("crud:updated", init);
    init();
})();
