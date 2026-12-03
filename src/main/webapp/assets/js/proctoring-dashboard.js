(() => {
  "use strict";
  const byId = id => document.getElementById(id);
  const monitor = byId("monitor");
  const base = monitor.dataset.base;
  const wsPath = monitor.dataset.ws || (base.replace(/\/teacher\/proctoring\/$/, "") + "/ws/teacher/proctoring/dashboard");
  const exam = byId("exam-choice"), filters = byId("filters"), cameraFilters = byId("camera-filters");
  const rtStatusEl = byId("rt-status"), rtStaleEl = byId("rt-stale"), updatedEl = byId("updated");
  const tabBtnOverview = byId("tab-btn-overview"), tabBtnCamera = byId("tab-btn-camera");
  const tabOverview = byId("tab-overview"), tabCamera = byId("tab-camera");
  const tabCameraBadge = byId("tab-camera-badge");
  const cameraReadyEl = byId("camera-ready-count"), cameraActiveEl = byId("camera-active-count");
  const cameraSlotCounter = byId("camera-slot-counter"), cameraPolicyNote = byId("camera-policy-note");
  const cameraStopAllBtn = byId("camera-stop-all"), cameraResetBtn = byId("camera-reset");
  const liveView = byId("live-view"), cameraPager = byId("camera-pager");
  const spotlightDialog = byId("camera-spotlight"), spotlightVideo = byId("spotlight-video");
  const spotlightTitle = byId("spotlight-title"), spotlightMeta = byId("spotlight-meta");
  const spotlightState = byId("spotlight-state"), spotlightPlaceholder = byId("spotlight-placeholder");
  const spotlightStopBtn = byId("spotlight-stop"), spotlightCloseBtn = byId("spotlight-close");

  const corePanels = ["summary", "participants", "events"];
  const allPanels = ["summary", "participants", "events", "camera"];
  const pages = {participants: 1, events: 1, camera: 1};

  const states = {NOT_STARTED:"Chưa bắt đầu", IN_PROGRESS:"Đang làm bài", SUBMITTED:"Đã nộp", AUTO_SUBMITTED:"Nộp khi hết giờ", FORCED_SUBMITTED:"Buộc kết thúc", CANCELLED:"Đã hủy", INVALIDATED:"Vô hiệu"};
  const connections = {CONNECTED:"Đang kết nối", DISCONNECTED:"Heartbeat quá hạn / mất kết nối", UNKNOWN:"Chưa xác định", NOT_APPLICABLE:"Không áp dụng"};
  const webcamLabels = {OFF:"Tắt theo đề", NOT_STARTED:"Chưa bật camera", UNKNOWN:"Chưa xác định", CAMERA_READY:"Camera sẵn sàng", CAMERA_INTERRUPTED:"Camera gián đoạn", AI_UNAVAILABLE:"AI không khả dụng"};
  const aiEventLabels = {NO_FACE:"Không thấy khuôn mặt", MULTIPLE_FACES:"Nhiều khuôn mặt"};
  const metrics = {assignedStudentCount:"Sinh viên được phân công", notStartedStudentCount:"Chưa bắt đầu", inProgressStudentCount:"Đang làm bài", submittedStudentCount:"Đã nộp bài", forcedSubmittedStudentCount:"Buộc kết thúc", warnedStudentCount:"Đang có cảnh báo", disconnectedStudentCount:"Mất kết nối", concurrentSessionStudentCount:"Nhiều phiên", totalAttemptCount:"Tổng lượt thi", totalWarningCount:"Tổng cảnh báo"};

  const DEBOUNCE_NORMAL_MS = 250;
  const DEBOUNCE_URGENT_MS = 60;
  const MAX_WAIT_MS = 1000;
  const PING_INTERVAL_MS = 30000;
  const PONG_TIMEOUT_MS = 10000;
  const CONNECT_TIMEOUT_MS = 10000;
  const INITIAL_FALLBACK_MS = 2500;
  const MAX_BACKOFF_MS = 30000;
  const MAX_SEEN_EVENTS = 512;
  const MAX_UNAVAIL_FAILURES = 4;
  const MIN_VISIBILITY_PING_GAP_MS = 5000;
  const SLEEP_RESYNC_MS = 60000;

  const CONTROL_TYPES = new Set(["CONNECTED", "SUBSCRIBED", "UNSUBSCRIBED", "PONG", "ERROR"]);
  const URGENT_HINTS = new Set(["WARNING_CREATED", "ATTEMPT_FORCED_SUBMITTED", "ATTEMPT_SUBMITTED"]);
  const HINT_TARGETS = {
    ATTEMPT_STARTED: () => filters.elements.status.value ? ["summary", "participants", "events"] : ["summary", "participants"],
    ATTEMPT_SUBMITTED: () => filters.elements.status.value ? ["summary", "participants", "events"] : ["summary", "participants"],
    ATTEMPT_PROGRESS_UPDATED: () => ["summary", "participants"],
    HEARTBEAT_UPDATED: () => ["summary", "participants"],
    CONNECTION_STATUS_CHANGED: () => ["summary", "participants", "events"],
    CONCURRENT_SESSION_CHANGED: () => ["summary", "participants", "events"],
    PROCTORING_EVENT_CREATED: () => ["summary", "participants", "events"],
    WARNING_CREATED: () => ["summary", "participants", "events"],
    ATTEMPT_FORCED_SUBMITTED: () => ["summary", "participants", "events"],
    REVIEW_UPDATED: () => ["summary", "participants", "events"],
    EXAM_UPDATED: () => ["summary", "participants", "events"]
  };

  const panelState = Object.fromEntries(allPanels.map(k => [k, {
    inFlight: false, controller: null, reqGen: 0, dirty: false, urgent: false,
    synced: false, stale: false, hasContent: false, error: null
  }]));

  let activeTab = "overview";
  let activeExamId = 0;
  let selectionGen = 0;
  let initialRestStartedGen = 0;
  let examLiveEnabled = false;
  let readyCameraCount = 0;
  let spotlightAttemptId = 0;

  const cameraCards = new Map();
  const cameraItemsByAttempt = new Map();

  let ws = null;
  let wsState = "IDLE";
  let wsConnected = false;
  let everConnected = false;
  let subscribedExamId = 0;
  let pendingSubscribe = null;
  let reqSeq = 0;
  let reconnectAttempt = 0;
  let unavailFailures = 0;
  let authStopped = null;
  let pageClosing = false;

  let flushTimer = null;
  let firstDirtyAt = 0;
  let reconnectTimer = null;
  let connectTimer = null;
  let initialFallbackTimer = null;
  let pingTimer = null;
  let pongTimer = null;
  let lastPingAt = 0;
  let hiddenSince = 0;
  let lastSyncUtc = "";
  const seenEventIds = new Set();

  const fillSelect = (formEl, name, labels) => {
    const select = formEl?.elements[name];
    if (!select) return;
    select.add(new Option("Tất cả", ""));
    Object.entries(labels).forEach(([value, label]) => select.add(new Option(label, value)));
  };
  fillSelect(filters, "status", states);
  fillSelect(filters, "connection", connections);
  fillSelect(cameraFilters, "status", states);
  fillSelect(cameraFilters, "connection", connections);

  function activePanels() {
    return activeTab === "camera" ? ["summary", "camera"] : corePanels;
  }

  function panelRoot(key) {
    return key === "camera" ? liveView : byId(key);
  }

  function node(tag, text, cls) {
    const el = document.createElement(tag);
    if (text != null) el.textContent = text;
    if (cls) el.className = cls;
    return el;
  }
  function button(title, action, disabled = false) {
    const el = node("button", title, "btn");
    el.type = "button";
    el.disabled = disabled;
    el.addEventListener("click", action);
    return el;
  }
  function review(id, event) {
    const el = node("a", event ? "Xem sự kiện" : "Xem lượt thi");
    const url = new URL(base + "reviews/detail", location.origin);
    url.searchParams.set("attempt", id);
    if (event) { url.searchParams.set("event", event); url.hash = "event-" + event; }
    el.href = url.href;
    return el;
  }
  function badgeColor(value) {
    const colors = {IN_PROGRESS:"blue", CONNECTED:"green", SUBMITTED:"green", AUTO_SUBMITTED:"green", FORCED_SUBMITTED:"red", DISCONNECTED:"red", INVALIDATED:"purple"};
    return colors[value] ?? "neutral";
  }
  function badge(value, labels) {
    return node("span", labels[value] ?? value, "badge badge-" + badgeColor(value));
  }
  const vietnamZone = "Asia/Ho_Chi_Minh";
  const dateTime = new Intl.DateTimeFormat("vi-VN", {timeZone:vietnamZone, dateStyle:"short", timeStyle:"medium"});
  const clockTime = new Intl.DateTimeFormat("vi-VN", {timeZone:vietnamZone, timeStyle:"medium"});
  function vietnamTime(value, clockOnly = false) {
    if (!value) return "—";
    const iso = String(value).replace(" ", "T");
    const date = new Date(/(?:Z|[+-]\d{2}:\d{2})$/.test(iso) ? iso : iso + "Z");
    if (!Number.isFinite(date.getTime())) return "—";
    return (clockOnly ? clockTime : dateTime).format(date) + " (UTC+7)";
  }

  function buildWsUrl() {
    const protocol = location.protocol === "https:" ? "wss:" : "ws:";
    return protocol + "//" + location.host + wsPath;
  }

  function nextRequestId() {
    reqSeq += 1;
    return "r-" + reqSeq;
  }

  function rememberEventId(eventId) {
    if (seenEventIds.has(eventId)) return false;
    if (seenEventIds.size >= MAX_SEEN_EVENTS) {
      const oldest = seenEventIds.values().next().value;
      if (oldest !== undefined) seenEventIds.delete(oldest);
    }
    seenEventIds.add(eventId);
    return true;
  }

  function liveStreamCount() {
    return window.liveCamera ? window.liveCamera.count() : 0;
  }

  function liveMaxStreams() {
    return window.liveCamera ? window.liveCamera.maxStreams : 4;
  }

  function updateCameraCountersUi() {
    const activeCount = liveStreamCount();
    const maxCount = liveMaxStreams();
    if (cameraReadyEl) cameraReadyEl.textContent = String(readyCameraCount);
    if (cameraActiveEl) cameraActiveEl.textContent = activeCount + " / " + maxCount;
    if (cameraSlotCounter) cameraSlotCounter.classList.toggle("is-full", activeCount >= maxCount);
    if (cameraStopAllBtn) cameraStopAllBtn.hidden = activeCount === 0;
    if (tabCameraBadge) {
      tabCameraBadge.textContent = activeCount + "/" + maxCount;
      tabCameraBadge.className = "badge " + (activeCount > 0 ? "badge-green" : "badge-neutral");
    }
    if (cameraPolicyNote) {
      if (!examLiveEnabled) {
        cameraPolicyNote.textContent = "Đề thi này chưa bật chính sách xem camera trực tiếp. Chỉ hiển thị trạng thái camera và bất thường AI.";
        cameraPolicyNote.classList.add("is-disabled");
      } else {
        cameraPolicyNote.textContent = "Chỉ mở video theo yêu cầu giảng viên · Tối đa 4 luồng đồng thời · Không thu âm, không ghi hình";
        cameraPolicyNote.classList.remove("is-disabled");
      }
    }
  }

  function updateStatusUi() {
    if (!activeExamId && !authStopped) {
      rtStatusEl.hidden = true;
      rtStaleEl.hidden = true;
      return;
    }
    rtStatusEl.hidden = false;
    const watchedPanels = activePanels();
    const allSynced = watchedPanels.every(k => panelState[k].synced);
    const anyError = watchedPanels.some(k => panelState[k].error !== null);
    const anyStale = watchedPanels.some(k => panelState[k].stale);
    const anyContent = watchedPanels.some(k => panelState[k].hasContent);
    const subValid = wsConnected && wsState === "SUBSCRIBED" && subscribedExamId === activeExamId && activeExamId > 0;

    let text = "Đang kết nối…";
    let tone = "is-sync";
    let showStale = false;

    if (authStopped === "EXPIRED") {
      text = "Phiên đăng nhập đã hết hạn";
      tone = "is-error";
    } else if (authStopped === "FORBIDDEN") {
      text = "Không có quyền truy cập";
      tone = "is-error";
    } else if (!navigator.onLine || wsState === "RECONNECTING") {
      text = "Mất kết nối — đang kết nối lại";
      tone = "is-warn";
      showStale = anyContent || anyStale;
    } else if (wsState === "UNAVAILABLE") {
      text = "Real-time không khả dụng";
      tone = "is-warn";
      showStale = anyStale;
    } else if (wsState === "CONNECTING") {
      text = "Đang kết nối…";
      tone = "is-sync";
      showStale = anyContent && anyStale;
    } else if (!subValid) {
      text = anyError ? "Real-time không khả dụng" : "Đang đồng bộ dữ liệu…";
      tone = anyError ? "is-warn" : "is-sync";
      showStale = anyContent && anyStale;
    } else if (anyError) {
      text = "Dữ liệu chưa đồng bộ — hãy thử lại";
      tone = "is-warn";
      showStale = anyContent;
    } else if (!allSynced || anyStale) {
      text = "Đang đồng bộ dữ liệu…";
      tone = "is-sync";
      showStale = anyContent && anyStale;
    } else {
      text = "Real-time đang hoạt động";
      tone = "is-live";
      showStale = false;
    }

    rtStatusEl.textContent = text;
    rtStatusEl.className = "rt-status " + tone;
    rtStaleEl.hidden = !showStale;
  }

  function markAllStale() {
    for (const k of allPanels) {
      if (panelState[k].hasContent) panelState[k].stale = true;
    }
    updateStatusUi();
  }

  function clearCameraGridDom(message) {
    for (const rec of cameraCards.values()) {
      if (rec.video.srcObject) rec.video.srcObject = null;
    }
    cameraCards.clear();
    cameraItemsByAttempt.clear();
    if (cameraPager) cameraPager.replaceChildren();
    if (liveView) {
      liveView.setAttribute("aria-busy", "false");
      if (message) liveView.replaceChildren(node("p", message, "notice"));
      else liveView.replaceChildren();
    }
  }

  function clearMonitoringPanels(message) {
    clearFlushTimer();
    closeSpotlight();
    window.liveCamera?.stopAll("auth-revoked");
    readyCameraCount = 0;
    updateCameraCountersUi();
    for (const k of allPanels) {
      panelState[k].controller?.abort();
      panelState[k].controller = null;
      panelState[k].inFlight = false;
      panelState[k].dirty = false;
      panelState[k].urgent = false;
      panelState[k].synced = false;
      panelState[k].stale = false;
      panelState[k].hasContent = false;
      panelState[k].error = message || null;
      if (k === "camera") {
        clearCameraGridDom(message);
      } else {
        const root = byId(k);
        if (root) {
          root.setAttribute("aria-busy", "false");
          if (message) root.replaceChildren(node("p", message, "notice"));
          else root.replaceChildren();
        }
      }
    }
    updatedEl.textContent = "";
    lastSyncUtc = "";
    updateStatusUi();
  }

  function clearFlushTimer() {
    if (flushTimer !== null) { clearTimeout(flushTimer); flushTimer = null; }
    firstDirtyAt = 0;
  }

  function clearInitialFallback() {
    if (initialFallbackTimer !== null) { clearTimeout(initialFallbackTimer); initialFallbackTimer = null; }
  }

  function clearReconnectTimer() {
    if (reconnectTimer !== null) { clearTimeout(reconnectTimer); reconnectTimer = null; }
  }

  function clearHealthTimers() {
    if (connectTimer !== null) { clearTimeout(connectTimer); connectTimer = null; }
    if (pingTimer !== null) { clearInterval(pingTimer); pingTimer = null; }
    if (pongTimer !== null) { clearTimeout(pongTimer); pongTimer = null; }
  }

  function teardownSocket(closeCode, closeReason) {
    clearHealthTimers();
    const old = ws;
    ws = null;
    wsConnected = false;
    subscribedExamId = 0;
    pendingSubscribe = null;
    if (old) {
      try {
        if (old.readyState === WebSocket.OPEN || old.readyState === WebSocket.CONNECTING) {
          if (closeCode) old.close(closeCode, closeReason || "");
          else old.close();
        }
      } catch (_) { /* ignore close errors */ }
    }
  }

  function stopRealtime(reason, message, redirectUrl) {
    authStopped = reason;
    wsState = reason;
    clearReconnectTimer();
    clearInitialFallback();
    teardownSocket(1000, "Auth ended");
    clearMonitoringPanels(message);
    if (redirectUrl) location.assign(redirectUrl);
  }

  function sendCommand(obj) {
    if (!ws || ws.readyState !== WebSocket.OPEN) return false;
    try {
      ws.send(JSON.stringify(obj));
      return true;
    } catch (_) {
      return false;
    }
  }

  function sendPing() {
    if (!ws || ws.readyState !== WebSocket.OPEN || !wsConnected || pageClosing || authStopped) return;
    if (pongTimer !== null) return;
    lastPingAt = performance.now();
    const ok = sendCommand({version: 1, type: "PING", requestId: nextRequestId()});
    if (!ok) {
      handleSocketLoss(1006, false);
      return;
    }
    pongTimer = setTimeout(() => {
      pongTimer = null;
      if (ws && ws.readyState === WebSocket.OPEN) {
        teardownSocket();
        handleSocketLoss(1006, false);
      }
    }, PONG_TIMEOUT_MS);
  }

  function startPingLoop() {
    if (pingTimer !== null) clearInterval(pingTimer);
    pingTimer = setInterval(sendPing, PING_INTERVAL_MS);
  }

  function sendSubscribe(examId) {
    if (!examId || !ws || ws.readyState !== WebSocket.OPEN || !wsConnected) return;
    const requestId = nextRequestId();
    pendingSubscribe = {requestId, examId, gen: selectionGen};
    wsState = "SUBSCRIBING";
    updateStatusUi();
    if (!sendCommand({version: 1, type: "SUBSCRIBE", requestId, examId})) {
      pendingSubscribe = null;
      handleSocketLoss(1006, false);
    }
  }

  function sendUnsubscribe(examId) {
    if (!examId || !ws || ws.readyState !== WebSocket.OPEN || !wsConnected) return;
    sendCommand({version: 1, type: "UNSUBSCRIBE", requestId: nextRequestId(), examId});
  }

  function connectSocket() {
    if (pageClosing || authStopped || !activeExamId) return;
    if (ws && (ws.readyState === WebSocket.OPEN || ws.readyState === WebSocket.CONNECTING)) return;
    clearReconnectTimer();
    teardownSocket();
    wsState = reconnectAttempt > 0 ? "RECONNECTING" : "CONNECTING";
    updateStatusUi();

    let sock;
    try {
      sock = new WebSocket(buildWsUrl());
    } catch (_) {
      wsState = "UNAVAILABLE";
      updateStatusUi();
      ensureInitialRestLoaded();
      return;
    }
    ws = sock;

    connectTimer = setTimeout(() => {
      connectTimer = null;
      if (sock === ws && !wsConnected) {
        teardownSocket();
        handleSocketLoss(1006, false);
      }
    }, CONNECT_TIMEOUT_MS);

    sock.addEventListener("open", () => {
      if (sock !== ws) return;
    });

    sock.addEventListener("message", event => {
      if (sock !== ws) return;
      if (typeof event.data !== "string") return;
      handleWsMessage(event.data);
    });

    sock.addEventListener("error", () => {
      if (sock !== ws) return;
    });

    sock.addEventListener("close", event => {
      if (sock !== ws) return;
      const wasConnectedBefore = wsConnected;
      teardownSocket();
      if (pageClosing || authStopped) return;
      handleSocketLoss(event.code, wasConnectedBefore);
    });
  }

  function scheduleReconnect() {
    if (pageClosing || authStopped || !activeExamId) return;
    if (reconnectTimer !== null) return;
    const baseDelay = Math.min(MAX_BACKOFF_MS, 1000 * Math.pow(2, Math.min(reconnectAttempt, 5)));
    const jittered = Math.min(MAX_BACKOFF_MS, Math.round(baseDelay * (0.8 + Math.random() * 0.4)));
    reconnectAttempt += 1;
    wsState = "RECONNECTING";
    updateStatusUi();
    reconnectTimer = setTimeout(() => {
      reconnectTimer = null;
      if (!navigator.onLine) {
        wsState = "RECONNECTING";
        updateStatusUi();
        return;
      }
      connectSocket();
    }, jittered);
  }

  async function probeAuthOnPolicyClose(gen) {
    if (!activeExamId || pageClosing || authStopped) return;
    try {
      const params = new URLSearchParams({examId: String(activeExamId)});
      const res = await fetch(base + "dashboard/summary?" + params, {cache: "no-store"});
      if (gen !== selectionGen || pageClosing || authStopped) return;
      if (res.redirected && new URL(res.url).pathname.endsWith("/login")) {
        stopRealtime("EXPIRED", "Phiên đăng nhập đã hết hạn.", res.url);
        return;
      }
      if (res.status === 401) {
        stopRealtime("EXPIRED", "Phiên đăng nhập đã hết hạn.");
        return;
      }
      if (res.status === 403) {
        stopRealtime("FORBIDDEN", "Bạn không còn quyền truy cập Dashboard.");
        return;
      }
      if (res.status === 404 && res.headers.get("Content-Type")?.includes("application/json")) {
        clearInitialFallback();
        clearReconnectTimer();
        wsState = "UNAVAILABLE";
        clearMonitoringPanels("Không tìm thấy đề trong phạm vi giảng dạy.");
        return;
      }
      scheduleReconnect();
    } catch (_) {
      if (gen === selectionGen && !pageClosing && !authStopped) scheduleReconnect();
    }
  }

  function handleSocketLoss(code, wasConnectedBefore) {
    markAllStale();
    ensureInitialRestLoaded();
    if (!activeExamId || pageClosing || authStopped) return;

    if (code === 1008) {
      wsState = "RECONNECTING";
      updateStatusUi();
      probeAuthOnPolicyClose(selectionGen);
      return;
    }
    if (code === 1013) {
      scheduleReconnect();
      return;
    }
    if (!wasConnectedBefore && !everConnected) {
      unavailFailures += 1;
      const watched = activePanels();
      const restHealthy = watched.every(k => panelState[k].synced && !panelState[k].error);
      if (restHealthy && navigator.onLine && unavailFailures >= MAX_UNAVAIL_FAILURES) {
        wsState = "UNAVAILABLE";
        updateStatusUi();
        return;
      }
    }
    scheduleReconnect();
  }

  function handleWsMessage(raw) {
    let msg;
    try {
      msg = JSON.parse(raw);
    } catch (_) {
      return;
    }
    if (typeof msg !== "object" || msg === null || Array.isArray(msg)) return;
    if (msg.version !== 1 || typeof msg.type !== "string") return;

    if (CONTROL_TYPES.has(msg.type)) {
      handleControlMessage(msg);
      return;
    }
    handleBusinessHint(msg);
  }

  function handleControlMessage(msg) {
    switch (msg.type) {
      case "CONNECTED":
        if (typeof msg.serverTimeUtc !== "string") return;
        if (connectTimer !== null) { clearTimeout(connectTimer); connectTimer = null; }
        wsConnected = true;
        everConnected = true;
        wsState = "CONNECTED";
        unavailFailures = 0;
        startPingLoop();
        if (activeExamId > 0) sendSubscribe(activeExamId);
        updateStatusUi();
        break;

      case "SUBSCRIBED": {
        if (!Number.isSafeInteger(msg.examId) || msg.examId < 1 || typeof msg.serverTimeUtc !== "string") return;
        const matchedPending = pendingSubscribe && pendingSubscribe.requestId === msg.requestId;
        if (matchedPending) pendingSubscribe = null;
        if (msg.examId !== activeExamId) {
          subscribedExamId = msg.examId;
          if (activeExamId > 0) sendSubscribe(activeExamId);
          else sendUnsubscribe(msg.examId);
          return;
        }
        subscribedExamId = msg.examId;
        wsState = "SUBSCRIBED";
        reconnectAttempt = 0;
        clearInitialFallback();
        const watched = activePanels();
        const silent = watched.every(k => panelState[k].hasContent);
        syncActivePanels({silent, fromSubscription: true});
        updateStatusUi();
        break;
      }

      case "UNSUBSCRIBED":
        if (Number.isSafeInteger(msg.examId) && subscribedExamId === msg.examId) {
          subscribedExamId = 0;
          if (wsConnected) wsState = "CONNECTED";
          updateStatusUi();
        }
        break;

      case "PONG":
        if (pongTimer !== null) { clearTimeout(pongTimer); pongTimer = null; }
        break;

      case "ERROR": {
        const code = typeof msg.code === "string" ? msg.code : "";
        const reqId = typeof msg.requestId === "string" ? msg.requestId : null;
        if (pendingSubscribe && (reqId === null || reqId === pendingSubscribe.requestId)) {
          const deniedExam = pendingSubscribe.examId;
          pendingSubscribe = null;
          if (code === "ACCESS_DENIED" && deniedExam === activeExamId) {
            if (subscribedExamId > 0 && subscribedExamId !== deniedExam) {
              sendUnsubscribe(subscribedExamId);
            }
            wsState = "CONNECTED";
            clearInitialFallback();
            clearMonitoringPanels("Không tìm thấy đề trong phạm vi giảng dạy.");
            return;
          }
        }
        updateStatusUi();
        break;
      }
    }
  }

  function handleBusinessHint(msg) {
    if (typeof msg.eventId !== "string" || msg.eventId.length === 0 || msg.eventId.length > 64) return;
    if (!Number.isSafeInteger(msg.examId) || msg.examId < 1) return;
    if (msg.attemptId !== null && (!Number.isSafeInteger(msg.attemptId) || msg.attemptId < 1)) return;
    if (typeof msg.serverTimeUtc !== "string" || msg.serverTimeUtc.length === 0) return;

    if (msg.examId !== activeExamId || msg.examId !== subscribedExamId) return;
    if (!rememberEventId(msg.eventId)) return;

    if (msg.attemptId && (msg.type === "PROCTORING_EVENT_CREATED" || msg.type === "CONNECTION_STATUS_CHANGED" || msg.type === "HEARTBEAT_UPDATED")) {
      const prevOutcome = window.liveCamera?.getOutcome(msg.attemptId);
      if (prevOutcome?.state === "unavailable") {
        window.liveCamera.clearOutcome(msg.attemptId);
      }
    }

    const resolver = Object.prototype.hasOwnProperty.call(HINT_TARGETS, msg.type)
      ? HINT_TARGETS[msg.type]
      : null;
    const baseTargets = resolver ? resolver() : corePanels;
    const urgent = URGENT_HINTS.has(msg.type);

    if (activeTab === "camera") {
      for (const k of baseTargets) {
        if (k !== "summary" && panelState[k].hasContent) panelState[k].stale = true;
      }
      scheduleRefresh(["summary", "camera"], urgent);
    } else {
      if (panelState.camera.hasContent) panelState.camera.stale = true;
      scheduleRefresh(baseTargets, urgent);
    }
  }

  function scheduleRefresh(targets, urgent) {
    if (!activeExamId || authStopped || pageClosing) return;
    for (const key of targets) {
      if (!panelState[key]) continue;
      panelState[key].dirty = true;
      if (urgent) panelState[key].urgent = true;
    }
    const now = performance.now();
    if (firstDirtyAt === 0) firstDirtyAt = now;
    const anyUrgent = allPanels.some(k => panelState[k].dirty && panelState[k].urgent);
    const desiredDelay = anyUrgent ? DEBOUNCE_URGENT_MS : DEBOUNCE_NORMAL_MS;
    const remainingCap = Math.max(0, MAX_WAIT_MS - (now - firstDirtyAt));
    const delay = Math.min(desiredDelay, remainingCap);
    if (flushTimer !== null) clearTimeout(flushTimer);
    flushTimer = setTimeout(flushDirtyPanels, delay);
  }

  function flushDirtyPanels() {
    flushTimer = null;
    firstDirtyAt = 0;
    if (!activeExamId || authStopped || pageClosing) return;
    for (const key of activePanels()) {
      const st = panelState[key];
      if (!st.dirty) continue;
      if (st.inFlight) continue;
      st.dirty = false;
      st.urgent = false;
      load(key, {silent: st.hasContent, abortExisting: false});
    }
  }

  function summary(data, root) {
    if (String(data.examId) !== String(activeExamId) || !data.generatedAtUtc) throw Error("Dữ liệu tổng quan không hợp lệ.");
    const grid = node("div", null, "metrics");
    for (const [key, label] of Object.entries(metrics)) {
      if (!Number.isFinite(data[key])) throw Error("Thiếu chỉ số tổng quan.");
      const card = node("div", label, "metric");
      card.append(node("strong", data[key]));
      grid.append(card);
    }
    root.append(grid, node("p", "Một sinh viên có thể đồng thời có cảnh báo, mất kết nối và có nhiều phiên."));
    const opt = exam.selectedOptions[0];
    if (opt && typeof data.examTitle === "string" && typeof data.examStatus === "string") {
      opt.textContent = data.examTitle + " · " + data.examStatus;
    }
    const hasPublicFlag = typeof data.publicExam === "boolean" || data.publicExam === 0 || data.publicExam === 1;
    const isPublic = hasPublicFlag
      ? Boolean(data.publicExam)
      : Boolean(opt && opt.dataset.public === "true");
    if (opt && hasPublicFlag) {
      opt.dataset.public = String(isPublic);
    }
    const hasLiveFlag = typeof data.liveCameraEnabled === "boolean" || data.liveCameraEnabled === 0 || data.liveCameraEnabled === 1;
    if (hasLiveFlag) {
      const prevLive = examLiveEnabled;
      examLiveEnabled = Boolean(data.liveCameraEnabled);
      if (opt) opt.dataset.live = String(examLiveEnabled);
      if (prevLive && !examLiveEnabled) {
        closeSpotlight();
        window.liveCamera?.stopAll("unavailable");
      }
    }
    if (Number.isFinite(data.readyCameraCount)) {
      readyCameraCount = data.readyCameraCount;
    }
    updateCameraCountersUi();
    refreshVisibleCameraCardStates();

    if (isPublic) {
      root.append(node("p", "Đề công khai: số sinh viên đủ điều kiện được xác định tại thời điểm truy vấn."));
    }
    lastSyncUtc = data.generatedAtUtc;
    updatedEl.textContent = "Tổng quan cập nhật lúc " + vietnamTime(data.generatedAtUtc);
  }

  function openStudentInCameraTab(item) {
    if (!item || !item.attemptId || !activeExamId) return;
    if (cameraFilters) {
      const hasNarrowFilter = cameraFilters.elements.q.value
        || cameraFilters.elements.status.value
        || cameraFilters.elements.connection.value
        || cameraFilters.elements.camera.value;
      if (hasNarrowFilter && !cameraItemsByAttempt.has(Number(item.attemptId))) {
        cameraFilters.reset();
        pages.camera = 1;
        panelState.camera.stale = true;
      }
    }
    if (activeTab !== "camera") {
      setTab("camera");
    }
    window.liveCamera?.watch({
      exam: activeExamId,
      attempt: item.attemptId,
      name: item.fullName
    });
  }

  function studentRow(p, openDetails) {
    const student = node("div", p.fullName);
    student.append(node("small", p.studentCode ?? "—"));
    if (!p.attemptId) return [student, "—", badge(p.attemptStatus, states), "—", "—", "—", "—", "—", "—"];
    const progress = node("div"), bar = node("progress");
    bar.max = 100;
    bar.value = p.progressPercent;
    bar.setAttribute("aria-label", "Tiến độ trả lời");
    progress.append(bar, node("small", p.answeredQuestionCount + "/" + p.totalQuestionCount + " câu · " + Number(p.progressPercent).toLocaleString("vi-VN") + "%"));
    const warning = node("div", p.autoEnforcementEnabled ? p.warningCount + "/" + p.warningThreshold + " cảnh báo" : p.warningCount + " cảnh báo");
    if (!p.autoEnforcementEnabled) warning.append(node("small", p.warningThreshold == null ? "Không có ngưỡng tổng · chế độ cũ hoặc chưa cấu hình" : "Tự động kết thúc đang tắt"));
    const conn = node("div");
    conn.append(badge(p.connectionStatus, connections));
    const webcamStates = {OFF:"Không áp dụng", NOT_STARTED:"Chưa bật", UNKNOWN:"Chưa xác định",
      CAMERA_READY:"Đã báo camera sẵn sàng", CAMERA_INTERRUPTED:"Camera gián đoạn", AI_UNAVAILABLE:"AI không khả dụng"};
    conn.append(node("small", "Webcam · " + (webcamStates[p.webcamState] || webcamStates.UNKNOWN)));
    if (p.webcamReportedAt) conn.append(node("small", "Báo cáo lúc " + vietnamTime(p.webcamReportedAt)));
    if (p.faceEventCount) conn.append(node("small", p.faceEventCount + " tín hiệu AI · " + vietnamTime(p.latestFaceAt)));
    if (p.lastHeartbeatAt && p.connectionStatus !== "NOT_APPLICABLE") {
      conn.append(node("small", vietnamTime(p.lastHeartbeatAt)));
    }
    const actions = node("div");
    actions.append(review(p.attemptId));
    if (p.attemptStatus === "IN_PROGRESS" && examLiveEnabled) {
      const watch = document.createElement("button");
      watch.type = "button";
      watch.className = "btn participant-watch-btn";
      watch.textContent = "Xem camera";
      watch.onclick = () => openStudentInCameraTab(p);
      actions.append(watch);
    }
    if (p.attemptStatus === "FORCED_SUBMITTED") {
      const more = node("details");
      more.dataset.attemptId = String(p.attemptId);
      if (openDetails.has(String(p.attemptId))) more.open = true;
      more.append(node("summary", "Chi tiết điểm"),
        node("p", "Điểm gốc: " + (p.rawScore ?? "—") + " · Điểm trừ: " + (p.penaltyScore ?? "—") + " · Điểm cuối: " + (p.finalScore ?? "—")),
        node("p", (p.forcedSubmissionReason ?? "—") + " · " + vietnamTime(p.forcedSubmittedAt)));
      actions.append(more);
    } else if ((p.attemptStatus === "SUBMITTED" || p.attemptStatus === "AUTO_SUBMITTED") && p.finalScore != null) {
      const more = node("details");
      more.dataset.attemptId = String(p.attemptId);
      if (openDetails.has(String(p.attemptId))) more.open = true;
      more.append(node("summary", "Chi tiết điểm"),
        node("p", "Điểm gốc: " + (p.rawScore ?? "—") + " · Điểm trừ: " + (p.penaltyScore ?? "—") + " · Điểm cuối: " + (p.finalScore ?? "—")));
      actions.append(more);
    }
    return [student, "Lượt " + p.attemptNumber, badge(p.attemptStatus, states), vietnamTime(p.startedAt), progress, warning, conn, p.concurrentSessionDetected ? p.activeSessionCount + " · Nhiều phiên" : p.activeSessionCount, actions];
  }

  function eventRow(e) {
    const warning = e.warningId ? "Chính thức #" + e.warningId + (e.triggeredForcedSubmission ? " · Kích hoạt buộc nộp" : "") : "—";
    const labels = {KEYBOARD_SHORTCUT:"Phím tắt giới hạn", PAGE_RELOAD:"Tải lại trang thi",
      CONCURRENT_TAB_DETECTED:"Cửa sổ phụ cùng phiên", CONCURRENT_SESSION_DETECTED:"Nhiều phiên đăng nhập",
      CONNECTION_LOST:"Mất kết nối", CONNECTION_RESTORED:"Khôi phục kết nối", HEARTBEAT_TIMEOUT:"Quá hạn heartbeat",
      SESSION_REVOKED:"Thu hồi phiên", SESSION_EXPIRED:"Phiên hết hạn", SESSION_ACCESS_CHANGED:"Thay đổi quyền"};
    const signal = (labels[e.eventType] ?? e.eventType)
      + (e.observations ? " · " + e.observations + " lần" : "");
    const actions = node("div");
    actions.append(review(e.attemptId, e.eventId));
    if (e.hasEvidence) {
      const link = node("a", "Xem ảnh bằng chứng");
      const url = new URL(base + "evidence", location.origin);
      url.searchParams.set("attempt", e.attemptId);
      url.searchParams.set("event", e.eventId);
      link.href = url.href;
      link.target = "_blank";
      link.rel = "noopener noreferrer";
      const line = node("div");
      line.append(link);
      actions.append(line);
    }
    return [vietnamTime(e.serverAcceptedAt), e.studentName, "#" + e.attemptId + (e.attemptStatus ? " · " + (states[e.attemptStatus] || e.attemptStatus) : ""), signal, e.source ?? "—", e.severity, warning, e.reviewStatus ?? "Chưa xem xét", actions];
  }

  function list(key, data, root, openDetails) {
    if (!Array.isArray(data.items) || data.page !== pages[key] || typeof data.hasMore !== "boolean") {
      throw Error("Dữ liệu danh sách không hợp lệ.");
    }
    const students = key === "participants";
    if (data.items.length) {
      const wrap = node("div", null, "scroll"), table = node("table"), head = table.createTHead().insertRow();
      const cols = students
        ? ["Sinh viên", "Lượt", "Trạng thái", "Bắt đầu", "Tiến độ", "Cảnh báo", "Kết nối", "Phiên", "Chi tiết"]
        : ["Thời gian nhận", "Sinh viên", "ID lượt", "Sự kiện", "Nguồn", "Mức độ", "Cảnh báo", "Xem xét", "Chi tiết"];
      cols.forEach(label => head.append(node("th", label)));
      const body = table.createTBody();
      for (const item of data.items) {
        const row = body.insertRow();
        for (const field of (students ? studentRow(item, openDetails) : eventRow(item))) row.insertCell().append(field ?? "—");
      }
      wrap.tabIndex = 0;
      wrap.append(table);
      root.append(wrap);
    } else {
      root.append(node("p", students ? "Chưa có sinh viên phù hợp." : "Chưa có sự kiện phù hợp.", "notice"));
    }
    const pager = node("nav", null, "pager");
    const turn = delta => { pages[key] += delta; load(key, {silent: false, abortExisting: true}); };
    pager.append(
      button("Trang trước", () => turn(-1), data.page <= 1),
      node("span", "Trang " + data.page + " · " + data.items.length + " bản ghi"),
      button("Trang sau", () => turn(1), !data.hasMore)
    );
    root.append(pager);
  }

  /* ---------- Multi-Camera Card Creation & Non-Disruptive Reconciliation ---------- */

  function computeViewerState(item) {
    const attemptId = item.attemptId ? Number(item.attemptId) : 0;
    const session = attemptId ? window.liveCamera?.getSession(attemptId) : null;
    if (session) {
      if (session.state === "watching" && session.stream) {
        return {
          state: "watching",
          badge: "Đang xem trực tiếp",
          overlay: "",
          primaryLabel: "Dừng xem",
          primaryMode: "stop",
          primaryDisabled: false,
          canEnlarge: true
        };
      }
      return {
        state: session.state,
        badge: session.stream ? "Đang chờ video" : "Đang kết nối camera",
        overlay: session.stream ? "Đang chờ khung hình video…" : "Đang thiết lập đường truyền camera…",
        primaryLabel: "Dừng xem",
        primaryMode: "stop",
        primaryDisabled: false,
        canEnlarge: false
      };
    }

    if (!examLiveEnabled) {
      return {
        state: "unavailable",
        badge: "Camera không khả dụng",
        overlay: "Đề thi chưa bật chính sách xem camera trực tiếp.",
        primaryLabel: "Xem camera",
        primaryMode: "none",
        primaryDisabled: true,
        canEnlarge: false
      };
    }

    if (!attemptId || item.attemptStatus !== "IN_PROGRESS") {
      return {
        state: "unavailable",
        badge: "Camera không khả dụng",
        overlay: item.attemptStatus === "NOT_STARTED"
          ? "Sinh viên chưa bắt đầu làm bài."
          : "Lượt thi đã kết thúc (" + (states[item.attemptStatus] ?? item.attemptStatus) + ").",
        primaryLabel: "Xem camera",
        primaryMode: "none",
        primaryDisabled: true,
        canEnlarge: false
      };
    }

    if (item.connectionStatus === "DISCONNECTED") {
      return {
        state: "unavailable",
        badge: "Camera không khả dụng",
        overlay: "Sinh viên đang mất kết nối với phòng thi.",
        primaryLabel: "Xem camera",
        primaryMode: "none",
        primaryDisabled: true,
        canEnlarge: false
      };
    }

    if (item.webcamState === "OFF" || item.webcamState === "NOT_STARTED" || item.webcamState === "CAMERA_INTERRUPTED") {
      return {
        state: "unavailable",
        badge: "Camera không khả dụng",
        overlay: item.webcamState === "CAMERA_INTERRUPTED"
          ? "Camera phía sinh viên đang bị gián đoạn."
          : "Sinh viên chưa bật camera.",
        primaryLabel: "Xem camera",
        primaryMode: "none",
        primaryDisabled: true,
        canEnlarge: false
      };
    }

    const full = liveStreamCount() >= liveMaxStreams();
    const outcome = window.liveCamera?.getOutcome(attemptId);
    if (outcome) {
      const badgeMap = {
        disconnected: "Mất kết nối",
        unavailable: "Camera không khả dụng",
        error: "Lỗi"
      };
      return {
        state: outcome.state,
        badge: badgeMap[outcome.state] || "Lỗi",
        overlay: full && outcome.state !== "error"
          ? "Đã mở tối đa 4/4 camera. Hãy dừng một luồng để xem lại."
          : outcome.message,
        primaryLabel: "Thử kết nối lại",
        primaryMode: "watch",
        primaryDisabled: full,
        canEnlarge: false
      };
    }

    return {
      state: "idle",
      badge: "Chưa xem",
      overlay: full
        ? "Đã mở tối đa 4/4 camera. Hãy dừng một luồng trước khi mở thêm."
        : "Nhấn Xem camera để mở luồng trực tiếp theo yêu cầu.",
      primaryLabel: "Xem camera",
      primaryMode: "watch",
      primaryDisabled: full,
      canEnlarge: false
    };
  }

  function createCameraCard(cardKey) {
    const el = node("article", null, "camera-card");
    el.dataset.cardKey = cardKey;

    const stage = node("div", null, "camera-stage");
    const badgesWrap = node("div", null, "camera-stage-badges");
    const viewerBadge = node("span", "Chưa xem", "camera-viewer-badge is-idle");
    const aiPill = node("span", "", "camera-ai-pill");
    aiPill.hidden = true;
    badgesWrap.append(viewerBadge, aiPill);

    const video = document.createElement("video");
    video.autoplay = true;
    video.muted = true;
    video.playsInline = true;

    const overlay = node("div", "", "camera-stage-overlay");
    stage.append(badgesWrap, video, overlay);

    const body = node("div", null, "camera-card-body");
    const top = node("div", null, "camera-card-top");
    const info = node("div", null, "camera-student-info");
    const nameEl = node("h3", "", "camera-student-name");
    const codeEl = node("p", "", "camera-student-code");
    info.append(nameEl, codeEl);
    const statusBadge = node("span", "", "badge badge-neutral");
    top.append(info, statusBadge);

    const meta = node("dl", null, "camera-meta-list");
    const mkRow = label => {
      const row = node("div", null, "camera-meta-row");
      const dt = node("dt", label);
      const dd = node("dd", "—");
      row.append(dt, dd);
      meta.append(row);
      return dd;
    };
    const camVal = mkRow("Camera");
    const connVal = mkRow("Kết nối");
    const aiVal = mkRow("Bất thường AI");

    const actions = node("div", null, "camera-card-actions");
    const btnPrimary = node("button", "Xem camera", "btn btn-primary");
    btnPrimary.type = "button";
    const btnEnlarge = node("button", "Phóng lớn", "btn");
    btnEnlarge.type = "button";
    btnEnlarge.hidden = true;
    const reviewWrap = node("span", null, "camera-review-link");
    actions.append(btnPrimary, btnEnlarge, reviewWrap);

    body.append(top, meta, actions);
    el.append(stage, body);

    const rec = {
      el, stage, video, overlay, viewerBadge, aiPill,
      nameEl, codeEl, statusBadge, camVal, connVal, aiVal,
      btnPrimary, btnEnlarge, reviewWrap, reviewAttemptId: 0, item: null, mode: "none"
    };

    btnPrimary.addEventListener("click", () => {
      const p = rec.item;
      if (!p || !p.attemptId) return;
      if (rec.mode === "stop") {
        if (spotlightAttemptId === Number(p.attemptId)) closeSpotlight();
        window.liveCamera?.stop(p.attemptId, "user-stop");
      } else if (rec.mode === "watch") {
        window.liveCamera?.watch({exam: activeExamId, attempt: p.attemptId, name: p.fullName});
      }
    });

    btnEnlarge.addEventListener("click", () => {
      if (rec.item?.attemptId) openSpotlight(rec.item.attemptId);
    });

    return rec;
  }

  function applyViewerStateToCard(rec) {
    const item = rec.item;
    if (!item) return;
    const view = computeViewerState(item);
    const session = item.attemptId ? window.liveCamera?.getSession(item.attemptId) : null;

    rec.mode = view.primaryMode;
    rec.el.classList.toggle("is-watching", view.state === "watching");
    rec.stage.classList.toggle("is-live", view.state === "watching");
    rec.stage.classList.toggle("has-stream", Boolean(session?.stream));

    const badgeCls = "camera-viewer-badge is-" + view.state;
    if (rec.viewerBadge.className !== badgeCls) rec.viewerBadge.className = badgeCls;
    if (rec.viewerBadge.textContent !== view.badge) rec.viewerBadge.textContent = view.badge;
    if (rec.overlay.textContent !== view.overlay) rec.overlay.textContent = view.overlay;

    const btnCls = view.primaryMode === "stop" ? "btn" : "btn btn-primary";
    if (rec.btnPrimary.className !== btnCls) rec.btnPrimary.className = btnCls;
    if (rec.btnPrimary.textContent !== view.primaryLabel) rec.btnPrimary.textContent = view.primaryLabel;
    if (rec.btnPrimary.disabled !== view.primaryDisabled) rec.btnPrimary.disabled = view.primaryDisabled;

    const hideEnlarge = !view.canEnlarge;
    if (rec.btnEnlarge.hidden !== hideEnlarge) rec.btnEnlarge.hidden = hideEnlarge;
    if (rec.btnEnlarge.disabled !== hideEnlarge) rec.btnEnlarge.disabled = hideEnlarge;

    if (session?.stream) {
      window.liveCamera.attachVideo(session, rec.video);
    } else if (rec.video.srcObject !== null) {
      rec.video.srcObject = null;
    }
  }

  function updateCameraCard(rec, item) {
    rec.item = item;
    rec.el.dataset.attemptId = item.attemptId ? String(item.attemptId) : "";
    const faceCount = Number(item.faceEventCount) || 0;
    rec.el.classList.toggle("has-ai-alert", faceCount > 0);

    if (faceCount > 0) {
      const pillText = faceCount + " bất thường AI";
      if (rec.aiPill.textContent !== pillText) rec.aiPill.textContent = pillText;
      rec.aiPill.hidden = false;
    } else {
      rec.aiPill.hidden = true;
    }

    if (rec.nameEl.textContent !== item.fullName) rec.nameEl.textContent = item.fullName;
    const codeText = "MSSV: " + (item.studentCode || "—") + (item.attemptNumber ? " · Lượt " + item.attemptNumber : "");
    if (rec.codeEl.textContent !== codeText) rec.codeEl.textContent = codeText;

    const stText = states[item.attemptStatus] ?? item.attemptStatus;
    const stCls = "badge badge-" + badgeColor(item.attemptStatus);
    if (rec.statusBadge.textContent !== stText) rec.statusBadge.textContent = stText;
    if (rec.statusBadge.className !== stCls) rec.statusBadge.className = stCls;

    const camText = webcamLabels[item.webcamState] || webcamLabels.UNKNOWN;
    const camCls = item.webcamState === "CAMERA_READY"
      ? "is-ok"
      : (item.webcamState === "CAMERA_INTERRUPTED" || item.webcamState === "AI_UNAVAILABLE" ? "is-warn" : "");
    if (rec.camVal.textContent !== camText) rec.camVal.textContent = camText;
    if (rec.camVal.className !== camCls) rec.camVal.className = camCls;

    const connBase = connections[item.connectionStatus] ?? item.connectionStatus;
    const connText = item.concurrentSessionDetected
      ? connBase + " (" + item.activeSessionCount + " phiên)"
      : connBase;
    const connCls = item.connectionStatus === "CONNECTED" && !item.concurrentSessionDetected
      ? "is-ok"
      : (item.connectionStatus === "DISCONNECTED" || item.concurrentSessionDetected ? "is-alert" : "");
    if (rec.connVal.textContent !== connText) rec.connVal.textContent = connText;
    if (rec.connVal.className !== connCls) rec.connVal.className = connCls;

    let aiText = "0 sự kiện AI";
    if (faceCount > 0) {
      const latestAiLabel = aiEventLabels[item.latestEventType] ? " (" + aiEventLabels[item.latestEventType] + ")" : "";
      aiText = faceCount + " sự kiện AI" + latestAiLabel + (item.latestFaceAt ? " · " + vietnamTime(item.latestFaceAt, true) : "");
    } else if (item.warningCount > 0) {
      aiText = "0 AI · " + item.warningCount + " cảnh báo";
    }
    const aiCls = faceCount > 0 ? "is-alert" : "";
    if (rec.aiVal.textContent !== aiText) rec.aiVal.textContent = aiText;
    if (rec.aiVal.className !== aiCls) rec.aiVal.className = aiCls;

    const nextAttempt = item.attemptId ? Number(item.attemptId) : 0;
    if (rec.reviewAttemptId !== nextAttempt) {
      rec.reviewAttemptId = nextAttempt;
      rec.reviewWrap.replaceChildren();
      if (nextAttempt > 0) rec.reviewWrap.append(review(nextAttempt));
    }

    applyViewerStateToCard(rec);
  }

  function refreshVisibleCameraCardStates() {
    for (const rec of cameraCards.values()) {
      applyViewerStateToCard(rec);
    }
    syncSpotlightUi();
  }

  function renderCameraPanel(data) {
    if (!Array.isArray(data.items) || data.page !== pages.camera || typeof data.hasMore !== "boolean") {
      throw Error("Dữ liệu lưới camera không hợp lệ.");
    }

    cameraItemsByAttempt.clear();
    for (const item of data.items) {
      if (item.attemptId) cameraItemsByAttempt.set(Number(item.attemptId), item);
    }

    // Release any stream whose student left the current page or whose attempt is no longer IN_PROGRESS.
    if (window.liveCamera) {
      for (const activeAttemptId of window.liveCamera.activeIds()) {
        const currentItem = cameraItemsByAttempt.get(activeAttemptId);
        if (!currentItem) {
          if (spotlightAttemptId === activeAttemptId) closeSpotlight();
          window.liveCamera.stop(activeAttemptId, "off-page");
        } else if (!examLiveEnabled || currentItem.attemptStatus !== "IN_PROGRESS" || currentItem.connectionStatus === "DISCONNECTED") {
          if (spotlightAttemptId === activeAttemptId) closeSpotlight();
          window.liveCamera.stop(activeAttemptId, "unavailable");
        }
      }
    }

    if (data.items.length === 0) {
      for (const rec of cameraCards.values()) {
        if (rec.video.srcObject) rec.video.srcObject = null;
      }
      cameraCards.clear();
      liveView.replaceChildren(node("p", "Không có sinh viên phù hợp bộ lọc hiện tại.", "notice"));
    } else {
      // Remove any non-card placeholder nodes inside #live-view without touching existing cards.
      for (const child of [...liveView.children]) {
        if (!child.classList.contains("camera-card")) child.remove();
      }
      const nextKeys = new Set();
      for (const item of data.items) {
        const key = item.attemptId ? "a-" + item.attemptId : "s-" + item.studentId;
        nextKeys.add(key);
      }
      for (const [key, rec] of cameraCards.entries()) {
        if (!nextKeys.has(key)) {
          if (rec.video.srcObject) rec.video.srcObject = null;
          rec.el.remove();
          cameraCards.delete(key);
        }
      }
      data.items.forEach((item, index) => {
        const key = item.attemptId ? "a-" + item.attemptId : "s-" + item.studentId;
        let rec = cameraCards.get(key);
        if (!rec) {
          rec = createCameraCard(key);
          cameraCards.set(key, rec);
        }
        updateCameraCard(rec, item);
        const currentAtPos = liveView.children[index];
        if (currentAtPos !== rec.el) {
          liveView.insertBefore(rec.el, currentAtPos || null);
          if (rec.video.srcObject && rec.video.paused) {
            rec.video.play().catch(() => {});
          }
        }
      });
    }

    if (cameraPager) {
      const turn = delta => {
        closeSpotlight();
        window.liveCamera?.stopAll("page-change");
        pages.camera += delta;
        load("camera", {silent: false, abortExisting: true});
      };
      cameraPager.replaceChildren(
        button("Trang trước", () => turn(-1), data.page <= 1),
        node("span", "Trang " + data.page + " · " + data.items.length + " sinh viên"),
        button("Trang sau", () => turn(1), !data.hasMore)
      );
    }

    syncSpotlightUi();
  }

  /* ---------- Enlarge / Spotlight Modal (Shares Existing MediaStream, 0 New Peers) ---------- */

  function syncSpotlightUi() {
    if (!spotlightAttemptId || !spotlightDialog?.open) return;
    const item = cameraItemsByAttempt.get(spotlightAttemptId);
    const session = window.liveCamera?.getSession(spotlightAttemptId);
    if (!item) {
      closeSpotlight();
      return;
    }
    const view = computeViewerState(item);
    spotlightTitle.textContent = item.fullName + (item.studentCode ? " · " + item.studentCode : "");
    const faceCount = Number(item.faceEventCount) || 0;
    spotlightMeta.textContent = (states[item.attemptStatus] ?? item.attemptStatus)
      + " · " + (webcamLabels[item.webcamState] || webcamLabels.UNKNOWN)
      + " · " + faceCount + " bất thường AI";
    spotlightState.textContent = view.badge;
    spotlightState.className = "camera-viewer-badge is-" + view.state;

    if (session?.state === "watching" && session.stream) {
      if (spotlightVideo.srcObject !== session.stream) {
        spotlightVideo.srcObject = session.stream;
        spotlightVideo.play().catch(() => {});
      }
      spotlightPlaceholder.hidden = true;
    } else {
      spotlightVideo.srcObject = null;
      spotlightPlaceholder.textContent = view.overlay || "Luồng camera đã kết thúc.";
      spotlightPlaceholder.hidden = false;
    }
  }

  function openSpotlight(attemptId) {
    const id = Number(attemptId);
    const session = window.liveCamera?.getSession(id);
    if (!session || session.state !== "watching" || !session.stream || !spotlightDialog) return;
    spotlightAttemptId = id;
    spotlightVideo.srcObject = session.stream;
    spotlightVideo.play().catch(() => {});
    spotlightPlaceholder.hidden = true;
    if (!spotlightDialog.open) spotlightDialog.showModal();
    syncSpotlightUi();
  }

  function closeSpotlight() {
    spotlightAttemptId = 0;
    if (spotlightVideo) spotlightVideo.srcObject = null;
    if (spotlightDialog?.open) spotlightDialog.close();
  }

  if (spotlightDialog) {
    spotlightCloseBtn?.addEventListener("click", closeSpotlight);
    spotlightStopBtn?.addEventListener("click", () => {
      const id = spotlightAttemptId;
      closeSpotlight();
      if (id) window.liveCamera?.stop(id, "user-stop");
    });
    spotlightDialog.addEventListener("close", () => {
      spotlightAttemptId = 0;
      if (spotlightVideo) spotlightVideo.srcObject = null;
    });
    spotlightDialog.addEventListener("click", event => {
      if (event.target === spotlightDialog) closeSpotlight();
    });
  }

  window.liveCamera?.onChange(() => {
    updateCameraCountersUi();
    refreshVisibleCameraCardStates();
  });

  /* ---------- Tab Navigation ---------- */

  function setTab(nextTab) {
    if (nextTab !== "overview" && nextTab !== "camera") return;
    if (activeTab === nextTab) return;
    const prevTab = activeTab;
    activeTab = nextTab;

    const isCamera = activeTab === "camera";
    tabBtnOverview.classList.toggle("is-active", !isCamera);
    tabBtnOverview.setAttribute("aria-selected", String(!isCamera));
    tabOverview.hidden = isCamera;

    tabBtnCamera.classList.toggle("is-active", isCamera);
    tabBtnCamera.setAttribute("aria-selected", String(isCamera));
    tabCamera.hidden = !isCamera;

    if (prevTab === "camera" && !isCamera) {
      closeSpotlight();
      window.liveCamera?.stopAll("leave-tab");
    }

    updateCameraCountersUi();
    if (!activeExamId || authStopped || pageClosing) {
      updateStatusUi();
      return;
    }

    for (const k of activePanels()) {
      const st = panelState[k];
      if ((!st.synced || st.stale || st.dirty) && !st.inFlight) {
        st.dirty = false;
        st.urgent = false;
        load(k, {silent: st.hasContent, abortExisting: false});
      }
    }
    updateStatusUi();
  }

  tabBtnOverview?.addEventListener("click", () => setTab("overview"));
  tabBtnCamera?.addEventListener("click", () => setTab("camera"));

  /* ---------- REST Snapshot Loader ---------- */

  async function load(key, options = {}) {
    const {silent = false, abortExisting = true} = options;
    if (!activeExamId || authStopped || pageClosing) return;
    const st = panelState[key];
    if (st.inFlight && !abortExisting) {
      st.dirty = true;
      return;
    }
    st.controller?.abort();
    const controller = new AbortController();
    st.controller = controller;
    st.inFlight = true;
    const mySelectionGen = selectionGen;
    const myExamId = activeExamId;
    const myReqGen = ++st.reqGen;
    const root = panelRoot(key);

    if (!silent) {
      if (key === "summary") updatedEl.textContent = "";
      if (key === "camera") {
        if (!st.hasContent) liveView.replaceChildren(node("p", "Đang tải danh sách camera…", "notice"));
        liveView.setAttribute("aria-busy", "true");
      } else {
        root.replaceChildren(node("p", "Đang tải…"));
        root.setAttribute("aria-busy", "true");
      }
    }

    const endpointKey = key === "camera" ? "participants" : key;
    const params = new URLSearchParams({examId: String(myExamId)});
    if (key === "camera") {
      for (const [k, v] of new FormData(cameraFilters)) if (v) params.set(k, v);
      params.set("page", String(pages.camera));
    } else if (key !== "summary") {
      for (const [k, v] of new FormData(filters)) if (v) params.set(k, v);
      params.set("page", String(pages[key]));
    }

    let stepBackPage = false;
    try {
      const response = await fetch(base + "dashboard/" + endpointKey + "?" + params, {signal: controller.signal, cache: "no-store"});
      if (controller.signal.aborted || mySelectionGen !== selectionGen || myReqGen !== st.reqGen) return;
      if (response.redirected && new URL(response.url).pathname.endsWith("/login")) {
        stopRealtime("EXPIRED", "Phiên đăng nhập đã hết hạn.", response.url);
        return;
      }
      if (!response.ok) {
        if (response.status === 401) {
          stopRealtime("EXPIRED", "Phiên đăng nhập đã hết hạn.");
          return;
        }
        const msg = ({
          400: "Bộ lọc không hợp lệ.",
          403: "Bạn không có quyền xem.",
          404: "Không tìm thấy đề trong phạm vi giảng dạy.",
          500: "Máy chủ gặp lỗi.",
          503: "Dịch vụ tạm thời chưa sẵn sàng."
        })[response.status] ?? "Yêu cầu thất bại.";
        throw Error(msg);
      }
      if (!response.headers.get("Content-Type")?.includes("application/json")) {
        throw Error("Máy chủ trả về dữ liệu không hợp lệ.");
      }
      const data = await response.json();
      if (controller.signal.aborted || mySelectionGen !== selectionGen || myReqGen !== st.reqGen) return;

      if (key !== "summary" && Array.isArray(data.items) && data.items.length === 0 && data.page > 1 && pages[key] === data.page) {
        pages[key] = data.page - 1;
        stepBackPage = true;
        return;
      }

      if (key === "camera") {
        renderCameraPanel(data);
      } else {
        const openDetails = new Set();
        let prevScrollLeft = 0;
        if (key === "participants") {
          root.querySelectorAll("details[open][data-attempt-id]").forEach(d => openDetails.add(d.dataset.attemptId));
        }
        const prevScrollEl = root.querySelector(".scroll");
        if (prevScrollEl) prevScrollLeft = prevScrollEl.scrollLeft;

        const fragment = document.createDocumentFragment();
        if (key === "summary") summary(data, fragment);
        else list(key, data, fragment, openDetails);
        root.replaceChildren(fragment);

        if (prevScrollLeft > 0) {
          const nextScrollEl = root.querySelector(".scroll");
          if (nextScrollEl) nextScrollEl.scrollLeft = prevScrollLeft;
        }
      }

      st.synced = true;
      st.stale = false;
      st.hasContent = true;
      st.error = null;
    } catch (err) {
      if (controller.signal.aborted || mySelectionGen !== selectionGen || myReqGen !== st.reqGen) return;
      const message = err instanceof TypeError
        ? "Không thể kết nối tới máy chủ."
        : err instanceof SyntaxError
          ? "Phản hồi JSON không hợp lệ."
          : err.message;
      st.error = message;
      if (silent && st.hasContent) {
        st.stale = true;
      } else if (key === "camera") {
        clearCameraGridDom();
        liveView.replaceChildren(node("p", message, "notice"), button("Thử lại", () => load("camera", {silent: false, abortExisting: true})));
      } else {
        root.replaceChildren(node("p", message, "notice"), button("Thử lại", () => load(key, {silent: false, abortExisting: true})));
      }
    } finally {
      if (mySelectionGen === selectionGen && myReqGen === st.reqGen) {
        st.inFlight = false;
        if (!silent) root.setAttribute("aria-busy", "false");
        updateStatusUi();
        if (stepBackPage && !authStopped && !pageClosing) {
          load(key, {silent: st.hasContent, abortExisting: true});
        } else if (st.dirty && !authStopped && !pageClosing) {
          scheduleRefresh([key], st.urgent);
        }
      }
    }
  }

  function syncActivePanels(options = {}) {
    const {silent = false, abortExisting = true} = options;
    if (!activeExamId || authStopped || pageClosing) return;
    initialRestStartedGen = selectionGen;
    clearFlushTimer();
    const current = activePanels();
    for (const k of allPanels) {
      if (!current.includes(k) && panelState[k].hasContent) {
        panelState[k].stale = true;
      }
    }
    for (const k of current) {
      panelState[k].dirty = false;
      panelState[k].urgent = false;
      load(k, {silent, abortExisting});
    }
  }

  function ensureInitialRestLoaded() {
    if (!activeExamId || authStopped || pageClosing) return;
    if (initialRestStartedGen !== selectionGen) {
      syncActivePanels({silent: false, abortExisting: true});
    }
  }

  function selectExam() {
    selectionGen += 1;
    clearFlushTimer();
    clearInitialFallback();
    clearReconnectTimer();
    closeSpotlight();
    window.liveCamera?.stopAll("change-exam");
    clearCameraGridDom();

    for (const k of allPanels) {
      panelState[k].controller?.abort();
      panelState[k].controller = null;
      panelState[k].inFlight = false;
      panelState[k].dirty = false;
      panelState[k].urgent = false;
      panelState[k].synced = false;
      panelState[k].stale = false;
      panelState[k].hasContent = false;
      panelState[k].error = null;
    }
    pages.events = pages.participants = pages.camera = 1;
    activeExamId = exam.value ? Number(exam.value) : 0;
    examLiveEnabled = exam.selectedOptions[0]?.dataset.live === "true";
    readyCameraCount = 0;
    updateCameraCountersUi();

    const active = activeExamId > 0;
    byId("choose-help").hidden = active;
    byId("reports").hidden = !active;
    byId("refresh").disabled = !active;
    updatedEl.textContent = "";
    lastSyncUtc = "";

    const url = new URL(location.href);
    if (active) url.searchParams.set("examId", String(activeExamId));
    else url.searchParams.delete("examId");
    history.replaceState(null, "", url);

    if (!active) {
      if (subscribedExamId > 0) sendUnsubscribe(subscribedExamId);
      teardownSocket(1000, "No exam selected");
      wsState = "IDLE";
      updateStatusUi();
      return;
    }

    if (authStopped) {
      updateStatusUi();
      return;
    }

    for (const k of activePanels()) {
      const root = panelRoot(k);
      root.replaceChildren(node("p", "Đang tải…", k === "camera" ? "notice" : undefined));
      root.setAttribute("aria-busy", "true");
    }

    const fallbackGen = selectionGen;
    initialFallbackTimer = setTimeout(() => {
      initialFallbackTimer = null;
      if (fallbackGen === selectionGen) ensureInitialRestLoaded();
    }, INITIAL_FALLBACK_MS);

    if (ws && ws.readyState === WebSocket.OPEN && wsConnected) {
      sendSubscribe(activeExamId);
    } else {
      reconnectAttempt = 0;
      unavailFailures = 0;
      connectSocket();
    }
    updateStatusUi();
  }

  function filterLists() {
    pages.events = pages.participants = 1;
    load("participants", {silent: false, abortExisting: true});
    load("events", {silent: false, abortExisting: true});
  }

  function filterCameras(resetPage = true) {
    if (resetPage) pages.camera = 1;
    load("camera", {silent: panelState.camera.hasContent, abortExisting: true});
  }

  let typing;
  filters.addEventListener("submit", e => { e.preventDefault(); clearTimeout(typing); filterLists(); });
  filters.addEventListener("change", () => { clearTimeout(typing); filterLists(); });
  filters.elements.q.addEventListener("input", () => { clearTimeout(typing); typing = setTimeout(filterLists, 300); });

  let camTyping;
  cameraFilters?.addEventListener("submit", e => { e.preventDefault(); clearTimeout(camTyping); filterCameras(true); });
  cameraFilters?.addEventListener("change", event => {
    clearTimeout(camTyping);
    if (event.target?.name === "pageSize") {
      closeSpotlight();
      window.liveCamera?.stopAll("page-change");
    }
    filterCameras(true);
  });
  cameraFilters?.elements.q.addEventListener("input", () => {
    clearTimeout(camTyping);
    camTyping = setTimeout(() => filterCameras(true), 300);
  });
  cameraResetBtn?.addEventListener("click", () => {
    clearTimeout(camTyping);
    cameraFilters.reset();
    filterCameras(true);
  });
  cameraStopAllBtn?.addEventListener("click", () => {
    closeSpotlight();
    window.liveCamera?.stopAll("user-stop-all");
  });

  exam.addEventListener("change", () => { clearTimeout(typing); clearTimeout(camTyping); selectExam(); });

  byId("refresh").addEventListener("click", () => {
    if (!activeExamId || authStopped) return;
    syncActivePanels({silent: false, abortExisting: true});
    if (!wsConnected && (wsState === "UNAVAILABLE" || wsState === "RECONNECTING" || wsState === "IDLE")) {
      reconnectAttempt = 0;
      unavailFailures = 0;
      connectSocket();
    }
  });

  window.addEventListener("offline", () => {
    if (!activeExamId || authStopped || pageClosing) return;
    clearReconnectTimer();
    teardownSocket();
    wsState = "RECONNECTING";
    markAllStale();
  });

  window.addEventListener("online", () => {
    if (!activeExamId || authStopped || pageClosing) return;
    reconnectAttempt = 0;
    unavailFailures = 0;
    clearReconnectTimer();
    const watched = activePanels();
    if (!ws || ws.readyState !== WebSocket.OPEN || !wsConnected) {
      connectSocket();
    } else {
      sendPing();
      syncActivePanels({silent: watched.every(k => panelState[k].hasContent), abortExisting: true});
    }
  });

  document.addEventListener("visibilitychange", () => {
    if (document.visibilityState === "hidden") {
      hiddenSince = Date.now();
      return;
    }
    if (!activeExamId || authStopped || pageClosing) return;
    const hiddenMs = hiddenSince > 0 ? Date.now() - hiddenSince : 0;
    hiddenSince = 0;
    const watched = activePanels();
    if (!ws || ws.readyState !== WebSocket.OPEN || !wsConnected || subscribedExamId !== activeExamId) {
      reconnectAttempt = 0;
      unavailFailures = 0;
      connectSocket();
    } else {
      if (performance.now() - lastPingAt >= MIN_VISIBILITY_PING_GAP_MS) {
        sendPing();
      }
      if (hiddenMs >= SLEEP_RESYNC_MS) {
        syncActivePanels({silent: watched.every(k => panelState[k].hasContent), abortExisting: false});
      }
    }
  });

  window.addEventListener("pagehide", () => {
    pageClosing = true;
    clearFlushTimer();
    clearInitialFallback();
    clearReconnectTimer();
    closeSpotlight();
    window.liveCamera?.stopAll("pagehide");
    for (const k of allPanels) panelState[k].controller?.abort();
    teardownSocket(1000, "Page closed");
  });

  window.addEventListener("pageshow", event => {
    if (!event.persisted) return;
    pageClosing = false;
    if (activeExamId > 0 && !authStopped) {
      reconnectAttempt = 0;
      unavailFailures = 0;
      connectSocket();
    }
  });

  selectExam();
})();
