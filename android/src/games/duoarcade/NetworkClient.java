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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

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

        public RoomTicket(String serverUrl, String code, String game, int seat, String token) {
            this.serverUrl = serverUrl;
            this.code = code;
            this.game = game;
            this.seat = seat;
            this.token = token;
        }
    }

    private final ExecutorService io = Executors.newCachedThreadPool();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicInteger seq = new AtomicInteger(0);

    private volatile RoomTicket currentTicket;
    private volatile int currentRound = 1;
    private volatile boolean streaming = false;
    private volatile HttpURLConnection streamConn;
    private volatile Listener listener;

    public RoomTicket getTicket() {
        return currentTicket;
    }

    public boolean isOnline() {
        return currentTicket != null && streaming;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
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
        io.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("game", gameId);
                body.put("password", password == null ? "" : password);
                JSONObject res = postJson(base + "/api/rooms", body, null);
                RoomTicket t = new RoomTicket(base, res.getString("code"), res.getString("game"), res.getInt("seat"), res.getString("token"));
                currentTicket = t;
                currentRound = 1;
                seq.set(0);
                startStream(t);
                main.post(() -> cb.onSuccess(t));
            } catch (Exception e) {
                String msg = e.getMessage() != null ? e.getMessage() : "连接服务器失败";
                main.post(() -> cb.onFailure(msg));
            }
        });
    }

    public void joinRoom(String rawUrl, String password, String code, TicketCallback cb) {
        final String base = normalizeUrl(rawUrl);
        final String cleanCode = code == null ? "" : code.trim().toUpperCase();
        io.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("password", password == null ? "" : password);
                JSONObject res = postJson(base + "/api/rooms/" + cleanCode + "/join", body, null);
                RoomTicket t = new RoomTicket(base, res.getString("code"), res.getString("game"), res.getInt("seat"), res.getString("token"));
                currentTicket = t;
                currentRound = 1;
                seq.set(0);
                startStream(t);
                main.post(() -> cb.onSuccess(t));
            } catch (Exception e) {
                String msg = e.getMessage() != null ? e.getMessage() : "加入房间失败";
                main.post(() -> cb.onFailure(msg));
            }
        });
    }

    private void startStream(RoomTicket t) {
        stopStreamOnly();
        streaming = true;
        io.execute(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(t.serverUrl + "/api/rooms/" + t.code + "/stream");
                conn = (HttpURLConnection) url.openConnection();
                streamConn = conn;
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(0);
                conn.setRequestProperty("Authorization", "Bearer " + t.token);
                int status = conn.getResponseCode();
                if (status != 200) {
                    throw new Exception("流连接失败 (" + status + ")");
                }
                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
                String line;
                while (streaming && (line = reader.readLine()) != null) {
                    if (line.isEmpty()) continue;
                    JSONObject obj = new JSONObject(line);
                    String type = obj.optString("type", "");
                    if ("closed".equals(type)) {
                        String reason = obj.optString("message", "房间已关闭");
                        streaming = false;
                        Listener l = listener;
                        if (l != null) main.post(() -> l.onClosed(reason));
                        break;
                    } else if ("state".equals(type)) {
                        int r = obj.optInt("round", currentRound);
                        if (r != currentRound) {
                            currentRound = r;
                            seq.set(0);
                        }
                        Listener l = listener;
                        if (l != null) l.onState(obj);
                    }
                }
            } catch (Exception e) {
                if (streaming) {
                    streaming = false;
                    String msg = e.getMessage() != null ? e.getMessage() : "连接已断开";
                    Listener l = listener;
                    if (l != null) main.post(() -> l.onError(msg));
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    public void sendEvent(JSONObject event) {
        final RoomTicket t = currentTicket;
        if (t == null || !streaming) return;
        io.execute(() -> {
            try {
                event.put("seq", seq.incrementAndGet());
                JSONObject body = new JSONObject();
                body.put("round", currentRound);
                JSONArray arr = new JSONArray();
                arr.put(event);
                body.put("events", arr);
                postJson(t.serverUrl + "/api/rooms/" + t.code + "/input", body, t.token);
            } catch (Throwable ignored) {}
        });
    }

    public void sendReplay() {
        final RoomTicket t = currentTicket;
        if (t == null) return;
        io.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("round", currentRound);
                postJson(t.serverUrl + "/api/rooms/" + t.code + "/replay", body, t.token);
            } catch (Throwable ignored) {}
        });
    }

    public void leave() {
        final RoomTicket t = currentTicket;
        currentTicket = null;
        stopStreamOnly();
        if (t != null) {
            io.execute(() -> {
                try {
                    postJson(t.serverUrl + "/api/rooms/" + t.code + "/leave", new JSONObject(), t.token);
                } catch (Throwable ignored) {}
            });
        }
    }

    private void stopStreamOnly() {
        streaming = false;
        HttpURLConnection conn = streamConn;
        streamConn = null;
        if (conn != null) {
            io.execute(conn::disconnect);
        }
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
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }
            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (is != null) {
                BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            JSONObject resp = sb.length() > 0 ? new JSONObject(sb.toString()) : new JSONObject();
            if (code < 200 || code >= 300) {
                throw new Exception(resp.optString("error", "请求失败 (" + code + ")"));
            }
            return resp;
        } finally {
            conn.disconnect();
        }
    }
}
