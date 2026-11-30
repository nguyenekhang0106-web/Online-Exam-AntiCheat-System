import com.sun.tools.attach.VirtualMachine;
import java.io.*;
import java.lang.management.*;
import java.net.*;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.regex.*;
import javax.management.*;
import javax.management.remote.*;
import vn.edu.onlineexam.util.ConnectionFactory;
import vn.edu.onlineexam.util.PasswordHasher;

/**
 * 7F.4 Performance, SQL EXPLAIN, Heartbeat Timeout Lag & Security Validation Runner.
 * Runs exclusively against an isolated scratch MySQL + Tomcat deployment.
 */
public final class Verify7F4 {
    static URI base;
    static String origin;
    static String wsUrl;
    static String password;
    static long tomcatPid;
    static Path logDir;
    static ConnectionFactory dbFactory;
    static MBeanServerConnection jmx;

    static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError("7F.4 CHECK FAILED: " + msg);
    }

    // ── Loopback Multi-IP Real HTTP Client ──
    static boolean jpegLoad(){return "7d4-webcam".equals(System.getenv("PERF_LABEL"));}
    static boolean webcamLoad(){return jpegLoad() || "7d4-events".equals(System.getenv("PERF_LABEL"));}
    static byte[] fixtureJpeg() throws Exception{
        var out=new java.io.ByteArrayOutputStream();
        var image=new java.awt.image.BufferedImage(320,240,java.awt.image.BufferedImage.TYPE_INT_RGB);
        var random=new Random(704);
        for(int y=0;y<240;y++)for(int x=0;x<320;x++)image.setRGB(x,y,random.nextInt());
        javax.imageio.ImageIO.write(image,"jpeg",out);
        return out.toByteArray();
    }
    static final class Client {
        final String email;
        final int ipOctet;
        final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        final HttpClient http;
        String csrf;

        Client(String email, int ipOctet) throws Exception {
            this.email = email;
            this.ipOctet = ipOctet;
            this.http = HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .cookieHandler(cookies)
                    .localAddress(InetAddress.getByName("127.0.0." + ipOctet))
                    .connectTimeout(Duration.ofSeconds(15))
                    .build();
        }

        HttpResponse<String> get(String path) throws Exception {
            var req = HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(30)).GET().build();
            return http.send(req, HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> post(String path, String form, String accept) throws Exception {
            var b = HttpRequest.newBuilder(base.resolve(path))
                    .timeout(Duration.ofSeconds(30))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form));
            if (accept != null) b.header("Accept", accept);
            return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        }

        String sessionCookie() {
            return cookies.getCookieStore().getCookies().stream()
                    .filter(c -> c.getName().equals("JSESSIONID"))
                    .map(HttpCookie::getValue).findFirst().orElse("");
        }

        void login(String accountPath) throws Exception {
            var page = get("login");
            String loginCsrf = extractCsrf(page.body());
            String body = "csrf=" + enc(loginCsrf) + "&email=" + enc(email) + "&password=" + enc(password);
            var res = post("login", body, null);
            check(res.statusCode() == 302, "Login failed for " + email + " HTTP " + res.statusCode());
            this.csrf = extractCsrf(get(accountPath).body());
        }
    }

    static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    static final Pattern CSRF_PAT = Pattern.compile("name=\"csrf\" value=\"([^\"]+)\"");
    static String extractCsrf(String html) {
        var m = CSRF_PAT.matcher(html);
        check(m.find(), "Missing CSRF token in HTML");
        return m.group(1);
    }

    // ── Metrics Collector ──
    static final class Metrics {
        final ConcurrentHashMap<String, ConcurrentLinkedQueue<Long>> samplesMs = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Integer, AtomicLong> statusCounts = new ConcurrentHashMap<>();
        final AtomicLong netErrors = new AtomicLong();
        final AtomicLong totalRequests = new AtomicLong();

        void record(String op, long ms, int status) {
            totalRequests.incrementAndGet();
            samplesMs.computeIfAbsent(op, k -> new ConcurrentLinkedQueue<>()).add(ms);
            statusCounts.computeIfAbsent(status, k -> new AtomicLong()).incrementAndGet();
        }

        void recordLatencyOnly(String op, long ms) {
            samplesMs.computeIfAbsent(op, k -> new ConcurrentLinkedQueue<>()).add(ms);
        }

        void recordNetError(String op) {
            totalRequests.incrementAndGet();
            netErrors.incrementAndGet();
            statusCounts.computeIfAbsent(-1, k -> new AtomicLong()).incrementAndGet();
        }

        long count5xx() {
            return statusCounts.entrySet().stream()
                    .filter(e -> e.getKey() >= 500)
                    .mapToLong(e -> e.getValue().get()).sum();
        }

        long count429() {
            return statusCounts.getOrDefault(429, new AtomicLong()).get();
        }

        static String summaryLine(String name, Collection<Long> vals) {
            if (vals == null || vals.isEmpty()) return String.format("  %-22s n=0", name);
            long[] arr = vals.stream().mapToLong(Long::longValue).sorted().toArray();
            long p50 = arr[Math.min(arr.length - 1, (int) Math.ceil(0.50 * arr.length) - 1)];
            long p95 = arr[Math.min(arr.length - 1, (int) Math.ceil(0.95 * arr.length) - 1)];
            long p99 = arr[Math.min(arr.length - 1, (int) Math.ceil(0.99 * arr.length) - 1)];
            long max = arr[arr.length - 1];
            return String.format("  %-22s n=%-5d p50=%-4dms p95=%-4dms p99=%-4dms max=%-4dms",
                    name, arr.length, p50, p95, p99, max);
        }

        void print(String tier, double elapsedSec) {
            long total = totalRequests.get();
            long err5xx = count5xx();
            long errNet = netErrors.get();
            long err429 = count429();
            double rps = elapsedSec > 0 ? total / elapsedSec : 0;
            System.out.printf("TIER_SUMMARY [%s] duration=%.2fs totalReq=%d throughput=%.1f req/s statuses=%s netErr=%d 5xx=%d 429=%d%n",
                    tier, elapsedSec, total, rps, statusCounts, errNet, err5xx, err429);
            for (String op : List.of("start", "take", "save", "heartbeat", "events", "face_event", "jpeg_upload", "claim", "submit",
                    "dash_summary", "dash_participants", "dash_events", "ws_delivery", "dash_e2e")) {
                if (samplesMs.containsKey(op)) System.out.println(summaryLine(op, samplesMs.get(op)));
            }
        }
    }

    // ── Resource Telemetry (Tomcat JMX + MySQL Global Status) ──
    record ResourceSnap(long heapUsedMb, long heapMaxMb, long gcCount, long gcTimeMs,
                        int threads, int peakThreads, long cpuTimeMs, long rssMb,
                        long mysqlThreadsConnected, long mysqlMaxUsed, long mysqlConnections,
                        long mysqlAborted, long mysqlLockWaits) {}

    static ResourceSnap snapshot(Connection c) throws Exception {
        var mem = ManagementFactory.newPlatformMXBeanProxy(jmx, ManagementFactory.MEMORY_MXBEAN_NAME, MemoryMXBean.class);
        var th = ManagementFactory.newPlatformMXBeanProxy(jmx, ManagementFactory.THREAD_MXBEAN_NAME, ThreadMXBean.class);
        long heapUsed = mem.getHeapMemoryUsage().getUsed() / (1024 * 1024);
        long heapMax = mem.getHeapMemoryUsage().getMax() / (1024 * 1024);
        long gcCount = 0, gcTime = 0;
        for (ObjectName gcName : jmx.queryNames(new ObjectName("java.lang:type=GarbageCollector,*"), null)) {
            gcCount += ((Number) jmx.getAttribute(gcName, "CollectionCount")).longValue();
            gcTime += ((Number) jmx.getAttribute(gcName, "CollectionTime")).longValue();
        }
        long cpuMs = 0;
        try {
            Object v = jmx.getAttribute(new ObjectName("java.lang:type=OperatingSystem"), "ProcessCpuTime");
            if (v instanceof Number n && n.longValue() > 0) cpuMs = n.longValue() / 1_000_000L;
        } catch (Exception ignored) {}
        long rssMb = processWorkingSetMb(tomcatPid);

        Map<String, Long> st = new HashMap<>();
        try (var ps = c.prepareStatement(
                "SHOW GLOBAL STATUS WHERE Variable_name IN ('Threads_connected','Max_used_connections','Connections','Aborted_connects','Innodb_row_lock_waits')");
             var rs = ps.executeQuery()) {
            while (rs.next()) st.put(rs.getString(1), Long.parseLong(rs.getString(2)));
        }
        return new ResourceSnap(heapUsed, heapMax, gcCount, gcTime, th.getThreadCount(), th.getPeakThreadCount(),
                cpuMs, rssMb, st.getOrDefault("Threads_connected", 0L), st.getOrDefault("Max_used_connections", 0L),
                st.getOrDefault("Connections", 0L), st.getOrDefault("Aborted_connects", 0L),
                st.getOrDefault("Innodb_row_lock_waits", 0L));
    }

    static long processWorkingSetMb(long pid) {
        try {
            var p = new ProcessBuilder("powershell", "-NoProfile", "-Command",
                    "(Get-Process -Id " + pid + " -ErrorAction SilentlyContinue).WorkingSet64")
                    .redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            p.waitFor(5, TimeUnit.SECONDS);
            return out.matches("\\d+") ? Long.parseLong(out) / (1024 * 1024) : -1;
        } catch (Exception e) { return -1; }
    }

    static void printResourceDelta(String tier, ResourceSnap pre, ResourceSnap peak, ResourceSnap post, double wallSec) {
        int cores = Runtime.getRuntime().availableProcessors();
        double cpuPct = wallSec > 0 ? ((post.cpuTimeMs - pre.cpuTimeMs) / (wallSec * 1000.0 * cores)) * 100.0 : 0;
        System.out.printf("RESOURCES [%s] Heap(MB) pre=%d peak=%d post=%d (max=%d) | RSS(MB) pre=%d peak=%d post=%d | GC +%d (+%dms) | Threads pre=%d peak=%d post=%d | TomcatCPU=%.1f%% (%d cores)%n",
                tier, pre.heapUsedMb, peak.heapUsedMb, post.heapUsedMb, peak.heapMaxMb,
                pre.rssMb, peak.rssMb, post.rssMb,
                post.gcCount - pre.gcCount, post.gcTimeMs - pre.gcTimeMs,
                pre.threads, peak.threads, post.threads, cpuPct, cores);
        System.out.printf("MYSQL     [%s] ThreadsConnected pre=%d peak=%d post=%d | MaxUsed=%d | NewConns=+%d | Aborted=+%d | RowLockWaits=+%d%n",
                tier, pre.mysqlThreadsConnected, peak.mysqlThreadsConnected, post.mysqlThreadsConnected,
                peak.mysqlMaxUsed, post.mysqlConnections - pre.mysqlConnections,
                post.mysqlAborted - pre.mysqlAborted, post.mysqlLockWaits - pre.mysqlLockWaits);
    }

    // ── Realistic Teacher Dashboard WebSocket + Debounced REST Client ──
    static final class TeacherMonitor implements WebSocket.Listener, AutoCloseable {
        final Client client;
        final long examId;
        final Metrics metrics;
        final ScheduledExecutorService sched = Executors.newSingleThreadScheduledExecutor(r -> { var t = new Thread(r); t.setDaemon(true); return t; });
        final ExecutorService restPool = Executors.newFixedThreadPool(3, r -> { var t = new Thread(r); t.setDaemon(true); return t; });
        volatile WebSocket ws;
        volatile boolean active = true;
        volatile boolean subscribed = false;
        final StringBuilder buf = new StringBuilder();
        final CountDownLatch connectedLatch = new CountDownLatch(1);
        final CountDownLatch subscribedLatch = new CountDownLatch(1);
        final Set<String> seen = Collections.synchronizedSet(new LinkedHashSet<>());
        final AtomicLong frames = new AtomicLong();
        final AtomicLong restCalls = new AtomicLong();
        final AtomicLong close1013 = new AtomicLong();
        final AtomicLong close1008 = new AtomicLong();
        final AtomicLong closeOther = new AtomicLong();
        final AtomicLong reconnects = new AtomicLong();
        final AtomicLong crossExamLeaks = new AtomicLong();
        final ConcurrentLinkedQueue<String> recentHints = new ConcurrentLinkedQueue<>();

        final Map<String, AtomicBoolean> dirty = Map.of("summary", new AtomicBoolean(), "participants", new AtomicBoolean(), "events", new AtomicBoolean());
        final Map<String, AtomicBoolean> inFlight = Map.of("summary", new AtomicBoolean(), "participants", new AtomicBoolean(), "events", new AtomicBoolean());
        volatile long firstDirtyAtMs = 0;
        volatile long earliestCommitMs = Long.MAX_VALUE;
        volatile boolean anyUrgent = false;
        ScheduledFuture<?> flushTask;

        TeacherMonitor(Client client, long examId, Metrics metrics) {
            this.client = client;
            this.examId = examId;
            this.metrics = metrics;
        }

        void start() throws Exception {
            connectInternal(false);
            check(connectedLatch.await(15, TimeUnit.SECONDS), "Teacher WS CONNECTED timeout exam=" + examId);
            check(subscribedLatch.await(15, TimeUnit.SECONDS), "Teacher WS SUBSCRIBED timeout exam=" + examId);
        }

        private synchronized void connectInternal(boolean isReconnect) {
            if (!active) return;
            if (isReconnect) reconnects.incrementAndGet();
            try {
                ws = client.http.newWebSocketBuilder()
                        .header("Origin", origin)
                        .connectTimeout(Duration.ofSeconds(10))
                        .buildAsync(URI.create(wsUrl), this).join();
            } catch (Exception e) {
                closeOther.incrementAndGet();
                if (active) sched.schedule(() -> connectInternal(true), 400, TimeUnit.MILLISECONDS);
            }
        }

        void forceReconnect() {
            WebSocket s = ws;
            subscribed = false;
            if (s != null) {
                try { s.sendClose(1000, "reconnect-test").join(); } catch (Exception ignored) {}
            }
            sched.schedule(() -> connectInternal(true), 350, TimeUnit.MILLISECONDS);
        }

        @Override public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            buf.append(data);
            if (last) {
                String msg = buf.toString();
                buf.setLength(0);
                handleMessage(webSocket, msg);
            }
            webSocket.request(1);
            return null;
        }

        private void handleMessage(WebSocket webSocket, String msg) {
            if (msg.contains("\"type\":\"CONNECTED\"")) {
                connectedLatch.countDown();
                webSocket.sendText("{\"version\":1,\"type\":\"SUBSCRIBE\",\"requestId\":\"sub-" + System.nanoTime() + "\",\"examId\":" + examId + "}", true);
                return;
            }
            if (msg.contains("\"type\":\"SUBSCRIBED\"")) {
                subscribed = true;
                subscribedLatch.countDown();
                triggerFullSync();
                return;
            }
            if (!msg.contains("\"eventId\"")) return;
            frames.incrementAndGet();
            recentHints.add(msg);
            if (recentHints.size() > 64) recentHints.poll();

            long msgExam = extractLong(msg, "\"examId\":");
            if (msgExam != examId) {
                crossExamLeaks.incrementAndGet();
                return;
            }
            String eventId = extractStr(msg, "\"eventId\":\"");
            if (eventId != null) {
                synchronized (seen) {
                    if (!seen.add(eventId)) return;
                    if (seen.size() > 512) {
                        var it = seen.iterator();
                        if (it.hasNext()) { it.next(); it.remove(); }
                    }
                }
            }
            String utc = extractStr(msg, "\"serverTimeUtc\":\"");
            long commitMs = utc != null ? Instant.parse(utc).toEpochMilli() : System.currentTimeMillis();
            long wsLag = Math.max(0, System.currentTimeMillis() - commitMs);
            metrics.recordLatencyOnly("ws_delivery", wsLag);

            String type = extractStr(msg, "\"type\":\"");
            boolean urgent = "WARNING_CREATED".equals(type) || "ATTEMPT_FORCED_SUBMITTED".equals(type) || "ATTEMPT_SUBMITTED".equals(type);
            List<String> targets = ("ATTEMPT_PROGRESS_UPDATED".equals(type) || "HEARTBEAT_UPDATED".equals(type)
                    || "ATTEMPT_STARTED".equals(type) || "ATTEMPT_SUBMITTED".equals(type))
                    ? List.of("summary", "participants")
                    : List.of("summary", "participants", "events");
            scheduleDirty(targets, urgent, commitMs);
        }

        private synchronized void scheduleDirty(List<String> targets, boolean urgent, long commitMs) {
            if (!active) return;
            for (String p : targets) dirty.get(p).set(true);
            if (urgent) anyUrgent = true;
            if (commitMs < earliestCommitMs) earliestCommitMs = commitMs;
            long now = System.currentTimeMillis();
            if (firstDirtyAtMs == 0) firstDirtyAtMs = now;
            long delay = Math.min(anyUrgent ? 60 : 250, Math.max(0, 1000 - (now - firstDirtyAtMs)));
            if (flushTask != null) flushTask.cancel(false);
            flushTask = sched.schedule(this::flushDirty, delay, TimeUnit.MILLISECONDS);
        }

        private void flushDirty() {
            long batchCommit;
            List<String> toRun = new ArrayList<>();
            synchronized (this) {
                if (!active) return;
                batchCommit = earliestCommitMs;
                earliestCommitMs = Long.MAX_VALUE;
                firstDirtyAtMs = 0;
                anyUrgent = false;
                for (String p : List.of("summary", "participants", "events")) {
                    if (dirty.get(p).get() && inFlight.get(p).compareAndSet(false, true)) {
                        dirty.get(p).set(false);
                        toRun.add(p);
                    }
                }
            }
            if (toRun.isEmpty()) return;
            var latch = new CountDownLatch(toRun.size());
            for (String p : toRun) {
                restPool.submit(() -> {
                    try { fetchPanel(p); }
                    finally {
                        inFlight.get(p).set(false);
                        latch.countDown();
                        if (dirty.get(p).get() && active) scheduleDirty(List.of(p), false, System.currentTimeMillis());
                    }
                });
            }
            restPool.submit(() -> {
                try {
                    if (latch.await(15, TimeUnit.SECONDS) && batchCommit < Long.MAX_VALUE) {
                        metrics.recordLatencyOnly("dash_e2e", Math.max(0, System.currentTimeMillis() - batchCommit));
                    }
                } catch (InterruptedException ignored) {}
            });
        }

        void triggerFullSync() {
            for (String p : List.of("summary", "participants", "events")) {
                restPool.submit(() -> fetchPanel(p));
            }
        }

        void fetchPanel(String panel) {
            if (!active) return;
            restCalls.incrementAndGet();
            String path = "teacher/proctoring/dashboard/" + panel + "?examId=" + examId + (panel.equals("summary") ? "" : "&page=1&pageSize=20");
            long t0 = System.nanoTime();
            try {
                var r = client.get(path);
                metrics.record("dash_" + panel, (System.nanoTime() - t0) / 1_000_000L, r.statusCode());
            } catch (Exception e) {
                metrics.recordNetError("dash_" + panel);
            }
        }

        @Override public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            subscribed = false;
            if (active && statusCode != 1000) {
                if (statusCode == 1013) close1013.incrementAndGet();
                else if (statusCode == 1008) close1008.incrementAndGet();
                else closeOther.incrementAndGet();
                sched.schedule(() -> connectInternal(true), 350 + ThreadLocalRandom.current().nextInt(250), TimeUnit.MILLISECONDS);
            }
            return null;
        }

        @Override public void onError(WebSocket webSocket, Throwable error) {
            subscribed = false;
            if (active) {
                closeOther.incrementAndGet();
                sched.schedule(() -> connectInternal(true), 400, TimeUnit.MILLISECONDS);
            }
        }

        @Override public void close() {
            active = false;
            WebSocket s = ws;
            if (s != null) {
                try { s.sendClose(1000, "done").join(); } catch (Exception ignored) {}
            }
            sched.shutdownNow();
            restPool.shutdownNow();
        }
    }

    static String extractStr(String json, String prefix) {
        int i = json.indexOf(prefix);
        if (i < 0) return null;
        int start = i + prefix.length();
        int end = json.indexOf('"', start);
        return end > start ? json.substring(start, end) : null;
    }

    static long extractLong(String json, String prefix) {
        int i = json.indexOf(prefix);
        if (i < 0) return -1;
        int start = i + prefix.length(), end = start;
        while (end < json.length() && Character.isDigit(json.charAt(end))) end++;
        return end > start ? Long.parseLong(json.substring(start, end)) : -1;
    }

    // ── Seed 100 Students, 5 Teachers, 1 Admin, 20 Questions & Tier Exams ──
    static Map<String, Long> seedDatabase(Connection c) throws Exception {
        String hash = PasswordHasher.hash(password.toCharArray());
        try (var st = c.createStatement()) {
            st.executeUpdate("INSERT INTO roles(id,role_code,role_name) VALUES (1,'ADMIN','Admin'),(2,'TEACHER','Teacher'),(3,'STUDENT','Student')");
        }
        try (var u = c.prepareStatement("INSERT INTO users(id,user_code,full_name,email,password_hash,status) VALUES(?,?,?,?,?,'ACTIVE')");
             var ur = c.prepareStatement("INSERT INTO user_roles(user_id,role_id,assigned_at) VALUES(?,?,UTC_TIMESTAMP())")) {
            // Admin ID 1
            u.setLong(1, 1); u.setString(2, "ADM1"); u.setString(3, "Admin Perf"); u.setString(4, "admin@perf.invalid"); u.setString(5, hash); u.executeUpdate();
            ur.setLong(1, 1); ur.setLong(2, 1); ur.executeUpdate();
            // Teachers IDs 2..6
            for (int t = 1; t <= 5; t++) {
                long id = 1 + t;
                u.setLong(1, id); u.setString(2, "GV" + t); u.setString(3, "Giảng viên " + t); u.setString(4, "teacher" + t + "@perf.invalid"); u.setString(5, hash); u.executeUpdate();
                ur.setLong(1, id); ur.setLong(2, 2); ur.executeUpdate();
            }
            // Students IDs 101..200
            for (int s = 1; s <= 100; s++) {
                long id = 100 + s;
                String name = s == 1 ? "<img src=x onerror=alert(1)> SV 001" : String.format("Sinh viên %03d", s);
                u.setLong(1, id); u.setString(2, String.format("SV%03d", s)); u.setString(3, name); u.setString(4, "student" + s + "@perf.invalid"); u.setString(5, hash); u.executeUpdate();
                ur.setLong(1, id); ur.setLong(2, 3); ur.executeUpdate();
            }
        }
        try (var st = c.createStatement()) {
            st.executeUpdate("INSERT INTO subjects(id,subject_code,subject_name) VALUES (1,'PERF101','Kiểm thử hiệu năng')");
            st.executeUpdate("INSERT INTO classes(id,class_code,class_name,academic_year) VALUES (1,'CLS100','Lớp 100 SV','2026-2027')");
            st.executeUpdate("INSERT INTO class_students(class_id,student_id,joined_at) SELECT 1,id,UTC_TIMESTAMP() FROM users WHERE id BETWEEN 101 AND 200");
            st.executeUpdate("INSERT INTO question_banks(id,subject_id,owner_id,bank_name,visibility) VALUES (1,1,2,'Ngân hàng Perf','SHARED')");
            for (int q = 1; q <= 20; q++) {
                st.executeUpdate("INSERT INTO questions(id,bank_id,author_id,question_type,difficulty,status) VALUES(" + q + ",1,2,'SINGLE_CHOICE','MEDIUM','PUBLISHED')");
                st.executeUpdate("INSERT INTO question_versions(id,question_id,version_no,content,explanation,default_points,created_by) VALUES(" + q + "," + q + ",1,'Câu hỏi hiệu năng số " + q + "','SECRET_EXPLANATION_" + q + "',1.00,2)");
                st.executeUpdate("INSERT INTO question_version_options(question_version_id,option_content,is_correct,display_order) VALUES(" + q + ",'Đáp án đúng',1,1),(" + q + ",'Sai B',0,2),(" + q + ",'Sai C',0,3),(" + q + ",'Sai D',0,4)");
            }
        }
        String snapshot = "{\"policy_version\":1,\"warn_on_focus_loss\":true,\"require_fullscreen\":true,\"detect_paste\":true,\"max_tab_switches\":1,\"max_fullscreen_exits\":1,\"max_parallel_sessions\":2,\"enforcement\":{\"version\":1,\"enabled\":1,\"warning_limit\":2,\"penalty_points\":2}}";
        Map<String, Long> exams = new LinkedHashMap<>();
        exams.put("E30", createExam(c, 2, "Bài thi 30 SV", snapshot, 101, 130, false));
        exams.put("E50_1", createExam(c, 2, "Bài thi 50 SV - Phòng 1", snapshot, 101, 120, false));
        exams.put("E50_2", createExam(c, 3, "Bài thi 50 SV - Phòng 2", snapshot, 121, 135, false));
        exams.put("E50_3", createExam(c, 4, "Bài thi 50 SV - Phòng 3", snapshot, 136, 150, false));
        for (int i = 1; i <= 5; i++) {
            exams.put("E100_" + i, createExam(c, 1 + i, "Bài thi 100 SV - Phòng " + i, snapshot, 101 + (i - 1) * 20, 100 + i * 20, false));
        }
        exams.put("E100_HOT", createExam(c, 2, "Bài thi 100 SV đơn phòng <script>alert(1)</script>", snapshot, 101, 200, false));
        exams.put("E_PUB", createExam(c, 2, "Bài thi PUBLIC EXPLAIN", snapshot, 0, 0, true));
        exams.put("E_HB", createExam(c, 2, "Bài thi Heartbeat Lag", snapshot, 101, 102, false));
        exams.put("E_SEC1", createExam(c, 2, "Bài thi Security T1", snapshot, 101, 105, false));
        exams.put("E_SEC2", createExam(c, 3, "Bài thi Security T2", snapshot, 106, 110, false));
        return exams;
    }

    static long createExam(Connection c, long teacherId, String title, String policyJson, int firstStudent, int lastStudent, boolean pub) throws SQLException {
        long examId;
        try (var ps = c.prepareStatement(
                "INSERT INTO exams(subject_id,created_by,title,duration_minutes,max_attempts,pass_percentage,status,published_at,policy_snapshot_json) " +
                        "VALUES(1,?,?,45,3,50,'PUBLISHED',UTC_TIMESTAMP(3),?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, teacherId); ps.setString(2, title); ps.setString(3, webcamLoad()?policyJson.replaceFirst("\\{","{\"webcam\":{\"mode\":\"OPTIONAL\",\"no_face\":1,\"no_seconds\":5,\"photo\":"+(jpegLoad()?1:0)+"},"):policyJson);
            ps.executeUpdate();
            try (var rs = ps.getGeneratedKeys()) { rs.next(); examId = rs.getLong(1); }
        }
        try (var st = c.createStatement()) {
            st.executeUpdate("INSERT INTO exam_questions(exam_id,question_version_id,points,fixed_order) SELECT " + examId + ",id,1.00,id FROM question_versions WHERE id BETWEEN 1 AND 20");
            if (pub) {
                st.executeUpdate("INSERT INTO exam_public_assignments(exam_id,opens_at,closes_at,assigned_by) VALUES(" + examId + ",UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 4 HOUR," + teacherId + ")");
            } else {
                st.executeUpdate("INSERT INTO exam_student_assignments(exam_id,student_id,opens_at,closes_at,assigned_by) " +
                        "SELECT " + examId + ",id,UTC_TIMESTAMP()-INTERVAL 1 HOUR,UTC_TIMESTAMP()+INTERVAL 4 HOUR," + teacherId +
                        " FROM users WHERE id BETWEEN " + firstStudent + " AND " + lastStudent);
            }
        }
        return examId;
    }

    static final Pattern Q_PAT = Pattern.compile("name=\"question\" value=\"(\\d+)\"");
    static final Pattern OPT_PAT = Pattern.compile("name=\"option\" value=\"(\\d+)\"");

    static List<long[]> parseQuestionsAndFirstOption(String html) {
        List<long[]> out = new ArrayList<>();
        String[] blocks = html.split("<form class=\"answer\"");
        for (int i = 1; i < blocks.length && out.size() < 5; i++) {
            var qm = Q_PAT.matcher(blocks[i]);
            var om = OPT_PAT.matcher(blocks[i]);
            if (qm.find() && om.find()) {
                out.add(new long[]{Long.parseLong(qm.group(1)), Long.parseLong(om.group(1))});
            }
        }
        return out;
    }

    // ── Execute One Load Tier ──
    static void runLoadTier(Connection c, String tierName, List<TeacherMonitor> monitors,
                            List<Client> students, Map<Client, Long> examByStudent,
                            Runnable preSubmitHook) throws Exception {
        runLoadTier(c, tierName, monitors, students, examByStudent, preSubmitHook, false);
    }

    static void runLoadTier(Connection c, String tierName, List<TeacherMonitor> monitors,
                            List<Client> students, Map<Client, Long> examByStudent,
                            Runnable preSubmitHook, boolean sustained) throws Exception {
        System.out.println("\n=== LOAD TIER: " + tierName + " (" + students.size() + " students, " + monitors.size() + " WS monitors) ===");
        Metrics metrics = monitors.getFirst().metrics;
        ResourceSnap pre = snapshot(c);
        long wallStart = System.nanoTime();

        for (var m : monitors) m.start();

        byte[] jpeg=jpegLoad()?fixtureJpeg():null;
        var pool = Executors.newFixedThreadPool(Math.min(students.size(), 100), r -> { var t = new Thread(r); t.setDaemon(true); return t; });
        var startedAttempts = new ConcurrentHashMap<Client, Long>();
        var activeNonForced = new ConcurrentLinkedQueue<Client>();
        var firstWaveDone = new CountDownLatch(students.size());
        ResourceSnap peak = pre;
        try {

        // Phase 1: Staggered Start + Take + Heartbeat + Autosave (4x) + Events (10% cross forced threshold)
        List<Future<?>> futures = new ArrayList<>();
        for (int idx = 0; idx < students.size(); idx++) {
            final int i = idx;
            final Client st = students.get(i);
            final long examId = examByStudent.get(st);
            final boolean triggerForce = (i % 10 == 0);
            futures.add(pool.submit(() -> {
                try {
                    Thread.sleep(sustained ? (i * 120L) % 10_000L : (i * 25L) % 2000L); // ramp-up window
                    // 1. Start attempt
                    long t0 = System.nanoTime();
                    var startRes = st.post("student/attempts", "csrf=" + enc(st.csrf) + "&action=start&exam=" + examId + "&previous=0", null);
                    metrics.record("start", (System.nanoTime() - t0) / 1_000_000L, startRes.statusCode());
                    if (startRes.statusCode() != 303) return;
                    String loc = startRes.headers().firstValue("Location").orElse("");
                    long attemptId = Long.parseLong(loc.substring(loc.lastIndexOf("id=") + 3));
                    startedAttempts.put(st, attemptId);

                    // 2. Load paper (take)
                    t0 = System.nanoTime();
                    var takeRes = st.get("student/attempts?action=take&id=" + attemptId);
                    metrics.record("take", (System.nanoTime() - t0) / 1_000_000L, takeRes.statusCode());
                    var qa = parseQuestionsAndFirstOption(takeRes.body());

                    // 3. Initial heartbeat
                    t0 = System.nanoTime();
                    var hb1 = st.post("student/proctoring/heartbeat", "csrf=" + enc(st.csrf) + "&attempt=" + attemptId, null);
                    metrics.record("heartbeat", (System.nanoTime() - t0) / 1_000_000L, hb1.statusCode());
                    check(hb1.statusCode()==204,"initial heartbeat");

                    if(webcamLoad()){
                        String key=UUID.randomUUID().toString();
                        long start=System.nanoTime();
                        var signal=st.post("student/proctoring/events","csrf="+enc(st.csrf)+"&attempt="+attemptId+"&code=NO_FACE&key="+key+(jpeg==null?"":"&photoExpected=1"),null);
                        metrics.record("face_event",(System.nanoTime()-start)/1000000,signal.statusCode());
                        check(signal.statusCode()==201,"face event");
                        if(jpeg!=null){
                            var request=HttpRequest.newBuilder(base.resolve("student/proctoring/evidence?attempt="+attemptId+"&key="+key)).timeout(Duration.ofSeconds(30))
                                .header("X-CSRF-Token",st.csrf).header("Content-Type","image/jpeg").POST(HttpRequest.BodyPublishers.ofByteArray(jpeg)).build();
                            start=System.nanoTime();
                            var upload=st.http.send(request,HttpResponse.BodyHandlers.discarding());
                            metrics.record("jpeg_upload",(System.nanoTime()-start)/1000000,upload.statusCode());
                            check(upload.statusCode()==204,"JPEG upload");
                        }
                    }
                    // 4. Autosave 4 answers sequentially with JSON revision chaining
                    for (int qIdx = 0; qIdx < Math.min(4, qa.size()); qIdx++) {
                        long[] pair = qa.get(qIdx);
                        t0 = System.nanoTime();
                        var saveRes = st.post("student/attempts",
                                "csrf=" + enc(st.csrf) + "&action=save&id=" + attemptId + "&question=" + pair[0] + "&revision=0&option=" + pair[1],
                                "application/json");
                        metrics.record("save", (System.nanoTime() - t0) / 1_000_000L, saveRes.statusCode());
                        check(saveRes.statusCode()==200,"autosave acknowledged");
                        Thread.sleep(sustained ? (900 + ThreadLocalRandom.current().nextInt(900)) : (60 + ThreadLocalRandom.current().nextInt(90)));
                    }

                    // 5. Proctoring events (+ forced submit for 10% of students)
                    if (triggerForce) {
                        for (int e = 0; e < 4; e++) {
                            t0 = System.nanoTime();
                            var evRes = st.post("student/proctoring/events",
                                    "csrf=" + enc(st.csrf) + "&attempt=" + attemptId + "&code=TAB_HIDDEN&key=" + UUID.randomUUID(), null);
                            metrics.record("events", (System.nanoTime() - t0) / 1_000_000L, evRes.statusCode());
                            if (e == 1) {
                                t0 = System.nanoTime();
                                var clRes = st.post("student/proctoring/warnings/claim", "csrf=" + enc(st.csrf) + "&attempt=" + attemptId, null);
                                metrics.record("claim", (System.nanoTime() - t0) / 1_000_000L, clRes.statusCode());
                            }
                            if ("FORCED_SUBMITTED".equals(evRes.headers().firstValue("X-Attempt-State").orElse(""))) break;
                            Thread.sleep(50);
                        }
                    } else {
                        for (String code : List.of("WINDOW_BLUR", "TAB_HIDDEN")) {
                            t0 = System.nanoTime();
                            var evRes = st.post("student/proctoring/events",
                                    "csrf=" + enc(st.csrf) + "&attempt=" + attemptId + "&code=" + code + "&key=" + UUID.randomUUID(), null);
                            metrics.record("events", (System.nanoTime() - t0) / 1_000_000L, evRes.statusCode());
                        }
                        // Second heartbeat
                        t0 = System.nanoTime();
                        var hb2 = st.post("student/proctoring/heartbeat", "csrf=" + enc(st.csrf) + "&attempt=" + attemptId, null);
                        metrics.record("heartbeat", (System.nanoTime() - t0) / 1_000_000L, hb2.statusCode());
                        check(hb2.statusCode()==204,"second heartbeat");
                        activeNonForced.add(st);
                    }
                } catch (Exception e) {
                    metrics.recordNetError("student_flow");
                } finally {
                    firstWaveDone.countDown();
                }
            }));
        }

        // Mid-load Teacher Reconnect Storm while students are active
        Thread.sleep(1500);
        monitors.forEach(TeacherMonitor::forceReconnect);
        peak = snapshot(c);

        check(firstWaveDone.await(180, TimeUnit.SECONDS), tierName + " first wave timeout");
        for (var f : futures) f.get();

        // Optional hook (used in Tier 100B to run EXPLAIN ANALYZE on live 100 IN_PROGRESS students!)
        if (preSubmitHook != null) preSubmitHook.run();

        // Phase 2: Concurrent submission wave for all remaining non-forced students
        var submitLatch = new CountDownLatch(activeNonForced.size());
        var submitGate = new CyclicBarrier(Math.max(1, activeNonForced.size()));
        List<Future<?>> submitFutures = new ArrayList<>();
        for (Client st : activeNonForced) {
            final long attemptId = startedAttempts.get(st);
            submitFutures.add(pool.submit(() -> {
                try {
                    if (sustained) Thread.sleep(ThreadLocalRandom.current().nextInt(4000));
                    else { try { submitGate.await(10, TimeUnit.SECONDS); } catch (Exception ignored) {} }
                    long t0 = System.nanoTime();
                    var res = st.post("student/attempts", "csrf=" + enc(st.csrf) + "&action=submit&id=" + attemptId, null);
                    metrics.record("submit", (System.nanoTime() - t0) / 1_000_000L, res.statusCode());
                } catch (Exception e) {
                    metrics.recordNetError("submit");
                } finally {
                    submitLatch.countDown();
                }
            }));
        }
        check(submitLatch.await(120, TimeUnit.SECONDS), tierName + " submit wave timeout");
        for (var f : submitFutures) f.get();
        // Wait for final WS hints + debounced REST sync to settle
        Thread.sleep(2000);
        } finally {
            pool.shutdownNow();
            for (var m : monitors) m.close();
        }
        double wallSec = (System.nanoTime() - wallStart) / 1e9;
        Thread.sleep(1500);
        ResourceSnap post = snapshot(c);

        metrics.print(tierName, wallSec);
        long totalFrames = monitors.stream().mapToLong(m -> m.frames.get()).sum();
        long totalDashRest = monitors.stream().mapToLong(m -> m.restCalls.get()).sum();
        long c1013 = monitors.stream().mapToLong(m -> m.close1013.get()).sum();
        long c1008 = monitors.stream().mapToLong(m -> m.close1008.get()).sum();
        long cOther = monitors.stream().mapToLong(m -> m.closeOther.get()).sum();
        long reconn = monitors.stream().mapToLong(m -> m.reconnects.get()).sum();
        long leaks = monitors.stream().mapToLong(m -> m.crossExamLeaks.get()).sum();
        System.out.printf("WS_STATS  [%s] frames=%d restTriggered=%d close1013=%d close1008=%d closeOther=%d reconnects=%d crossExamLeaks=%d%n",
                tierName, totalFrames, totalDashRest, c1013, c1008, cOther, reconn, leaks);
        printResourceDelta(tierName, pre, peak, post, wallSec);

        // Verify MySQL Data Integrity & Zero Lost Data for all exams in this tier
        Set<Long> tierExams = new HashSet<>(examByStudent.values());
        String inList = String.join(",", tierExams.stream().map(String::valueOf).toList());
        try (var st = c.createStatement()) {
            long attemptsInDb = queryLong(st, "SELECT COUNT(*) FROM exam_attempts WHERE exam_id IN (" + inList + ")");
            long completeAnswers=queryLong(st,"SELECT COUNT(*) FROM (SELECT a.id FROM exam_attempts a JOIN attempt_questions q ON q.attempt_id=a.id JOIN attempt_answers ans ON ans.attempt_question_id=q.id JOIN attempt_answer_choices ch ON ch.answer_id=ans.id WHERE a.exam_id IN ("+inList+") GROUP BY a.id HAVING COUNT(DISTINCT q.id)=4) saved");
            check(completeAnswers==students.size(),"four persisted answers per attempt");
            if(System.getenv().getOrDefault("PERF_LABEL","").startsWith("7d4-")){
                check(metrics.netErrors.get()==0 && metrics.count5xx()==0 && metrics.count429()==0,"load HTTP and transport health");
                String faces=" FROM proctoring_events v JOIN exam_attempts a ON a.id=v.attempt_id WHERE a.exam_id IN ("+inList+") AND v.event_code='NO_FACE'";
                check(queryLong(st,"SELECT COUNT(*)"+faces)==(webcamLoad()?students.size():0),"webcam workload event count");
                if(!jpegLoad())check(queryLong(st,"SELECT COUNT(*) FROM proctoring_evidence x JOIN proctoring_events v ON v.id=x.event_id JOIN exam_attempts a ON a.id=v.attempt_id WHERE a.exam_id IN ("+inList+")")==0,"no evidence files expected");
            }
            long terminalGraded = queryLong(st, "SELECT COUNT(*) FROM exam_attempts WHERE exam_id IN (" + inList + ") AND status IN ('SUBMITTED','FORCED_SUBMITTED') AND graded_at IS NOT NULL");
            long forcedCount = queryLong(st, "SELECT COUNT(*) FROM exam_attempts WHERE exam_id IN (" + inList + ") AND status='FORCED_SUBMITTED'");
            long dupWarnings = queryLong(st, "SELECT COUNT(*) FROM (SELECT source_event_id FROM proctoring_warnings w JOIN exam_attempts a ON a.id=w.attempt_id WHERE a.exam_id IN (" + inList + ") GROUP BY source_event_id HAVING COUNT(*)>1) x");
            long badScore = queryLong(st, "SELECT COUNT(*) FROM exam_attempts WHERE exam_id IN (" + inList + ") AND graded_at IS NOT NULL AND total_score <> GREATEST(0, raw_score - penalty_score)");
            long dupAttemptPerStudent = queryLong(st, "SELECT COUNT(*) FROM (SELECT exam_id,student_id FROM exam_attempts WHERE exam_id IN (" + inList + ") GROUP BY exam_id,student_id HAVING COUNT(*)>1) x");
            if(jpeg!=null){
                String evidence=" FROM proctoring_evidence x JOIN proctoring_events v ON v.id=x.event_id JOIN exam_attempts a ON a.id=v.attempt_id WHERE a.exam_id IN ("+inList+") AND v.event_code='NO_FACE'";
                check(queryLong(st,"SELECT COUNT(*)"+evidence)==students.size() && queryLong(st,"SELECT COUNT(DISTINCT a.id)"+evidence)==students.size(),"one JPEG per simulated student");
                System.out.println("JPEG_IO "+tierName+" uploadedBytes="+((long)jpeg.length*students.size())+" storedBytes="+queryLong(st,"SELECT SUM(x.size_bytes)"+evidence));
            }
            boolean ok = attemptsInDb == students.size() && terminalGraded == students.size()
                    && dupWarnings == 0 && dupAttemptPerStudent == 0 && badScore == 0 && leaks == 0;
            System.out.printf("INTEGRITY [%s] status=%s startedAttempts=%d dbAttempts=%d terminalGraded=%d forced=%d dupWarnings=%d dupAttempts=%d badScore=%d leaks=%d%n",
                    tierName, ok ? "PASS" : "FAIL", startedAttempts.size(), attemptsInDb, terminalGraded, forcedCount, dupWarnings, dupAttemptPerStudent, badScore, leaks);
            if (!"baseline".equals(System.getenv("PERF_LABEL"))) {
                check(ok, tierName + " integrity failure");
            }
        }
    }

    static long queryLong(Statement st, String sql) throws SQLException {
        try (var rs = st.executeQuery(sql)) { rs.next(); return rs.getLong(1); }
    }

    // ── SQL EXPLAIN & EXPLAIN ANALYZE Profiler ──
    static void runSqlExplainAudit(Connection c, long hotExamId, long pubExamId) throws Exception {
        System.out.println("\n=== SQL EXPLAIN & EXPLAIN ANALYZE AUDIT (100 active students loaded) ===");
        String baseSql = Files.readString(Path.of("src/main/resources/dashboard/base.sql"));
        String summarySql = Files.readString(Path.of("src/main/resources/dashboard/summary.sql"));
        String participantsSql = Files.readString(Path.of("src/main/resources/dashboard/participants.sql"));
        String eventsSql = Files.readString(Path.of("src/main/resources/dashboard/events.sql"));

        explainQuery(c, "Dashboard summary (100 assigned)", baseSql + summarySql, List.of(hotExamId, 2L));
        explainQuery(c, "Dashboard summary (PUBLIC exam)", baseSql + summarySql, List.of(pubExamId, 2L));
        String partNewest = participantsSql.formatted("TRUE", "p.startedAt DESC,p.studentId,p.attemptId DESC", "p.startedAt DESC,p.studentId,p.attemptId DESC");
        explainQuery(c, "Dashboard participants (p1/20 newest)", baseSql + partNewest, List.of(hotExamId, 2L, 21, 0L));
        String partFiltered = participantsSql.formatted(
                "TRUE AND (LOCATE(?,p.fullName)>0 OR LOCATE(?,p.studentCode)>0) AND p.attemptStatus=?",
                "p.warningCount DESC,p.startedAt DESC,p.studentId,p.attemptId DESC",
                "p.warningCount DESC,p.startedAt DESC,p.studentId,p.attemptId DESC");
        explainQuery(c, "Dashboard participants (filtered+warnings)", baseSql + partFiltered, List.of(hotExamId, 2L, "SV", "SV", "IN_PROGRESS", 21, 0L));
        String evNewest = eventsSql.formatted("TRUE", "v.server_received_at DESC,v.id DESC");
        explainQuery(c, "Dashboard events (p1/20 newest)", baseSql + evNewest, List.of(hotExamId, 2L, 21, 0L));

        String pendingSql = "SELECT s.id,a.id attempt,a.student_id FROM attempt_sessions s JOIN exam_attempts a ON a.id=s.attempt_id " +
                "JOIN login_sessions l ON l.user_id=a.student_id AND s.session_token_hash=SHA2(CONCAT(a.id,':',l.session_hash),256) " +
                "WHERE (s.closed_at IS NULL OR s.close_reason='TIMEOUT') AND (" +
                "CASE WHEN a.status<>'IN_PROGRESS' OR a.deadline_at<=UTC_TIMESTAMP(3) THEN 'ENDED' " +
                "WHEN l.revoked_at IS NOT NULL THEN 'REVOKED' " +
                "WHEN l.expires_at<=UTC_TIMESTAMP(3) OR l.last_seen_at<=UTC_TIMESTAMP(3)-INTERVAL 30 MINUTE THEN 'EXPIRED' " +
                "WHEN NOT EXISTS(SELECT 1 FROM users u JOIN user_roles ur ON ur.user_id=u.id JOIN roles r ON r.id=ur.role_id WHERE u.id=l.user_id AND u.status='ACTIVE' AND r.role_code='STUDENT') THEN 'ACCESS_CHANGED' " +
                "WHEN s.closed_at IS NULL AND s.last_seen_at<=UTC_TIMESTAMP(3)-INTERVAL 90 SECOND THEN 'TIMEOUT' END) IS NOT NULL ORDER BY s.id LIMIT 50";
        explainQuery(c, "AttemptSessionDao.pending (100 open sessions)", pendingSql, List.of());

        // Measure N+1 in AttemptService.paper (1 questions query + 20 per-question options queries)
        long sampleAttempt;
        try (var st = c.createStatement()) { sampleAttempt = queryLong(st, "SELECT MIN(id) FROM exam_attempts WHERE exam_id=" + hotExamId); }
        long t0 = System.nanoTime();
        int queries = 0;
        List<Long> aqIds = new ArrayList<>();
        try (var ps = c.prepareStatement("SELECT aq.id FROM attempt_questions aq WHERE aq.attempt_id=? ORDER BY aq.display_order")) {
            ps.setLong(1, sampleAttempt); queries++;
            try (var rs = ps.executeQuery()) { while (rs.next()) aqIds.add(rs.getLong(1)); }
        }
        for (long aqId : aqIds) {
            try (var ps = c.prepareStatement("SELECT o.id,o.option_content FROM attempt_option_orders ord JOIN question_version_options o ON o.id=ord.option_id WHERE ord.attempt_question_id=? ORDER BY ord.display_order")) {
                ps.setLong(1, aqId); queries++;
                try (var rs = ps.executeQuery()) { while (rs.next()) {} }
            }
        }
        double nPlusOneMs = (System.nanoTime() - t0) / 1e6;
        // Also measure optimized batched paper load (1 questions + 1 allOptions = 2 queries!)
        long t1 = System.nanoTime();
        try (var ps = c.prepareStatement("SELECT aq.id FROM attempt_questions aq WHERE aq.attempt_id=? ORDER BY aq.display_order")) {
            ps.setLong(1, sampleAttempt);
            try (var rs = ps.executeQuery()) { while (rs.next()) {} }
        }
        try (var ps = c.prepareStatement("SELECT aq.id,o.id,o.option_content FROM attempt_questions aq JOIN attempt_option_orders ord ON ord.attempt_question_id=aq.id JOIN question_version_options o ON o.id=ord.option_id WHERE aq.attempt_id=? ORDER BY aq.display_order,ord.display_order")) {
            ps.setLong(1, sampleAttempt);
            try (var rs = ps.executeQuery()) { while (rs.next()) {} }
        }
        double batchedMs = (System.nanoTime() - t1) / 1e6;
        System.out.printf("N+1 CHECK [AttemptService.paper]: old N+1=%d queries (%.2f ms) vs batched=2 queries (%.2f ms)%n", queries, nPlusOneMs, batchedMs);
    }

    static void explainQuery(Connection c, String label, String sql, List<Object> params) throws SQLException {
        System.out.println("-- EXPLAIN: " + label);
        try (var ps = c.prepareStatement("EXPLAIN FORMAT=TRADITIONAL " + sql)) {
            for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
            try (var rs = ps.executeQuery()) {
                var md = rs.getMetaData();
                int cols = md.getColumnCount();
                while (rs.next()) {
                    var sb = new StringBuilder("  ");
                    for (int k = 1; k <= cols; k++) {
                        String colName = md.getColumnLabel(k);
                        if (colName == null || colName.isBlank()) colName = md.getColumnName(k);
                        if (cols == 1 || Set.of("id", "select_type", "table", "type", "key", "rows", "extra").contains(colName.toLowerCase(Locale.ROOT))) {
                            sb.append(' ').append(colName).append('=').append(rs.getString(k));
                        }
                    }
                    System.out.println(sb);
                }
            }
        }
        long t0 = System.nanoTime();
        String topLine = "";
        try (var ps = c.prepareStatement("EXPLAIN ANALYZE " + sql)) {
            for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
            try (var rs = ps.executeQuery()) {
                if (rs.next()) {
                    String plan = rs.getString(1);
                    topLine = plan.split("\\R", 2)[0];
                }
            }
        }
        double elapsedMs = (System.nanoTime() - t0) / 1e6;
        System.out.printf("   EXPLAIN ANALYZE elapsed=%.2f ms | root: %s%n", elapsedMs, topLine);
    }

    // ── Section 3: Heartbeat Timeout Detection Lag (90s threshold untouched!) ──
    static void runHeartbeatTimeoutLagTest(Connection c, Client teacher, Client student, long examId) throws Exception {
        System.out.println("\n=== HEARTBEAT TIMEOUT DETECTION LAG (90s threshold preserved) ===");
        var start = student.post("student/attempts", "csrf=" + enc(student.csrf) + "&action=start&exam=" + examId + "&previous=0", null);
        check(start.statusCode() == 303, "HB lag start failed");
        String loc = start.headers().firstValue("Location").orElse("");
        long attemptId = Long.parseLong(loc.substring(loc.lastIndexOf("id=") + 3));

        Metrics m = new Metrics();
        try (var monitor = new TeacherMonitor(teacher, examId, m)) {
            monitor.start();
            List<Long> dbLags = new ArrayList<>(), wsLags = new ArrayList<>();
            for (int sample = 1; sample <= 3; sample++) {
                var hb = student.post("student/proctoring/heartbeat", "csrf=" + enc(student.csrf) + "&attempt=" + attemptId, null);
                check(hb.statusCode() == 204, "HB reset failed: " + hb.statusCode());
                Thread.sleep(350); // let CONNECTION_RESTORED hint arrive before clearing
                monitor.recentHints.clear();
                // Age opened_at + last_seen_at to 89s ago (preserving ck_attempt_sessions_1) so exact 90.0s threshold is crossed 1.0s from now
                try (var ps = c.prepareStatement("UPDATE attempt_sessions SET opened_at=LEAST(opened_at,UTC_TIMESTAMP(3)-INTERVAL 120 SECOND), last_seen_at=UTC_TIMESTAMP(3)-INTERVAL 89 SECOND WHERE attempt_id=? AND closed_at IS NULL")) {
                    ps.setLong(1, attemptId);
                    check(ps.executeUpdate() >= 1, "Age session failed");
                }
                long thresholdAt = System.currentTimeMillis() + 1000L;
                long dbClosedAt = -1, wsReceivedAt = -1;
                long deadline = System.currentTimeMillis() + 45_000L;
                while (System.currentTimeMillis() < deadline && (dbClosedAt < 0 || wsReceivedAt < 0)) {
                    if (dbClosedAt < 0) {
                        try (var ps = c.prepareStatement("SELECT COUNT(*) FROM attempt_sessions WHERE attempt_id=? AND close_reason='TIMEOUT'")) {
                            ps.setLong(1, attemptId);
                            try (var rs = ps.executeQuery()) { rs.next(); if (rs.getLong(1) > 0) dbClosedAt = System.currentTimeMillis(); }
                        }
                    }
                    if (dbClosedAt > 0 && wsReceivedAt < 0) {
                        for (String h : monitor.recentHints) {
                            if (h.contains("CONNECTION_STATUS_CHANGED") && h.contains("\"attemptId\":" + attemptId + ",")) {
                                wsReceivedAt = System.currentTimeMillis();
                                break;
                            }
                        }
                    }
                    Thread.sleep(50);
                }
                check(dbClosedAt > 0 && wsReceivedAt > 0, "Heartbeat timeout not detected within 45s");
                long dbLag = Math.max(0, dbClosedAt - thresholdAt);
                long wsLag = Math.max(0, wsReceivedAt - thresholdAt);
                var rest = teacher.get("teacher/proctoring/dashboard/participants?examId=" + examId + "&page=1&pageSize=20");
                check(rest.statusCode() == 200 && rest.body().replace(" ", "").contains("\"connectionStatus\":\"DISCONNECTED\""),
                        "REST did not report DISCONNECTED: " + rest.body());
                dbLags.add(dbLag);
                wsLags.add(wsLag);
                System.out.printf("  Sample #%d: extraLagBeyond90s db=%d ms, ws=%d ms (REST=DISCONNECTED verified)%n", sample, dbLag, wsLag);
            }
            Collections.sort(dbLags);
            Collections.sort(wsLags);
            System.out.printf("HB_LAG_SUMMARY db(min=%d, median=%d, max=%d ms) ws(min=%d, median=%d, max=%d ms)%n",
                    dbLags.getFirst(), dbLags.get(1), dbLags.getLast(),
                    wsLags.getFirst(), wsLags.get(1), wsLags.getLast());
        }
    }

    // ── Section 4: Comprehensive Security Validation Suite ──
    static void runSecurityValidation(Connection c, Client admin, Client t1, Client t2, Client s1, Client s2,
                                      long examT1, long examT2) throws Exception {
        System.out.println("\n=== SECURITY VALIDATION SUITE (7F.4 Section 4) ===");

        // 1. WebSocket Origin Validation & Forged X-Forwarded-* headers
        for (String badOrigin : new String[]{null, "null", "http://evil.invalid", origin + ".evil.com", origin + "/online-exam", "ws://127.0.0.1:18086"}) {
            var b = t1.http.newWebSocketBuilder()
                    .header("X-Forwarded-Host", "127.0.0.1:18086")
                    .header("X-Forwarded-Proto", "https");
            if (badOrigin != null) b.header("Origin", badOrigin);
            try {
                b.buildAsync(URI.create(wsUrl), new WebSocket.Listener() {}).join();
                throw new AssertionError("Origin accepted: " + badOrigin);
            } catch (CompletionException expected) {
                check(expected.getCause() instanceof WebSocketHandshakeException h && h.getResponse().statusCode() == 403,
                        "Expected 403 for origin " + badOrigin + ", got " + expected.getCause());
            }
        }
        // Query params on WS URL rejected
        try {
            var closed = new CountDownLatch(1);
            var ws = t1.http.newWebSocketBuilder().header("Origin", origin)
                    .buildAsync(URI.create(wsUrl + "?token=leak&examId=" + examT1), new WebSocket.Listener() {
                        @Override public CompletionStage<?> onClose(WebSocket w, int code, String reason) { closed.countDown(); return null; }
                        @Override public void onError(WebSocket w, Throwable e) { closed.countDown(); }
                    }).join();
            check(closed.await(5, TimeUnit.SECONDS), "WS query param connection was not closed");
            ws.abort();
        } catch (CompletionException ignored) {}
        // Guest, ADMIN, STUDENT rejected on WS
        for (Client nonTeacher : List.of(new Client("guest", 210), admin, s1)) {
            var closed = new CountDownLatch(1);
            var gotConnected = new AtomicBoolean();
            var ws = nonTeacher.http.newWebSocketBuilder().header("Origin", origin)
                    .buildAsync(URI.create(wsUrl), new WebSocket.Listener() {
                        @Override public CompletionStage<?> onText(WebSocket w, CharSequence d, boolean l) {
                            if (d.toString().contains("CONNECTED")) gotConnected.set(true);
                            w.request(1); return null;
                        }
                        @Override public CompletionStage<?> onClose(WebSocket w, int code, String reason) { closed.countDown(); return null; }
                        @Override public void onError(WebSocket w, Throwable e) { closed.countDown(); }
                    }).join();
            check(closed.await(5, TimeUnit.SECONDS) && !gotConnected.get(), "Non-teacher received CONNECTED: " + nonTeacher.email);
        }
        System.out.println("  PASS [4.1] WebSocket Origin, X-Forwarded spoofing, query-param rejection & Auth/RBAC");

        // 2. RBAC, IDOR & Ownership across Dashboard REST, Attempts & Reviews
        for (String view : List.of("summary", "participants", "events")) {
            check(s1.get("teacher/proctoring/dashboard/" + view + "?examId=" + examT1).statusCode() == 403, "STUDENT dashboard " + view);
            check(admin.get("teacher/proctoring/dashboard/" + view + "?examId=" + examT1).statusCode() == 403, "ADMIN dashboard " + view);
            check(t2.get("teacher/proctoring/dashboard/" + view + "?examId=" + examT1).statusCode() == 404, "IDOR foreign exam " + view);
        }
        var stStart = s1.post("student/attempts", "csrf=" + enc(s1.csrf) + "&action=start&exam=" + examT1 + "&previous=0", null);
        check(stStart.statusCode() == 303, "Security attempt start");
        long attId = Long.parseLong(stStart.headers().firstValue("Location").orElse("").replaceAll(".*id=(\\d+).*", "$1"));
        check(s2.get("student/attempts?action=take&id=" + attId).statusCode() == 404, "Student IDOR take");
        check(s2.post("student/proctoring/heartbeat", "csrf=" + enc(s2.csrf) + "&attempt=" + attId, null).statusCode() == 404, "Student IDOR heartbeat");
        check(s2.post("student/proctoring/events", "csrf=" + enc(s2.csrf) + "&attempt=" + attId + "&code=WINDOW_BLUR&key=" + UUID.randomUUID(), null).statusCode() == 404, "Student IDOR event");
        check(s2.post("student/proctoring/warnings/claim", "csrf=" + enc(s2.csrf) + "&attempt=" + attId, null).statusCode() == 404, "Student IDOR claim");
        check(t2.get("teacher/proctoring/reviews/detail?attempt=" + attId).statusCode() == 404, "Teacher IDOR review detail");
        System.out.println("  PASS [4.2] RBAC, IDOR & exam ownership isolation");

        // 3. CSRF Enforcement on all HTTP mutations
        check(s1.post("student/attempts", "csrf=bad&action=submit&id=" + attId, null).statusCode() == 403, "CSRF submit");
        check(s1.post("student/proctoring/heartbeat", "csrf=bad&attempt=" + attId, null).statusCode() == 403, "CSRF heartbeat");
        check(s1.post("student/proctoring/events", "csrf=bad&attempt=" + attId + "&code=WINDOW_BLUR&key=" + UUID.randomUUID(), null).statusCode() == 403, "CSRF events");
        check(s1.post("student/proctoring/warnings/claim", "csrf=bad&attempt=" + attId, null).statusCode() == 403, "CSRF claim");
        check(t1.post("teacher/proctoring/reviews/submit", "csrf=bad&attempt=" + attId + "&event=1&decision=VALID_EVENT", null).statusCode() == 403, "CSRF review");
        System.out.println("  PASS [4.3] CSRF enforced across student & teacher mutations");

        // 4. SQL Injection, Strict Input Validation, Payload Size Limits & XSS
        for (String badQuery : List.of(
                "summary?examId=1%20OR%201=1",
                "summary?examId=" + examT1 + "&extra=1",
                "participants?examId=" + examT1 + "&page=0",
                "participants?examId=" + examT1 + "&pageSize=500",
                "participants?examId=" + examT1 + "&sort=newest;DROP%20TABLE%20users",
                "participants?examId=" + examT1 + "&status='OR'1'='1",
                "participants?examId=" + examT1 + "&warned=maybe",
                "events?examId=" + examT1 + "&examId=" + examT2)) {
            int code = t1.get("teacher/proctoring/dashboard/" + badQuery).statusCode();
            check(code == 400, "Expected 400 for " + badQuery + ", got " + code);
        }
        var sqliSearch = t1.get("teacher/proctoring/dashboard/participants?examId=" + examT1 + "&q=" + enc("' OR 1=1 --"));
        check(sqliSearch.statusCode() == 200 && sqliSearch.body().contains("\"items\":[]"), "SQLi q search leaked rows");
        check(s1.post("student/proctoring/events", "csrf=" + enc(s1.csrf) + "&attempt=" + attId + "&code=WINDOW_BLUR&key=" + "a".repeat(1200), null).statusCode() == 413, "Oversized event body 413");
        check(s1.post("student/proctoring/heartbeat?x=1", "csrf=" + enc(s1.csrf) + "&attempt=" + attId, null).statusCode() == 400, "Heartbeat query string 400");
        System.out.println("  PASS [4.4] SQLi parameterized/blocked, strict params, 413 size limit");

        // 5. WS Protocol Hardening: Malformed JSON, Duplicate Keys, Extra Fields, Oversized >1KiB, Binary Frame, Command Flood (61/min)
        var replies = new LinkedBlockingQueue<String>();
        var closeCode = new AtomicInteger(0);
        var closedLatch = new CountDownLatch(1);
        WebSocket secWs = t1.http.newWebSocketBuilder().header("Origin", origin)
                .buildAsync(URI.create(wsUrl), new WebSocket.Listener() {
                    final StringBuilder sb = new StringBuilder();
                    @Override public CompletionStage<?> onText(WebSocket w, CharSequence d, boolean l) {
                        sb.append(d); if (l) { replies.add(sb.toString()); sb.setLength(0); } w.request(1); return null;
                    }
                    @Override public CompletionStage<?> onClose(WebSocket w, int code, String r) { closeCode.set(code); closedLatch.countDown(); return null; }
                    @Override public void onError(WebSocket w, Throwable e) { closeCode.set(-1); closedLatch.countDown(); }
                }).join();
        check(Objects.requireNonNull(replies.poll(5, TimeUnit.SECONDS)).contains("CONNECTED"), "WS CONNECTED");
        for (String badJson : List.of(
                "{", "[]", "null",
                "{\"version\":1,\"version\":1,\"type\":\"PING\",\"requestId\":\"r1\"}",
                "{\"version\":2,\"type\":\"PING\",\"requestId\":\"r2\"}",
                "{\"version\":1,\"type\":\"PING\",\"requestId\":\"bad\\\"quote\"}",
                "{\"version\":1,\"type\":\"PING\",\"requestId\":\"r3\",\"examId\":1}",
                "{\"version\":1,\"type\":\"SUBSCRIBE\",\"requestId\":\"r4\",\"examId\":-5}",
                "{\"version\":1,\"type\":\"SUBSCRIBE\",\"requestId\":\"r5\",\"extra\":true,\"examId\":" + examT1 + "}")) {
            secWs.sendText(badJson, true).join();
            String rep = replies.poll(5, TimeUnit.SECONDS);
            check(rep != null && rep.contains("INVALID_COMMAND") && !rep.contains("requestId"), "Bad JSON not rejected cleanly: " + badJson + " -> " + rep);
        }
        // Unauthorized SUBSCRIBE to foreign exam -> ACCESS_DENIED
        secWs.sendText("{\"version\":1,\"type\":\"SUBSCRIBE\",\"requestId\":\"for1\",\"examId\":" + examT2 + "}", true).join();
        check(Objects.requireNonNull(replies.poll(5, TimeUnit.SECONDS)).contains("ACCESS_DENIED"), "Foreign exam subscribe");
        // Oversized text > 1024 bytes -> server closes socket
        secWs.sendText("{\"version\":1,\"type\":\"PING\",\"requestId\":\"" + "a".repeat(1200) + "\"}", true).join();
        check(closedLatch.await(5, TimeUnit.SECONDS), "Oversized >1KiB WS message did not close socket");

        // Binary frame test!
        var binCloseCode = new AtomicInteger(0);
        var binClosed = new CountDownLatch(1);
        var binReplies = new LinkedBlockingQueue<String>();
        WebSocket binWs = t1.http.newWebSocketBuilder().header("Origin", origin)
                .buildAsync(URI.create(wsUrl), new WebSocket.Listener() {
                    @Override public CompletionStage<?> onText(WebSocket w, CharSequence d, boolean l) { binReplies.add(d.toString()); w.request(1); return null; }
                    @Override public CompletionStage<?> onClose(WebSocket w, int code, String r) { binCloseCode.set(code); binClosed.countDown(); return null; }
                    @Override public void onError(WebSocket w, Throwable e) { binCloseCode.set(-1); binClosed.countDown(); }
                }).join();
        check(Objects.requireNonNull(binReplies.poll(5, TimeUnit.SECONDS)).contains("CONNECTED"), "binWS CONNECTED");
        binWs.sendBinary(ByteBuffer.wrap(new byte[]{1, 2, 3, 4}), true).join();
        boolean binClosedCleanly = binClosed.await(3, TimeUnit.SECONDS);
        System.out.println("  INFO [4.5b] Binary WS frame handling: closed=" + binClosedCleanly + " closeCode=" + binCloseCode.get());
        if (!"baseline".equals(System.getenv("PERF_LABEL")) && !"baseline-sec".equals(System.getenv("PERF_LABEL"))) {
            check(binClosedCleanly && binCloseCode.get() == 1003, "Expected binary WS frame close 1003, got closed=" + binClosedCleanly + " code=" + binCloseCode.get());
        }
        if (!binClosedCleanly) { try { binWs.sendClose(1000, "done").join(); } catch (Exception ignored) {} }

        // Command flooding: 60 PINGs ok, 61st closes socket
        var floodClosed = new CountDownLatch(1);
        var floodReplies = new LinkedBlockingQueue<String>();
        WebSocket floodWs = t1.http.newWebSocketBuilder().header("Origin", origin)
                .buildAsync(URI.create(wsUrl), new WebSocket.Listener() {
                    @Override public CompletionStage<?> onText(WebSocket w, CharSequence d, boolean l) { floodReplies.add(d.toString()); w.request(1); return null; }
                    @Override public CompletionStage<?> onClose(WebSocket w, int code, String r) { floodClosed.countDown(); return null; }
                    @Override public void onError(WebSocket w, Throwable e) { floodClosed.countDown(); }
                }).join();
        check(Objects.requireNonNull(floodReplies.poll(5, TimeUnit.SECONDS)).contains("CONNECTED"), "flood CONNECTED");
        for (int i = 1; i <= 60; i++) {
            floodWs.sendText("{\"version\":1,\"type\":\"PING\",\"requestId\":\"p" + i + "\"}", true).join();
            check(Objects.requireNonNull(floodReplies.poll(5, TimeUnit.SECONDS)).contains("PONG"), "PING #" + i);
        }
        floodWs.sendText("{\"version\":1,\"type\":\"PING\",\"requestId\":\"p61\"}", true).join();
        check(floodClosed.await(5, TimeUnit.SECONDS), "61st WS command did not close socket");
        System.out.println("  PASS [4.5] WS malformed JSON, duplicate keys, oversized >1KiB, ACCESS_DENIED & 60/min command flood");

        // 6. Connection limit (8/teacher, 9th rejected) & Slow Consumer Isolation
        List<WebSocket> tabs = new ArrayList<>();
        try {
            for (int i = 0; i < 8; i++) {
                var lat = new CountDownLatch(1);
                var w = t1.http.newWebSocketBuilder().header("Origin", origin)
                        .buildAsync(URI.create(wsUrl), new WebSocket.Listener() {
                            @Override public CompletionStage<?> onText(WebSocket s, CharSequence d, boolean l) {
                                if (d.toString().contains("CONNECTED")) lat.countDown();
                                s.request(1); return null;
                            }
                        }).join();
                check(lat.await(5, TimeUnit.SECONDS), "Tab " + i + " CONNECTED");
                tabs.add(w);
            }
            var ninthClosed = new CountDownLatch(1);
            t1.http.newWebSocketBuilder().header("Origin", origin)
                    .buildAsync(URI.create(wsUrl), new WebSocket.Listener() {
                        @Override public CompletionStage<?> onClose(WebSocket s, int code, String r) { ninthClosed.countDown(); return null; }
                        @Override public void onError(WebSocket s, Throwable e) { ninthClosed.countDown(); }
                    }).join();
            check(ninthClosed.await(5, TimeUnit.SECONDS), "9th teacher tab was not rejected");
        } finally {
            for (var w : tabs) { try { w.sendClose(1000, "done").join(); } catch (Exception ignored) {} }
            Thread.sleep(300);
        }
        System.out.println("  PASS [4.6] WS 8 connections/teacher limit enforced & cleanly released");

        // 7. Transaction Rollback emits ZERO WebSocket Events & Duplicate Event Replay Idempotency
        Metrics secM = new Metrics();
        try (var mon = new TeacherMonitor(t1, examT1, secM)) {
            mon.start();
            mon.recentHints.clear();
            String dupKey = UUID.randomUUID().toString();
            // Fault trigger on proctoring_events -> 503 + 0 WS events
            try (var st = c.createStatement()) {
                st.executeUpdate("CREATE TRIGGER sec_rb BEFORE INSERT ON proctoring_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='sec_fault'");
            }
            try {
                var failRes = s1.post("student/proctoring/events", "csrf=" + enc(s1.csrf) + "&attempt=" + attId + "&code=WINDOW_BLUR&key=" + dupKey, null);
                check(failRes.statusCode() == 503, "Expected 503 on rollback trigger, got " + failRes.statusCode());
                Thread.sleep(700);
                check(mon.recentHints.isEmpty(), "WS emitted hint after rolled-back transaction!");
            } finally {
                try (var st = c.createStatement()) { st.executeUpdate("DROP TRIGGER IF EXISTS sec_rb"); }
            }
            // Replay concurrency test on same client_event_id -> exactly one 201, others 204
            var pool = Executors.newFixedThreadPool(4);
            var barrier = new CyclicBarrier(4);
            List<Future<Integer>> rf = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                rf.add(pool.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    return s1.post("student/proctoring/events", "csrf=" + enc(s1.csrf) + "&attempt=" + attId + "&code=WINDOW_BLUR&key=" + dupKey, null).statusCode();
                }));
            }
            List<Integer> codes = new ArrayList<>();
            for (var f : rf) codes.add(f.get());
            pool.shutdown();
            long created = codes.stream().filter(x -> x == 201).count();
            long replayed = codes.stream().filter(x -> x == 204).count();
            check(created == 1 && replayed == 3, "Replay race expected 1x201+3x204 got " + codes);
        }
        System.out.println("  PASS [4.7] Transaction rollback emits 0 WS hints & concurrent replay idempotent");

        // 8. Login Rate Limit (10/5min per IP -> 11th returns 429)
        Client rlClient = new Client("teacher5@perf.invalid", 222);
        String rlCsrf = extractCsrf(rlClient.get("login").body());
        for (int i = 1; i <= 10; i++) {
            int st = rlClient.post("login", "csrf=" + enc(rlCsrf) + "&email=nobody@perf.invalid&password=wrong", null).statusCode();
            check(st == 401, "Expected 401 on bad login #" + i + " got " + st);
        }
        int eleventh = rlClient.post("login", "csrf=" + enc(rlCsrf) + "&email=nobody@perf.invalid&password=wrong", null).statusCode();
        check(eleventh == 429, "Expected 429 on 11th login from same IP, got " + eleventh);
        System.out.println("  PASS [4.8] Login rate limit (10/5min/IP -> 429) intact");

        // 9. Session Revocation & Logout closes live WS
        Client revTeacher = new Client("teacher5@perf.invalid", 223);
        revTeacher.login("teacher/account");
        var revClosed = new CountDownLatch(1);
        var revConn = new CountDownLatch(1);
        var revWs = revTeacher.http.newWebSocketBuilder().header("Origin", origin)
                .buildAsync(URI.create(wsUrl), new WebSocket.Listener() {
                    @Override public CompletionStage<?> onText(WebSocket s, CharSequence d, boolean l) {
                        if (d.toString().contains("CONNECTED")) revConn.countDown();
                        s.request(1); return null;
                    }
                    @Override public CompletionStage<?> onClose(WebSocket s, int code, String r) { revClosed.countDown(); return null; }
                    @Override public void onError(WebSocket s, Throwable e) { revClosed.countDown(); }
                }).join();
        check(revConn.await(5, TimeUnit.SECONDS), "revWs CONNECTED");
        check(revTeacher.post("logout", "csrf=" + enc(revTeacher.csrf), null).statusCode() == 302, "Logout 302");
        revWs.sendText("{\"version\":1,\"type\":\"PING\",\"requestId\":\"afterlogout\"}", true);
        check(revClosed.await(5, TimeUnit.SECONDS), "WS not closed after logout");
        System.out.println("  PASS [4.9] Logout invalidates active WebSocket immediately");

        // 10. Sensitive Data Exposure Audit (REST responses, Error responses & Tomcat logs)
        Pattern secretPat = Pattern.compile("password_hash|pbkdf2-sha256|session_hash|session_token_hash|SECRET_EXPLANATION_|is_correct|SQLException|at vn\\.edu\\.onlineexam", Pattern.CASE_INSENSITIVE);
        for (String view : List.of("summary", "participants", "events")) {
            String body = t1.get("teacher/proctoring/dashboard/" + view + "?examId=" + examT1).body();
            check(!secretPat.matcher(body).find(), "Sensitive leak in dashboard " + view);
        }
        String paperHtml = s1.get("student/attempts?action=take&id=" + attId).body();
        check(!secretPat.matcher(paperHtml).find(), "Sensitive leak in student paper HTML");
        for (String logFile : List.of("stdout.log", "stderr.log")) {
            Path p = logDir.resolve(logFile);
            if (Files.exists(p)) {
                String content = Files.readString(p);
                check(!Pattern.compile("pbkdf2-sha256|session_hash|sessionRef|DB_PASSWORD", Pattern.CASE_INSENSITIVE).matcher(content).find(),
                        "Sensitive credential/token leaked in " + logFile);
            }
        }
        System.out.println("  PASS [4.10] Zero sensitive data/credential/answer-key leakage in HTTP responses & Tomcat logs");

        // Write HTTPS test fixture info for verify-7f4-https.mjs
        String httpsJson = "{\"cookie\":\"" + t1.sessionCookie() + "\",\"examId\":" + examT1 + ",\"csrf\":\"" + t1.csrf + "\"}";
        Files.writeString(Path.of("target/perf-7f4-https-cookie.json"), httpsJson);
    }

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        tomcatPid = Long.parseLong(args[1]);
        String label = args[2];
        logDir = Path.of(args[3]);
        base = URI.create("http://127.0.0.1:" + port + "/online-exam/");
        origin = "http://127.0.0.1:" + port;
        wsUrl = "ws://127.0.0.1:" + port + "/online-exam/ws/teacher/proctoring/dashboard";
        password = System.getenv("PERF_FIXTURE_PASSWORD");
        String mode = Objects.requireNonNullElse(System.getenv("PERF_MODE"), "all");
        dbFactory = ConnectionFactory.fromEnvironment();

        // Attach JMX to isolated Tomcat JVM for Heap/GC/Threads/CPU telemetry
        var vm = VirtualMachine.attach(String.valueOf(tomcatPid));
        String jmxAddr;
        try { jmxAddr = vm.startLocalManagementAgent(); } finally { vm.detach(); }

        try (var jmxConn = JMXConnectorFactory.connect(new JMXServiceURL(jmxAddr));
             var c = dbFactory.open()) {
            jmx = jmxConn.getMBeanServerConnection();
            System.out.println("========== 7F.4 VALIDATION RUN [" + label + "] mode=" + mode + " ==========");
            var exams = seedDatabase(c);

            // Real HTTP login for 1 admin, 5 teachers, 100 students from distinct loopback IPs 127.0.0.2..107
            long loginStart = System.nanoTime();
            Client admin = new Client("admin@perf.invalid", 2);
            admin.login("admin/account");
            List<Client> teachers = new ArrayList<>();
            for (int t = 1; t <= 5; t++) {
                Client tc = new Client("teacher" + t + "@perf.invalid", 2 + t);
                tc.login("teacher/account");
                teachers.add(tc);
            }
            int studentLogins = "security".equals(mode) ? 2 : 100;
            List<Client> students = Collections.synchronizedList(new ArrayList<>(Collections.nCopies(studentLogins, null)));
            var loginPool = Executors.newFixedThreadPool(16);
            List<Future<?>> lf = new ArrayList<>();
            for (int s = 1; s <= studentLogins; s++) {
                final int idx = s - 1;
                lf.add(loginPool.submit(() -> {
                    try {
                        Client sc = new Client("student" + (idx + 1) + "@perf.invalid", 10 + idx);
                        sc.login("student/account");
                        students.set(idx, sc);
                    } catch (Exception e) { throw new CompletionException(e); }
                }));
            }
            for (var f : lf) f.get();
            loginPool.shutdown();
            System.out.printf("SETUP: Seeded & logged in 1 admin + 5 teachers + 100 students via real POST /login in %.2fs%n",
                    (System.nanoTime() - loginStart) / 1e9);

            if ("sustained".equals(mode)) {
                Metrics m = new Metrics();
                Map<Client, Long> assign = new HashMap<>();
                List<TeacherMonitor> mons = new ArrayList<>();
                for (int r = 1; r <= 5; r++) {
                    long eid = exams.get("E100_" + r);
                    mons.add(new TeacherMonitor(teachers.get(r - 1), eid, m));
                    for (int i = (r - 1) * 20; i < r * 20; i++) assign.put(students.get(i), eid);
                }
                runLoadTier(c, "100SV_5T_SUSTAINED", mons, students, assign, null, true);
                System.out.println("\n========== 7F.4 RUN [" + label + "] FINISHED ==========");
                return;
            }
            if ("security".equals(mode)) {
                runHeartbeatTimeoutLagTest(c, teachers.get(0), students.get(0), exams.get("E_HB"));
            } else {
                // Tier 1: 30 students + 1 teacher
                {
                    Metrics m = new Metrics();
                    List<Client> s30 = students.subList(0, 30);
                    Map<Client, Long> assign = new HashMap<>();
                    s30.forEach(s -> assign.put(s, exams.get("E30")));
                    runLoadTier(c, "30SV_1T", List.of(new TeacherMonitor(teachers.get(0), exams.get("E30"), m)), s30, assign, null);
                }
                // Tier 2: 50 students + 3 teachers (T1 opens 2 tabs on room 1, T2 room 2, T3 room 3)
                {
                    Metrics m = new Metrics();
                    List<Client> s50 = students.subList(0, 50);
                    Map<Client, Long> assign = new HashMap<>();
                    for (int i = 0; i < 20; i++) assign.put(s50.get(i), exams.get("E50_1"));
                    for (int i = 20; i < 35; i++) assign.put(s50.get(i), exams.get("E50_2"));
                    for (int i = 35; i < 50; i++) assign.put(s50.get(i), exams.get("E50_3"));
                    List<TeacherMonitor> mons = List.of(
                            new TeacherMonitor(teachers.get(0), exams.get("E50_1"), m),
                            new TeacherMonitor(teachers.get(1), exams.get("E50_2"), m),
                            new TeacherMonitor(teachers.get(2), exams.get("E50_3"), m));
                    runLoadTier(c, "50SV_3T", mons, s50, assign, null);
                }
                // Tier 3A: 100 students + 5 teachers (5 concurrent rooms × 20 students)
                {
                    Metrics m = new Metrics();
                    Map<Client, Long> assign = new HashMap<>();
                    List<TeacherMonitor> mons = new ArrayList<>();
                    for (int r = 1; r <= 5; r++) {
                        long eid = exams.get("E100_" + r);
                        mons.add(new TeacherMonitor(teachers.get(r - 1), eid, m));
                        for (int i = (r - 1) * 20; i < r * 20; i++) assign.put(students.get(i), eid);
                    }
                    runLoadTier(c, "100SV_5T_MULTI", mons, students, assign, null);
                }
                // Tier 3B: 100 students in 1 SINGLE exam + 5 concurrent WS monitors + SQL EXPLAIN on live 100 IN_PROGRESS attempts
                {
                    Metrics m = new Metrics();
                    long hotExam = exams.get("E100_HOT");
                    long pubExam = exams.get("E_PUB");
                    Map<Client, Long> assign = new HashMap<>();
                    students.forEach(s -> assign.put(s, hotExam));
                    List<TeacherMonitor> mons = new ArrayList<>();
                    for (int k = 0; k < 5; k++) mons.add(new TeacherMonitor(teachers.get(0), hotExam, m));
                    runLoadTier(c, "100SV_5WS_SINGLE", mons, students, assign, () -> {
                        try { runSqlExplainAudit(c, hotExam, pubExam); }
                        catch (Exception e) { throw new RuntimeException(e); }
                    });
                }
                // Heartbeat Timeout Detection Lag
                runHeartbeatTimeoutLagTest(c, teachers.get(0), students.get(0), exams.get("E_HB"));
            }

            if (!"load".equals(mode)) {
                runSecurityValidation(c, admin, teachers.get(0), teachers.get(1), students.get(0), students.get(1),
                        exams.get("E_SEC1"), exams.get("E_SEC2"));
            }
            System.out.println("\n========== 7F.4 RUN [" + label + "] FINISHED ==========");
        }
    }
}
