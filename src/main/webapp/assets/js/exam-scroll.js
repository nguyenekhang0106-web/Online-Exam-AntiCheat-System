(() => {
  const main = document.querySelector("main");
  const key = "exam-scroll:" + location.pathname;
  const exam = new URL(location.href).searchParams.get("id");
  const field = (form, name) => form.elements.namedItem(name)?.value || "";

  // Restore before the first complete paint, using the saved button as an
  // anchor when adding or reordering questions changes the page height.
  try {
    const state = JSON.parse(sessionStorage.getItem(key));
    sessionStorage.removeItem(key);
    const navigation = performance.getEntriesByType("navigation")[0];
    if (state && navigation?.type === "navigate" && Date.now() - state.time < 120000
        && (state.exam === exam || (state.action === "create" && exam))
        && !main.querySelector('[role="alert"]')) {
      for (const panel of state.action === "create" ? [] : main.querySelectorAll("details.assignment-panel")) {
        panel.open = field(panel.querySelector("form"), "scope") === state.panel;
      }
      const action = state.action === "create" ? "edit" : state.action;
      const button = [...main.querySelectorAll('button[name="action"]')].find(b =>
        b.value === action && field(b.form, "scope") === state.scope
        && (state.version === null || field(b.form, "version") === state.version)
        && (action !== "cancel" || field(b.form, "target") === state.target));
      const y = button ? scrollY + button.getBoundingClientRect().top - state.top : state.y;
      window.scrollTo({top: y, behavior: "instant"});
      button?.focus({preventScroll:true});
    }
  } catch { /* Storage can be disabled by browser settings. */ }

  main.addEventListener("submit", event => {
    const form = event.target;
    const button = event.submitter;
    if (form.method !== "post" || button?.name !== "action") return;
    const panel = main.querySelector("details.assignment-panel[open] form");
    try {
      sessionStorage.setItem(key, JSON.stringify({
        exam, action: button.value, scope: field(form, "scope"),
        // The add form can select a different question after a successful save.
        version: button.value === "add" ? null : field(form, "version"),
        target: field(form, "target"), panel: panel && field(panel, "scope"),
        top: button.getBoundingClientRect().top, y: scrollY, time: Date.now()
      }));
    } catch { /* Native form submission remains available. */ }
  });
})();
