(() => {
  "use strict";
  const byId = id => document.getElementById(id);
  const monitor = byId("monitor");
  const base = monitor.dataset.base;
  const wsPath = monitor.dataset.ws || (base.replace(/\/teacher\/proctoring\/$/, "") + "/ws/teacher/proctoring/dashboard");
  const exam = byId("exam-choice"), filters = byId("filters");
  const rtStatusEl = byId("rt-status"), rtStaleEl = byId("rt-stale"), updatedEl = byId("updated");
  const panels = ["summary", "participants", "events"];
  const pages = {participants: 1, events: 1};

  const states = {NOT_STARTED:"Chưa bắt đầu", IN_PROGRESS:"Đang làm bài", SUBMITTED:"Đã nộp", AUTO_SUBMITTED:"Nộp khi hết giờ", FORCED_SUBMITTED:"Buộc kết thúc", CANCELLED:"Đã hủy", INVALIDATED:"Vô hiệu"};
  const connections = {CONNECTED:"Đang kết nối", DISCONNECTED:"Heartbeat quá hạn / mất kết nối", UNKNOWN:"Chưa xác định", NOT_APPLICABLE:"Không áp dụng"};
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

  const panelState = Object.fromEntries(panels.map(k => [k, {
    inFlight: false, controller: null, reqGen: 0, dirty: false, urgent: false,
    synced: false, stale: false, hasContent: false, error: null
  }]));

  let activeExamId = 0;
  let selectionGen = 0;
  let initialRestStartedGen = 0;

  let ws = null;
  let wsState = "IDLE"; // IDLE, CONNECTING, CONNECTED, SUBSCRIBING, SUBSCRIBED, RECONNECTING, UNAVAILABLE, EXPIRED, FORBIDDEN
  let wsConnected = false;
  let everConnected = false;
  let subscribedExamId = 0;
  let pendingSubscribe = null;
  let reqSeq = 0;
  let reconnectAttempt = 0;
  let unavailFailures = 0;
  let authStopped = null; // null | "EXPIRED" | "FORBIDDEN"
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

  const fillSelect = (name, labels) => {
    const select = filters.elements[name];
    select.add(new Option("Tất cả", ""));
    Object.entries(labels).forEach(([value, label]) => select.add(new Option(label, value)));
  };
  fillSelect("status", states);
  fillSelect("connection", connections);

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
  function badge(value, labels) {
    const colors = {IN_PROGRESS:"blue", CONNECTED:"green", SUBMITTED:"green", AUTO_SUBMITTED:"green", FORCED_SUBMITTED:"red", DISCONNECTED:"red", INVALIDATED:"purple"};
    return node("span", labels[value] ?? value, "badge badge-" + (colors[value] ?? "neutral"));
  }
  const utc = v => v ? String(v).replace("T", " ").replace(/Z$/, "") + " UTC" : "—";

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

  function updateStatusUi() {
    if (!activeExamId && !authStopped) {
      rtStatusEl.hidden = true;
      rtStaleEl.hidden = true;
      return;
    }
    rtStatusEl.hidden = false;
    const allSynced = panels.every(k => panelState[k].synced);
    const anyError = panels.some(k => panelState[k].error !== null);
    const anyStale = panels.some(k => panelState[k].stale);
    const anyContent = panels.some(k => panelState[k].hasContent);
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
    for (const k of panels) {
      if (panelState[k].hasContent) panelState[k].stale = true;
    }
    updateStatusUi();
  }

  function clearMonitoringPanels(message) {
    clearFlushTimer();
    for (const k of panels) {
      panelState[k].controller?.abort();
      panelState[k].controller = null;
      panelState[k].inFlight = false;
      panelState[k].dirty = false;
      panelState[k].urgent = false;
      panelState[k].synced = false;
      panelState[k].stale = false;
      panelState[k].hasContent = false;
      panelState[k].error = message || null;
      const root = byId(k);
      if (root) {
        root.setAttribute("aria-busy", "false");
        if (message) root.replaceChildren(node("p", message, "notice"));
        else root.replaceChildren();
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
    if (pongTimer !== null) return; // already waiting for pong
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
      // Per 7F.3A contract: wait for CONNECTED message from server before subscribing.
    });

    sock.addEventListener("message", event => {
      if (sock !== ws) return;
      if (typeof event.data !== "string") return;
      handleWsMessage(event.data);
    });

    sock.addEventListener("error", () => {
      if (sock !== ws) return;
      // onclose will always follow and coordinate reconnect/fallback.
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
      // 200, 5xx, or non-JSON 404 during webapp reload: session is still alive -> reconnect.
      scheduleReconnect();
    } catch (_) {
      // Network error (Tomcat restarting / offline): stay in reconnect backoff.
      if (gen === selectionGen && !pageClosing && !authStopped) scheduleReconnect();
    }
  }

  function handleSocketLoss(code, wasConnectedBefore) {
    markAllStale();
    // Ensure REST fallback loads if WS failed before initial sync.
    ensureInitialRestLoaded();
    if (!activeExamId || pageClosing || authStopped) return;

    if (code === 1008) {
      // 1008 may be auth/role/ownership revocation OR Tomcat webapp reload / rate limit.
      wsState = "RECONNECTING";
      updateStatusUi();
      probeAuthOnPolicyClose(selectionGen);
      return;
    }
    if (code === 1013) {
      // Server overflow / slow client: reconnect and resync cleanly.
      scheduleReconnect();
      return;
    }
    if (!wasConnectedBefore && !everConnected) {
      unavailFailures += 1;
      const restHealthy = panels.every(k => panelState[k].synced && !panelState[k].error);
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
      return; // Ignore malformed JSON safely.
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
          // User already switched to another exam while this ACK was in flight.
          subscribedExamId = msg.examId;
          if (activeExamId > 0) sendSubscribe(activeExamId);
          else sendUnsubscribe(msg.examId);
          return;
        }
        subscribedExamId = msg.examId;
        wsState = "SUBSCRIBED";
        reconnectAttempt = 0;
        clearInitialFallback();
        // Always perform a full REST resync after SUBSCRIBED (initial, switch, or reconnect).
        const silent = panels.every(k => panelState[k].hasContent);
        syncAllPanels({silent, fromSubscription: true});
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
            // 7F.3A keeps previous subscription on server if new subscribe fails -> unsubscribe old exam.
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
    // Validate required business hint fields per 7F.3B contract.
    if (typeof msg.eventId !== "string" || msg.eventId.length === 0 || msg.eventId.length > 64) return;
    if (!Number.isSafeInteger(msg.examId) || msg.examId < 1) return;
    if (msg.attemptId !== null && (!Number.isSafeInteger(msg.attemptId) || msg.attemptId < 1)) return;
    if (typeof msg.serverTimeUtc !== "string" || msg.serverTimeUtc.length === 0) return;

    // Enforce active subscription scope strictly.
    if (msg.examId !== activeExamId || msg.examId !== subscribedExamId) return;

    // Deduplicate by eventId with bounded memory.
    if (!rememberEventId(msg.eventId)) return;

    const resolver = Object.prototype.hasOwnProperty.call(HINT_TARGETS, msg.type)
      ? HINT_TARGETS[msg.type]
      : null;
    // If unknown hint type with valid schema & examId, fallback to syncing all panels safely.
    const targets = resolver ? resolver() : panels;
    const urgent = URGENT_HINTS.has(msg.type);
    scheduleRefresh(targets, urgent);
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
    const anyUrgent = panels.some(k => panelState[k].dirty && panelState[k].urgent);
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
    for (const key of panels) {
      const st = panelState[key];
      if (!st.dirty) continue;
      if (st.inFlight) continue; // Keep dirty=true; load()'s finally block will re-schedule after completion.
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
    if (isPublic) {
      root.append(node("p", "Đề công khai: số sinh viên đủ điều kiện được xác định tại thời điểm truy vấn."));
    }
    lastSyncUtc = data.generatedAtUtc;
    updatedEl.textContent = "Tổng quan cập nhật lúc " + utc(data.generatedAtUtc);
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
    const webcamStates={OFF:"Không áp dụng",NOT_STARTED:"Chưa bật",UNKNOWN:"Chưa xác định",
      CAMERA_READY:"Đã báo camera sẵn sàng",CAMERA_INTERRUPTED:"Camera gián đoạn",AI_UNAVAILABLE:"AI không khả dụng"};
    conn.append(node("small","Webcam · "+(webcamStates[p.webcamState] || webcamStates.UNKNOWN)));
    if(p.webcamReportedAt)conn.append(node("small","Báo cáo lúc "+utc(p.webcamReportedAt)));
    if(p.faceEventCount)conn.append(node("small",p.faceEventCount+" tín hiệu AI · "+utc(p.latestFaceAt)));
    if (p.lastHeartbeatAt && p.connectionStatus !== "NOT_APPLICABLE") {
      conn.append(node("small", utc(p.lastHeartbeatAt)));
    }
    const actions = node("div");
    actions.append(review(p.attemptId));
    if (p.attemptStatus === "IN_PROGRESS" && exam.selectedOptions[0]?.dataset.live === "true") {
      const watch = document.createElement("button");
      watch.type = "button"; watch.textContent = "Xem camera";
      watch.onclick = () => window.dispatchEvent(new CustomEvent("live:watch", {detail:{attempt:p.attemptId, exam:exam.value, name:p.fullName}}));
      actions.append(watch);
    }
    if (p.attemptStatus === "FORCED_SUBMITTED") {
      const more = node("details");
      more.dataset.attemptId = String(p.attemptId);
      if (openDetails.has(String(p.attemptId))) more.open = true;
      more.append(node("summary", "Chi tiết điểm"),
        node("p", "Điểm gốc: " + (p.rawScore ?? "—") + " · Điểm trừ: " + (p.penaltyScore ?? "—") + " · Điểm cuối: " + (p.finalScore ?? "—")),
        node("p", (p.forcedSubmissionReason ?? "—") + " · " + utc(p.forcedSubmittedAt)));
      actions.append(more);
    } else if ((p.attemptStatus === "SUBMITTED" || p.attemptStatus === "AUTO_SUBMITTED") && p.finalScore != null) {
      const more = node("details");
      more.dataset.attemptId = String(p.attemptId);
      if (openDetails.has(String(p.attemptId))) more.open = true;
      more.append(node("summary", "Chi tiết điểm"),
        node("p", "Điểm gốc: " + (p.rawScore ?? "—") + " · Điểm trừ: " + (p.penaltyScore ?? "—") + " · Điểm cuối: " + (p.finalScore ?? "—")));
      actions.append(more);
    }
    return [student, "Lượt " + p.attemptNumber, badge(p.attemptStatus, states), utc(p.startedAt), progress, warning, conn, p.concurrentSessionDetected ? p.activeSessionCount + " · Nhiều phiên" : p.activeSessionCount, actions];
  }

  function eventRow(e) {
    const warning = e.warningId ? "#" + e.warningId + (e.triggeredForcedSubmission ? " · Kích hoạt buộc nộp" : "") : "—";
    return [utc(e.serverAcceptedAt), e.studentName, "#" + e.attemptId, e.eventType, e.source ?? "—", e.severity, warning, e.reviewStatus ?? "Chưa xem xét", review(e.attemptId, e.eventId)];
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
    const root = byId(key);

    if (!silent) {
      if (key === "summary") updatedEl.textContent = "";
      root.replaceChildren(node("p", "Đang tải…"));
      root.setAttribute("aria-busy", "true");
    }

    const params = new URLSearchParams({examId: String(myExamId)});
    if (key !== "summary") {
      for (const [k, v] of new FormData(filters)) if (v) params.set(k, v);
      params.set("page", String(pages[key]));
    }

    let stepBackPage = false;
    try {
      const response = await fetch(base + "dashboard/" + key + "?" + params, {signal: controller.signal, cache: "no-store"});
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

      // If current page became empty due to live changes, step back to nearest valid page.
      if (key !== "summary" && Array.isArray(data.items) && data.items.length === 0 && data.page > 1 && pages[key] === data.page) {
        pages[key] = data.page - 1;
        stepBackPage = true;
        return;
      }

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

  function syncAllPanels(options = {}) {
    const {silent = false, abortExisting = true} = options;
    if (!activeExamId || authStopped || pageClosing) return;
    initialRestStartedGen = selectionGen;
    clearFlushTimer();
    for (const k of panels) {
      panelState[k].dirty = false;
      panelState[k].urgent = false;
      load(k, {silent, abortExisting});
    }
  }

  function ensureInitialRestLoaded() {
    if (!activeExamId || authStopped || pageClosing) return;
    if (initialRestStartedGen !== selectionGen) {
      syncAllPanels({silent: false, abortExisting: true});
    }
  }

  function selectExam() {
    selectionGen += 1;
    clearFlushTimer();
    clearInitialFallback();
    clearReconnectTimer();
    for (const k of panels) {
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
    pages.events = pages.participants = 1;
    activeExamId = exam.value ? Number(exam.value) : 0;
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

    // Show initial loading state cleanly while waiting for WS SUBSCRIBED -> REST sync.
    for (const k of panels) {
      const root = byId(k);
      root.replaceChildren(node("p", "Đang tải…"));
      root.setAttribute("aria-busy", "true");
    }

    // Fallback so REST still loads if WebSocket is unavailable or slow to handshake.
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

  let typing;
  filters.addEventListener("submit", e => { e.preventDefault(); clearTimeout(typing); filterLists(); });
  filters.addEventListener("change", () => { clearTimeout(typing); filterLists(); });
  filters.elements.q.addEventListener("input", () => { clearTimeout(typing); typing = setTimeout(filterLists, 300); });
  exam.addEventListener("change", () => { clearTimeout(typing); selectExam(); });

  byId("refresh").addEventListener("click", () => {
    if (!activeExamId || authStopped) return;
    syncAllPanels({silent: false, abortExisting: true});
    if (!wsConnected && (wsState === "UNAVAILABLE" || wsState === "RECONNECTING" || wsState === "IDLE")) {
      reconnectAttempt = 0;
      unavailFailures = 0;
      connectSocket();
    }
  });

  // Register browser lifecycle listeners ONCE.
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
    if (!ws || ws.readyState !== WebSocket.OPEN || !wsConnected) {
      connectSocket();
    } else {
      sendPing();
      syncAllPanels({silent: panels.every(k => panelState[k].hasContent), abortExisting: true});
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
    if (!ws || ws.readyState !== WebSocket.OPEN || !wsConnected || subscribedExamId !== activeExamId) {
      reconnectAttempt = 0;
      unavailFailures = 0;
      connectSocket();
    } else {
      if (performance.now() - lastPingAt >= MIN_VISIBILITY_PING_GAP_MS) {
        sendPing();
      }
      if (hiddenMs >= SLEEP_RESYNC_MS) {
        syncAllPanels({silent: panels.every(k => panelState[k].hasContent), abortExisting: false});
      }
    }
  });

  window.addEventListener("pagehide", () => {
    pageClosing = true;
    clearFlushTimer();
    clearInitialFallback();
    clearReconnectTimer();
    for (const k of panels) panelState[k].controller?.abort();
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
