package games.duoarcade;

import android.os.Handler;
import android.os.Looper;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public final class NetworkClient {
    public interface Listener {
        void onState(JSONObject snapshot);
        void onClosed(String reason);
        void onError(String message);
    }

    public static final class RoomTicket {
        public final String serverUrl;
        public final String code;
        public final String game;
        public final int seat;
        public final String token;
        public final boolean beadWorkshop;

        public RoomTicket(String serverUrl, JSONObject response) throws Exception {
            this.serverUrl = serverUrl;
            this.code = response.getString("code");
            this.game = response.getString("game");
            this.seat = response.getInt("seat");
            this.token = response.getString("token");
            this.beadWorkshop = response.optBoolean("beadWorkshop", false);
        }
    }

    private final ExecutorService io = Executors.newCachedThreadPool();
    private final ThreadPoolExecutor input = new ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(256),
            new ThreadPoolExecutor.AbortPolicy());
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object stateLock = new Object();
    private final AtomicLong generation = new AtomicLong(0);

    private volatile RoomTicket currentTicket;
    private volatile int currentRound = 1;
    private volatile String currentPhase = "waiting";
    private volatile int latestAck = 0;
    private volatile boolean streaming = false;
    private volatile HttpURLConnection streamConn;
    private volatile Listener listener;
    private int nextSeq = 0;
    private JSONObject pendingState;
    private long pendingStateGeneration = -1L;
    private long terminalGeneration = -1L;
    private long notifiedPausedGeneration = -1L;

    public RoomTicket getTicket() { return currentTicket; }

    /** A ticket is the session identity; a transient stream outage must not turn a game into solo mode. */
    public boolean isOnline() {
        return currentTicket != null && terminalGeneration != generation.get();
    }

    public void setListener(Listener listener) {
        JSONObject pending = null;
        long pendingGeneration = -1L;
        int pendingRound = -1;
        synchronized (stateLock) {
            this.listener = listener;
            if (listener != null && pendingState != null && pendingStateGeneration == generation.get()) {
                pending = pendingState;
                pendingGeneration = pendingStateGeneration;
                pendingRound = pending.optInt("round", -1);
                pendingState = null;
                pendingStateGeneration = -1L;
            }
        }
        if (pending != null) postState(pending, pendingGeneration, pendingRound);
    }

    public static String normalizeUrl(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://" + s;
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    public interface TicketCallback {
        void onSuccess(RoomTicket ticket);
        void onFailure(String error);
    }

    public void createRoom(String rawUrl, String password, String gameId, TicketCallback cb) {
        final String base = normalizeUrl(rawUrl);
        final long g = beginSessionAttempt();
        io.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("game", gameId);
                body.put("password", password == null ? "" : password);
                boolean workshop = "beads".equals(gameId);
                if (workshop) body.put("beadWorkshop", true);
                JSONObject res = postJson(base + "/api/rooms", body, null);
                RoomTicket t = new RoomTicket(base, res);
                if (workshop && !t.beadWorkshop) {
                    try { postJson(base + "/api/rooms/" + t.code + "/leave", new JSONObject(), t.token); }
                    catch (Exception ignored) { }
                    throw new Exception("联机服务器尚未更新到 96 × 96 拼豆工坊");
                }
                if (!isCurrentGeneration(g)) return;
                installTicket(t, g);
                startStream(t, g);
                main.post(() -> { if (isCurrentGeneration(g)) cb.onSuccess(t); });
            } catch (Exception e) {
                if (!isCurrentGeneration(g)) return;
                String msg = e.getMessage() != null ? e.getMessage() : "连接服务器失败";
                main.post(() -> { if (isCurrentGeneration(g)) cb.onFailure(msg); });
            }
        });
    }

    public void joinRoom(String rawUrl, String password, String code, TicketCallback cb) {
        final String base = normalizeUrl(rawUrl);
        final String cleanCode = code == null ? "" : code.trim().toUpperCase();
        final long g = beginSessionAttempt();
        io.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("password", password == null ? "" : password);
                JSONArray supportedGames = new JSONArray();
                supportedGames.put("hockey");
                supportedGames.put("pool");
                supportedGames.put("carry");
                supportedGames.put("beads");
                body.put("supportedGames", supportedGames);
                JSONObject res = postJson(base + "/api/rooms/" + cleanCode + "/join", body, null);
                RoomTicket t = new RoomTicket(base, res);
                if (!isCurrentGeneration(g)) return;
                installTicket(t, g);
                startStream(t, g);
                main.post(() -> { if (isCurrentGeneration(g)) cb.onSuccess(t); });
            } catch (Exception e) {
                if (!isCurrentGeneration(g)) return;
                String msg = e.getMessage() != null ? e.getMessage() : "加入房间失败";
                main.post(() -> { if (isCurrentGeneration(g)) cb.onFailure(msg); });
            }
        });
    }

    private long beginSessionAttempt() {
        long g = generation.incrementAndGet();
        stopStreamOnly();
        clearInputQueue();
        synchronized (stateLock) {
            currentTicket = null;
            terminalGeneration = -1L;
            pendingState = null;
            pendingStateGeneration = -1L;
        }
        return g;
    }

    private void installTicket(RoomTicket ticket, long g) {
        synchronized (stateLock) {
            if (generation.get() != g) return;
            currentTicket = ticket;
            currentRound = 1;
            currentPhase = "waiting";
            latestAck = 0;
            nextSeq = 0;
            terminalGeneration = -1L;
            notifiedPausedGeneration = -1L;
            pendingState = null;
            pendingStateGeneration = -1L;
        }
    }

    private boolean isCurrentGeneration(long g) { return generation.get() == g; }

    private void startStream(RoomTicket t, long g) {
        stopStreamOnly();
        streaming = true;
        io.execute(() -> runStream(t, g));
    }

    private void runStream(RoomTicket t, long g) {
        long delay = 250L;
        while (isCurrentGeneration(g) && currentTicket == t && terminalGeneration != g) {
            HttpURLConnection conn = null;
            boolean retry = false;
            try {
                conn = (HttpURLConnection) new URL(t.serverUrl + "/api/rooms/" + t.code + "/stream").openConnection();
                synchronized (stateLock) {
                    if (!isCurrentGeneration(g) || currentTicket != t) return;
                    streamConn = conn;
                }
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(0);
                conn.setRequestProperty("Authorization", "Bearer " + t.token);
                int status = conn.getResponseCode();
                if (status != 200) {
                    if (status == 401 || status == 403 || status == 404 || status == 410) {
                        finishExpired(g, "房间已过期或无权访问 (" + status + ")");
                        return;
                    }
                    throw new Exception("流连接失败 (" + status + ")");
                }
                delay = 250L;
                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
                String line;
                while (isCurrentGeneration(g) && currentTicket == t && (line = reader.readLine()) != null) {
                    if (line.isEmpty()) continue;
                    JSONObject obj = new JSONObject(line);
                    String type = obj.optString("type", "");
                    if ("closed".equals(type)) { finishClosed(g, obj.optString("message", "房间已关闭")); return; }
                    if ("state".equals(type)) deliverState(obj, g);
                }
                retry = isCurrentGeneration(g) && currentTicket == t && terminalGeneration != g;
            } catch (Exception e) {
                if (isCurrentGeneration(g) && currentTicket == t && terminalGeneration != g) retry = true;
            } finally {
                if (conn != null) {
                    conn.disconnect();
                    synchronized (stateLock) { if (streamConn == conn) streamConn = null; }
                }
            }
            if (!retry) return;
            streaming = false;
            try { Thread.sleep(delay); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
            delay = Math.min(4000L, delay * 2L);
            if (isCurrentGeneration(g) && currentTicket == t && terminalGeneration != g) streaming = true;
        }
        if (isCurrentGeneration(g) && currentTicket == t && terminalGeneration != g) streaming = false;
    }

    private void deliverState(JSONObject obj, long g) {
        int r = obj.optInt("round", -1);
        synchronized (stateLock) {
            if (!isCurrentGeneration(g) || currentTicket == null || r < 0) return;
            if (r != currentRound) {
                currentRound = r;
                nextSeq = 0;
                latestAck = 0;
                clearInputQueueLocked();
            }
            currentPhase = obj.optString("phase", currentPhase);
            JSONArray players = obj.optJSONArray("players");
            if (players != null && currentTicket.seat < players.length()) {
                latestAck = Math.max(latestAck, players.optJSONObject(currentTicket.seat).optInt("ack", 0));
            }
            if (!"playing".equals(currentPhase)) clearInputQueueLocked();
            Listener l = listener;
            if (l == null) {
                pendingState = obj;
                pendingStateGeneration = g;
                return;
            }
            postState(obj, g, r);
        }
    }

    private void postState(JSONObject obj, long g, int round) {
        final JSONObject snapshot = obj;
        main.post(() -> {
            if (!isCurrentGeneration(g) || currentTicket == null || currentRound != round) return;
            Listener l = listener;
            if (l != null) l.onState(snapshot);
        });
    }

    private void finishClosed(long g, String reason) {
        synchronized (stateLock) {
            if (!isCurrentGeneration(g)) return;
            terminalGeneration = g;
            streaming = false;
            clearInputQueueLocked();
        }
        main.post(() -> { if (isCurrentGeneration(g)) { Listener l = listener; if (l != null) l.onClosed(reason); } });
    }

    private void finishExpired(long g, String reason) {
        synchronized (stateLock) {
            if (!isCurrentGeneration(g)) return;
            terminalGeneration = g;
            streaming = false;
            currentTicket = null;
            clearInputQueueLocked();
        }
        // Expiry is a terminal session closure, not an ordinary transient input error.
        main.post(() -> { if (isCurrentGeneration(g)) { Listener l = listener; if (l != null) l.onClosed(reason); } });
    }

    public void sendEvent(JSONObject event) {
        sendEventTracked(event);
    }

    /** Enqueues an event and returns its local sequence, or -1 when it was not queued. */
    public int sendEventTracked(JSONObject event) {
        if (event == null) return -1;
        final JSONObject copy;
        final RoomTicket t;
        final long g;
        final int round;
        final int seq;
        try { copy = new JSONObject(event.toString()); } catch (Exception e) { postError("输入事件无效"); return -1; }
        synchronized (stateLock) {
            t = currentTicket;
            g = generation.get();
            round = currentRound;
            if (t == null || terminalGeneration == g || round <= 0) return -1;
            seq = ++nextSeq;
        }
        try {
            copy.put("seq", seq);
        } catch (Exception e) {
            postError("输入事件无效");
            return -1;
        }
        if (!enqueueInput(() -> sendInputUntilAccepted(copy, t, g, round, seq))) return -1;
        return seq;
    }

    private void sendInputUntilAccepted(JSONObject event, RoomTicket t, long g, int round, int seq) {
        long delay = 100L;
        while (isCurrentGeneration(g) && currentTicket == t && terminalGeneration != g) {
            synchronized (stateLock) {
                if (currentRound != round) return; // Never move an old event into a new round.
                if (!"playing".equals(currentPhase)) {
                    if ("paused".equals(currentPhase)) notifyPaused(g);
                    return;
                }
            }
            try {
                JSONObject body = new JSONObject();
                body.put("round", round);
                JSONArray arr = new JSONArray();
                arr.put(event);
                body.put("events", arr);
                JSONObject response = postJson(t.serverUrl + "/api/rooms/" + t.code + "/input", body, t.token);
                int ack = response.optInt("ack", 0);
                synchronized (stateLock) { latestAck = Math.max(latestAck, ack); }
                if (ack >= seq) return; // HTTP 200 alone is not acceptance.
            } catch (Throwable ignored) {
                // Keep the same seq and payload on retry; server deduplication makes this safe.
            }
            synchronized (stateLock) {
                if (currentRound != round) return;
                if ("paused".equals(currentPhase)) { notifyPaused(g); return; }
            }
            try { Thread.sleep(delay); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
            delay = Math.min(2000L, delay * 2L);
        }
    }

    private void notifyPaused(long g) {
        if (notifiedPausedGeneration == g) return;
        notifiedPausedGeneration = g;
        clearInputQueueLocked();
        postError("连接已暂停，操作未确认；恢复后请重新操作");
    }

    public void sendReplay() {
        final RoomTicket t = currentTicket;
        final long g = generation.get();
        if (t == null || terminalGeneration == g) return;
        enqueueInput(() -> {
            if (!isCurrentGeneration(g) || currentTicket != t || terminalGeneration == g) return;
            try {
                JSONObject body = new JSONObject();
                body.put("round", currentRound);
                postJson(t.serverUrl + "/api/rooms/" + t.code + "/replay", body, t.token);
            } catch (Throwable ignored) {}
        });
    }

    public void signBeadWork(int round, String value, Consumer<String> result) {
        RoomTicket t = currentTicket;
        long g = generation.get();
        if (t == null || round != currentRound || !"finished".equals(currentPhase)) {
            result.accept("本局联机签名已关闭。");
            return;
        }
        io.execute(() -> {
            String error = null;
            try {
                JSONObject body = new JSONObject().put("round", round).put("value", value);
                postJson(t.serverUrl + "/api/rooms/" + t.code + "/sign", body, t.token);
            } catch (Exception e) {
                error = e.getMessage() == null ? "签名同步失败，请重试。" : e.getMessage();
            }
            String message = error;
            main.post(() -> result.accept(isCurrentGeneration(g) && currentRound == round
                ? message : "本局联机签名已关闭。"));
        });
    }

    private boolean enqueueInput(Runnable task) {
        try { input.execute(task); return true; } catch (RuntimeException e) { postError("输入队列已满"); return false; }
    }

    private void clearInputQueue() {
        synchronized (stateLock) { clearInputQueueLocked(); }
    }

    private void clearInputQueueLocked() { input.getQueue().clear(); }

    private void postError(String message) {
        main.post(() -> { Listener l = listener; if (l != null) l.onError(message); });
    }

    public void leave() {
        final RoomTicket t = currentTicket;
        generation.incrementAndGet();
        synchronized (stateLock) {
            currentTicket = null;
            terminalGeneration = -1L;
            pendingState = null;
            pendingStateGeneration = -1L;
            clearInputQueueLocked();
        }
        stopStreamOnly();
        if (t != null) io.execute(() -> { try { postJson(t.serverUrl + "/api/rooms/" + t.code + "/leave", new JSONObject(), t.token); } catch (Throwable ignored) {} });
    }

    private void stopStreamOnly() {
        streaming = false;
        final HttpURLConnection conn;
        synchronized (stateLock) {
            conn = streamConn;
            streamConn = null;
        }
        // disconnect() can block in platform network stacks; never run it on the main caller.
        if (conn != null) io.execute(() -> { try { conn.disconnect(); } catch (Throwable ignored) {} });
    }

    private static JSONObject postJson(String urlStr, JSONObject body, String token) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(6000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            if (token != null) conn.setRequestProperty("Authorization", "Bearer " + token);
            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) { os.write(bytes); }
            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (is != null) try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) { String line; while ((line = br.readLine()) != null) sb.append(line); }
            JSONObject resp = sb.length() > 0 ? new JSONObject(sb.toString()) : new JSONObject();
            if (code < 200 || code >= 300) throw new Exception(resp.optString("error", "请求失败 (" + code + ")"));
            return resp;
        } finally { conn.disconnect(); }
    }
}
