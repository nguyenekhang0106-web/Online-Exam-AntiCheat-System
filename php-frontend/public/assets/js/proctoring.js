(function () {
  const root = document.getElementById('examTakeRoot');
  if (!root) return;

  const attemptId = root.dataset.attemptId;
  const remainingSecInit = parseInt(root.dataset.remainingSeconds || '0', 10);
  const csrf = document.querySelector('meta[name="csrf-token"]')?.content || '';
  const baseUrl = root.dataset.baseUrl || '';

  const requireFullscreen = root.dataset.requireFullscreen === '1';
  const monitorFocus = root.dataset.monitorFocus === '1';
  const blockCopyPaste = root.dataset.blockCopyPaste === '1';

  // 1. Countdown Timer
  let remaining = Math.max(0, remainingSecInit);
  const timerEl = document.getElementById('examTimerDigits');
  const timeoutForm = document.getElementById('timeoutSubmitForm');
  let submitted = false;

  function renderTimer() {
    if (!timerEl) return;
    const h = Math.floor(remaining / 3600);
    const m = Math.floor((remaining % 3600) / 60);
    const s = remaining % 60;
    timerEl.textContent = [h, m, s].map((v) => String(v).padStart(2, '0')).join(':');
  }
  renderTimer();

  const timerIv = setInterval(() => {
    if (submitted) return;
    remaining = Math.max(0, remaining - 1);
    renderTimer();
    if (remaining <= 0) {
      submitted = true;
      clearInterval(timerIv);
      if (timeoutForm) timeoutForm.submit();
    }
  }, 1000);

  // 2. Autosave Answer + Palette Sync
  function updatePalette(questionId) {
    const card = document.querySelector(`.question-card[data-question-id="${questionId}"]`);
    const palBtn = document.querySelector(`.palette-btn[data-question-id="${questionId}"]`);
    if (!card || !palBtn) return;
    const checked = card.querySelectorAll('input[type="radio"]:checked, input[type="checkbox"]:checked').length > 0;
    const txt = card.querySelector('textarea');
    const hasText = txt && txt.value.trim() !== '';
    palBtn.classList.toggle('answered', checked || hasText);
  }

  async function saveQuestion(questionId) {
    const card = document.querySelector(`.question-card[data-question-id="${questionId}"]`);
    if (!card) return;
    const fd = new FormData();
    fd.append('csrf', csrf);
    fd.append('action', 'save');
    fd.append('id', attemptId);
    fd.append('question', questionId);

    card.querySelectorAll('input[type="radio"]:checked, input[type="checkbox"]:checked').forEach((inp) => {
      fd.append('option', inp.value);
    });
    const txt = card.querySelector('textarea');
    if (txt) {
      fd.append('text', txt.value);
    }

    try {
      await fetch(`${baseUrl}/student/attempts`, {
        method: 'POST',
        body: fd,
        headers: { 'X-Requested-With': 'XMLHttpRequest' },
      });
      updatePalette(questionId);
    } catch (_) {
      // Ignore transient network errors during autosave
    }
  }

  document.querySelectorAll('.question-card').forEach((card) => {
    const qid = card.dataset.questionId;
    card.querySelectorAll('input[type="radio"], input[type="checkbox"]').forEach((inp) => {
      inp.addEventListener('change', () => saveQuestion(qid));
    });
    const txt = card.querySelector('textarea');
    if (txt) {
      let debounce;
      txt.addEventListener('input', () => {
        clearTimeout(debounce);
        debounce = setTimeout(() => saveQuestion(qid), 600);
      });
    }
  });

  // 3. Proctoring Event Sender
  let lastEventAt = {};
  async function sendProctoringEvent(eventType, details = {}) {
    const now = Date.now();
    if (lastEventAt[eventType] && now - lastEventAt[eventType] < 1500) return;
    lastEventAt[eventType] = now;

    const fd = new FormData();
    fd.append('csrf', csrf);
    fd.append('attempt', attemptId);
    fd.append('eventType', eventType);
    fd.append('eventKey', `${eventType}-${now}-${Math.random().toString(36).slice(2, 8)}`);
    fd.append('payload', JSON.stringify(details));

    try {
      const res = await fetch(`${baseUrl}/student/proctoring/events`, {
        method: 'POST',
        body: fd,
        headers: { 'X-Requested-With': 'XMLHttpRequest' },
      });
      const data = await res.json();
      if (data && data.forcedSubmitted) {
        submitted = true;
        window.location.href = `${baseUrl}/student/attempts?action=confirm&id=${attemptId}`;
        return;
      }
      pollWarnings();
    } catch (_) {}
  }

  if (monitorFocus) {
    document.addEventListener('visibilitychange', () => {
      if (document.hidden) {
        sendProctoringEvent('TAB_HIDDEN', { hidden: true });
      }
    });
    window.addEventListener('blur', () => {
      sendProctoringEvent('WINDOW_BLUR', { blur: true });
    });
  }

  if (requireFullscreen) {
    const enterFsBtn = document.getElementById('enterFullscreenBtn');
    if (enterFsBtn) {
      enterFsBtn.addEventListener('click', () => {
        if (!document.fullscreenElement && document.documentElement.requestFullscreen) {
          document.documentElement.requestFullscreen().catch(() => {});
        }
      });
    }
    document.addEventListener('fullscreenchange', () => {
      if (!document.fullscreenElement) {
        sendProctoringEvent('FULLSCREEN_EXIT', { fullscreen: false });
      }
    });
  }

  if (blockCopyPaste) {
    ['copy', 'paste', 'cut', 'contextmenu'].forEach((evt) => {
      document.addEventListener(evt, (e) => {
        e.preventDefault();
        sendProctoringEvent(evt === 'copy' ? 'COPY_ATTEMPT' : evt === 'paste' ? 'PASTE_ATTEMPT' : 'CONTEXT_MENU', { type: evt });
      });
    });
  }

  // 4. Heartbeat every 15s
  setInterval(async () => {
    if (submitted) return;
    const fd = new FormData();
    fd.append('csrf', csrf);
    fd.append('attempt', attemptId);
    try {
      const res = await fetch(`${baseUrl}/student/proctoring/heartbeat`, { method: 'POST', body: fd });
      const data = await res.json();
      if (data && data.forcedSubmitted) {
        submitted = true;
        window.location.href = `${baseUrl}/student/attempts?action=confirm&id=${attemptId}`;
      }
    } catch (_) {}
  }, 15000);

  // 5. Warning Banner Polling & Acknowledge
  const shownWarnings = new Set();
  async function pollWarnings() {
    try {
      const res = await fetch(`${baseUrl}/student/proctoring/warnings?attempt=${encodeURIComponent(attemptId)}`);
      if (!res.ok) return;
      const data = await res.json();
      if (!data || !Array.isArray(data.warnings)) return;
      data.warnings.forEach((w) => {
        if (shownWarnings.has(w.id)) return;
        shownWarnings.add(w.id);
        showWarningBanner(w);
      });
    } catch (_) {}
  }

  function showWarningBanner(w) {
    const banner = document.createElement('div');
    banner.className = 'proctor-banner';
    banner.innerHTML = `
      <div style="font-weight:700;margin-bottom:4px">Cảnh báo giám sát (${w.observed_count}/${w.applied_limit})</div>
      <div style="font-size:13px;color:#e2e8f0;margin-bottom:10px">${w.body || w.title || 'Hệ thống ghi nhận vi phạm quy chế.'}</div>
      <button type="button" class="btn btn-primary btn-sm">Đã hiểu</button>
    `;
    banner.querySelector('button').addEventListener('click', async () => {
      const fd = new FormData();
      fd.append('csrf', csrf);
      fd.append('warning', w.id);
      await fetch(`${baseUrl}/student/proctoring/warnings/ack`, { method: 'POST', body: fd }).catch(() => {});
      banner.remove();
    });
    document.body.appendChild(banner);
  }

  setInterval(pollWarnings, 10000);
})();
