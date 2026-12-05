package games.duoarcade;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import okhttp3.OkHttp;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

public final class NetworkClient {
    public interface Listener {
        void onState(JSONObject snapshot);
        void onClosed(String reason);
        void onError(String message);
        void onReconnecting();
    }

    public static final class RoomTicket {
        public final String serverUrl;
        public final String code;
        public final String game;
        public final int seat;
        public final String token;
        public final boolean beadWorkshop;
        final boolean beadSessions;
        final boolean webSocket;

        public RoomTicket(String serverUrl, JSONObject response) throws Exception {
            this.serverUrl = serverUrl;
            this.code = response.getString("code");
            this.game = response.getString("game");
            this.seat = response.getInt("seat");
            this.token = response.getString("token");
            this.beadWorkshop = response.optBoolean("beadWorkshop", false);
            this.beadSessions = response.optBoolean("beadSessions", false);
            this.webSocket = response.optBoolean("webSocket", false);
        }
    }

    private final ExecutorService io = Executors.newCachedThreadPool();
    private final ThreadPoolExecutor input = new ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(256),
            new ThreadPoolExecutor.AbortPolicy());
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object stateLock = new Object();
    private final AtomicLong generation = new AtomicLong(0);
    private final OkHttpClient sockets;
    private final LinkedHashMap<Integer, JSONObject> socketInputs = new LinkedHashMap<>();

    private volatile RoomTicket currentTicket;
    private volatile int currentRound = 1;
    private volatile String currentPhase = "waiting";
    private volatile int latestAck = 0;
    private volatile boolean streaming = false;
    private volatile HttpURLConnection streamConn;
    private volatile Listener listener;
    private volatile boolean usingSocket;
    private volatile boolean socketReady;
    private WebSocket roomSocket;
    private long socketBackoff = 250L;
    private boolean socketEstablished;
    private int requestIds;
    private PendingBeadRequest pendingBeadRequest;
    private int nextSeq = 0;
    private JSONObject pendingState;
    private long pendingStateGeneration = -1L;
    private long terminalGeneration = -1L;
    private long notifiedPausedGeneration = -1L;

    private static final class PendingBeadRequest {
        final int id;
        final BiConsumer<JSONObject, String> callback;

        PendingBeadRequest(int id, BiConsumer<JSONObject, String> callback) {
            this.id = id;
            this.callback = callback;
        }
    }

    public NetworkClient(Context context) {
        OkHttp.INSTANCE.initialize(context.getApplicationContext());
        sockets = new OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .pingInterval(12, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build();
    }

    public RoomTicket getTicket() { return currentTicket; }

    /** A ticket is the session identity; a transient stream outage must not turn a game into solo mode. */
    public boolean isOnline() {
        return currentTicket != null && terminalGeneration != generation.get();
    }

    public boolean canSendInput() {
        return isOnline() && "playing".equals(currentPhase) && (usingSocket ? socketReady : streaming);
    }

    public boolean keepsPausedBeads() { return usingSocket; }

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
                requireHockeySocket(t);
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
                requireHockeySocket(t);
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

    private void requireHockeySocket(RoomTicket ticket) throws Exception {
        if (!"hockey".equals(ticket.game) || ticket.webSocket) return;
        try { postJson(roomUrl(ticket, "leave"), new JSONObject(), ticket.token); }
        catch (Exception ignored) { }
        throw new IOException("双人气垫球需要支持 WebSocket 的服务器。");
    }

    private void startStream(RoomTicket t, long g) {
        stopStreamOnly();
        synchronized (stateLock) {
            if (!isCurrentGeneration(g) || currentTicket != t) return;
            usingSocket = t.webSocket;
            socketBackoff = 250L;
            socketEstablished = false;
            if (usingSocket) openSocket(t, g);
            else {
                streaming = true;
                io.execute(() -> runStream(t, g));
            }
        }
    }

    private String roomUrl(RoomTicket t, String action) {
        return t.serverUrl + "/api/rooms/" + t.code + "/" + action;
    }

    private void openSocket(RoomTicket t, long g) {
        synchronized (stateLock) {
            if (!usingSocket || !isCurrentGeneration(g) || currentTicket != t || terminalGeneration == g) return;
            Request request = new Request.Builder().url(roomUrl(t, "socket"))
                .header("Authorization", "Bearer " + t.token).build();
            roomSocket = sockets.newWebSocket(request, new WebSocketListener() {
                @Override public void onMessage(WebSocket ws, String message) {
                    receiveSocketFrame(ws, g, message);
                }
                @Override public void onClosing(WebSocket ws, int code, String reason) {
                    ws.close(1000, "");
                }
                @Override public void onClosed(WebSocket ws, int code, String reason) {
                    socketEnded(t, g, ws, 0);
                }
                @Override public void onFailure(WebSocket ws, Throwable error, Response response) {
                    socketEnded(t, g, ws, response == null ? 0 : response.code());
                }
            });
        }
    }

    private void receiveSocketFrame(WebSocket ws, long g, String message) {
        try {
            JSONObject frame = new JSONObject(message);
            synchronized (stateLock) {
                if (ws != roomSocket || !isCurrentGeneration(g) || terminalGeneration == g) return;
                switch (frame.optString("type")) {
                    case "state":
                        boolean resume = !socketReady || !"playing".equals(currentPhase);
                        socketReady = true;
                        socketEstablished = true;
                        socketBackoff = 250L;
                        deliverState(frame, g);
                        if (resume && "playing".equals(currentPhase)) {
                            for (JSONObject inputEvent : socketInputs.values()) {
                                if (!sendSocketInput(inputEvent, currentRound)) {
                                    ws.cancel();
                                    break;
                                }
                            }
                        }
                        break;
                    case "ack":
                        if (frame.optInt("round", -1) == currentRound) acknowledgeLocked(frame.optInt("ack", 0));
                        break;
                    case "saved":
                    case "beadReply":
                    case "error":
                        if (pendingBeadRequest != null && pendingBeadRequest.id == frame.optInt("requestId", -1)) {
                            boolean failed = "error".equals(frame.optString("type"));
                            finishBeadRequestLocked(failed ? null : frame,
                                failed ? frame.optString("message", "同步失败，请重试。") : null);
                        }
                        break;
                    case "closed":
                        finishClosed(g, frame.optString("message", "房间已关闭"));
                        break;
                    default:
                        break;
                }
            }
        } catch (org.json.JSONException ignored) { }
    }

    private void socketEnded(RoomTicket t, long g, WebSocket ws, int responseCode) {
        synchronized (stateLock) {
            if (ws != roomSocket || !isCurrentGeneration(g) || terminalGeneration == g) return;
            roomSocket = null;
            socketReady = false;
            finishBeadRequestLocked(null, "联机中断，操作尚未确认。");
            if (responseCode == 401 || responseCode == 403 || responseCode == 410) {
                finishExpired(g, t.beadSessions ? "联机连接已结束，请用原房间码继续拼豆。" : "房间已过期或无权访问");
                return;
            }
            if (!"hockey".equals(t.game) && !socketEstablished && (responseCode == 200 || responseCode == 400 || responseCode == 404
                    || responseCode == 405 || responseCode == 426 || responseCode == 501)) {
                usingSocket = false;
                streaming = true;
                io.execute(() -> runStream(t, g));
                return;
            }
            if ("beads".equals(t.game)) {
                socketInputs.values().removeIf(event -> "beadReact".equals(event.optString("type")));
            } else socketInputs.clear();
            main.post(() -> {
                Listener l = listener;
                if (l != null && isCurrentGeneration(g) && !socketReady) l.onReconnecting();
            });
            long delay = socketBackoff;
            socketBackoff = Math.min(4000L, delay * 2L);
            main.postDelayed(() -> openSocket(t, g), delay);
        }
    }

    private boolean sendSocketInput(JSONObject event, int round) throws org.json.JSONException {
        return sendSocketFrame(new JSONObject().put("type", "input").put("round", round)
            .put("events", new JSONArray().put(event)));
    }

    private boolean sendSocketFrame(JSONObject frame) {
        return roomSocket != null && socketReady && roomSocket.queueSize() < 512 * 1024
            && roomSocket.send(frame.toString());
    }

    private void acknowledgeLocked(int ack) {
        latestAck = Math.max(latestAck, ack);
        socketInputs.keySet().removeIf(seq -> seq <= latestAck);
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
            main.post(() -> {
                Listener l = listener;
                if (l != null && isCurrentGeneration(g) && !streaming) l.onReconnecting();
            });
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
                socketInputs.clear();
                finishBeadRequestLocked(null, "豆板已更换，请重试。");
            }
            currentPhase = obj.optString("phase", currentPhase);
            JSONArray players = obj.optJSONArray("players");
            if (players != null && currentTicket.seat < players.length()) {
                JSONObject me = players.optJSONObject(currentTicket.seat);
                if (me != null) acknowledgeLocked(me.optInt("ack", 0));
            }
            if (!"playing".equals(currentPhase)) {
                clearInputQueueLocked();
                if (!"paused".equals(currentPhase) || !"beads".equals(currentTicket.game)) socketInputs.clear();
            }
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
            socketReady = false;
            clearInputQueueLocked();
            socketInputs.clear();
            finishBeadRequestLocked(null, "房间已关闭，操作尚未确认。");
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
            socketInputs.clear();
            socketReady = false;
            finishBeadRequestLocked(null, "房间已关闭，操作尚未确认。");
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
            if (t == null || terminalGeneration == g || round <= 0 || !canSendInput()) return -1;
            if (usingSocket && socketInputs.size() >= 256) return -1;
            seq = ++nextSeq;
            try {
                copy.put("seq", seq);
                if (usingSocket) {
                    if (!sendSocketInput(copy, round)) return -1;
                    socketInputs.put(seq, copy);
                    return seq;
                }
            } catch (Exception e) {
                postError("输入事件无效");
                return -1;
            }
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
        sendReplay(-1);
    }

    public void sendReplay(int referenceVersion) {
        final RoomTicket t = currentTicket;
        final long g = generation.get();
        final int round = currentRound;
        if (t == null || terminalGeneration == g) return;
        synchronized (stateLock) {
            if (!isCurrentGeneration(g)) return;
            if (usingSocket) {
                try {
                    JSONObject request = new JSONObject().put("type", "replay").put("round", round);
                    if (t.beadWorkshop && referenceVersion >= 0) request.put("referenceVersion", referenceVersion);
                    sendSocketFrame(request);
                }
                catch (org.json.JSONException ignored) { }
                return;
            }
        }
        enqueueInput(() -> {
            if (!isCurrentGeneration(g) || currentTicket != t || terminalGeneration == g) return;
            try {
                JSONObject body = new JSONObject();
                body.put("round", round);
                if (t.beadWorkshop && referenceVersion >= 0) body.put("referenceVersion", referenceVersion);
                postJson(t.serverUrl + "/api/rooms/" + t.code + "/replay", body, t.token);
            } catch (Throwable ignored) {}
        });
    }

    public void saveBeads(int round, int version, BiConsumer<JSONObject, String> callback) {
        beadRequest("save", round, version, new JSONObject(), callback);
    }

    public void fillStarter(int round, int version, Consumer<String> callback) {
        beadRequest("starter-fill", round, version, new JSONObject(), (result, error) -> callback.accept(error));
    }

    public void listBeadSessions(int offset, BiConsumer<JSONObject, String> callback) {
        RoomTicket ticket = currentTicket;
        long g = generation.get();
        if (ticket == null || !ticket.beadSessions) {
            callback.accept(null, "无法读取房间作品。");
            return;
        }
        io.execute(() -> {
            try {
                JSONObject response = postJson(roomUrl(ticket, "sessions"), new JSONObject().put("offset", offset), ticket.token);
                main.post(() -> callback.accept(isCurrentGeneration(g) ? response : null,
                    isCurrentGeneration(g) ? null : "房间已关闭。"));
            } catch (Exception e) {
                main.post(() -> callback.accept(null, "无法读取房间作品，请重试。"));
            }
        });
    }

    public void changeBeadSession(int round, int version, JSONObject selection, Consumer<String> callback) {
        beadRequest("session", round, version, selection, (result, error) -> callback.accept(error));
    }

    public void finishBeadWork(int round, int version, String value, Consumer<String> callback) {
        try {
            beadRequest("finish", round, version, new JSONObject().put("value", value),
                (result, error) -> callback.accept(error));
        } catch (org.json.JSONException e) { callback.accept("无法保存烫豆效果。"); }
    }

    private void beadRequest(String action, int round, int version, JSONObject request,
                             BiConsumer<JSONObject, String> callback) {
        synchronized (stateLock) {
            RoomTicket t = currentTicket;
            long g = generation.get();
            if (t == null || terminalGeneration == g || round < 1 || round != currentRound) {
                main.post(() -> callback.accept(null, "联机尚未同步。"));
                return;
            }
            if (pendingBeadRequest != null) {
                main.post(() -> callback.accept(null, "正在同步作品，请稍后重试。"));
                return;
            }
            int id = ++requestIds;
            pendingBeadRequest = new PendingBeadRequest(id, callback);
            try {
                request.put("type", action).put("requestId", id).put("round", round);
                if (t.beadWorkshop) request.put("referenceVersion", version);
                if (usingSocket) {
                    if (!sendSocketFrame(request)) finishBeadRequestLocked(null, "联机尚未恢复。");
                } else if (!enqueueInput(() -> beadRequestOverHttp(t, g, action, request, id))) {
                    finishBeadRequestLocked(null, "联机操作过多，请稍后重试。");
                }
            } catch (org.json.JSONException e) {
                finishBeadRequestLocked(null, "作品参数无效。");
            }
            main.postDelayed(() -> {
                synchronized (stateLock) {
                    if (pendingBeadRequest != null && pendingBeadRequest.id == id) {
                        finishBeadRequestLocked(null, "同步等待超时，请重试。");
                    }
                }
            }, 8000L);
        }
    }

    private void beadRequestOverHttp(RoomTicket ticket, long g, String action, JSONObject request, int id) {
        try {
            if (!isCurrentGeneration(g)) return;
            JSONObject result = postJson(roomUrl(ticket, action), request, ticket.token);
            synchronized (stateLock) {
                if (pendingBeadRequest != null && pendingBeadRequest.id == id) finishBeadRequestLocked(result, null);
            }
        } catch (Exception e) {
            synchronized (stateLock) {
                if (pendingBeadRequest != null && pendingBeadRequest.id == id) {
                    finishBeadRequestLocked(null, e.getMessage() == null ? "作品同步失败，请重试。" : e.getMessage());
                }
            }
        }
    }

    private void finishBeadRequestLocked(JSONObject result, String message) {
        PendingBeadRequest request = pendingBeadRequest;
        pendingBeadRequest = null;
        if (request != null) main.post(() -> request.callback.accept(result, message));
    }

    public void signBeadWork(int round, int version, String value, Consumer<String> result) {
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
                if (t.beadWorkshop) body.put("referenceVersion", version);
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
            if (roomSocket != null) roomSocket.cancel();
            roomSocket = null;
            usingSocket = false;
            socketReady = false;
            socketInputs.clear();
            finishBeadRequestLocked(null, "操作尚未确认。");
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
