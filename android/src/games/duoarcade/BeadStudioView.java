package games.duoarcade;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

public final class BeadStudioView extends WebView {
    private static final int PICK_IMAGE = 1002;
    private static final int SAVE_IMAGE = 1003;
    private static final int MAX_IMAGE = 8 * 1024 * 1024;
    private static final String ASSET_HOST = "appassets.androidplatform.net";
    private static final String ASSET_PREFIX = "/bead-workshop/";

    private final Activity activity;
    private final String server;
    private final String password;
    private final String artwork;
    private final Runnable onClose;
    private final BiConsumer<JSONObject, Consumer<String>> onReference;
    private final BiConsumer<String, Consumer<String>> onSign;
    private final BiConsumer<String, Consumer<String>> onFinish;
    private final RoomWorks roomWorks;
    private final Runnable onChooseReference;
    private final int workRound;
    private final int workVersion;
    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private final AtomicReference<ImageRequest> generating = new AtomicReference<>();
    private ValueCallback<Uri[]> photoChooser;
    private SaveRequest pendingSave;
    private volatile String latestSignatures = "[]";
    private volatile String latestFinish = "raw";
    private volatile boolean closed;

    private static final class ImageRequest {
        final int id;
        volatile HttpURLConnection connection;

        ImageRequest(int id) { this.id = id; }

        void cancel() {
            HttpURLConnection active = connection;
            if (active != null) active.disconnect();
        }
    }

    private static final class SaveRequest {
        final int id;
        final byte[] bytes;

        SaveRequest(int id, byte[] bytes) {
            this.id = id;
            this.bytes = bytes;
        }
    }

    interface RoomWorks {
        void list(int offset, BiConsumer<JSONObject, String> callback);
        void open(String id, Consumer<String> callback);
    }

    public BeadStudioView(Activity activity, String server, String password, JSONObject artwork, Runnable onClose,
                          BiConsumer<JSONObject, Consumer<String>> onReference, RoomWorks roomWorks,
                          BiConsumer<String, Consumer<String>> onSign, BiConsumer<String, Consumer<String>> onFinish,
                          Runnable onChooseReference) {
        super(activity);
        this.activity = activity;
        this.server = NetworkClient.normalizeUrl(server);
        this.password = password;
        this.artwork = artwork == null ? "null" : artwork.toString();
        this.onClose = onClose;
        this.onReference = onReference;
        this.onSign = onSign;
        this.onFinish = onFinish;
        this.roomWorks = roomWorks;
        this.onChooseReference = onChooseReference;
        this.workRound = artwork == null ? -1 : artwork.optInt("round", -1);
        this.workVersion = artwork == null ? -1 : artwork.optInt("referenceVersion", -1);
        if (artwork != null) {
            JSONArray signatures = artwork.optJSONArray("signatures");
            if (signatures != null) latestSignatures = signatures.toString();
            latestFinish = artwork.optString("finish", "raw");
        }

        WebSettings settings = getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        addJavascriptInterface(new Bridge(), "BeadWorkshop");
        setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) { return true; }
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return openAsset(request.getUrl());
            }
        });
        setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (photoChooser != null) photoChooser.onReceiveValue(null);
                photoChooser = callback;
                Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
                try { activity.startActivityForResult(pick, PICK_IMAGE); }
                catch (ActivityNotFoundException e) {
                    photoChooser = null;
                    callback.onReceiveValue(null);
                }
                return true;
            }
        });
        loadUrl("https://" + ASSET_HOST + ASSET_PREFIX + "index.html");
    }

    private WebResourceResponse openAsset(Uri url) {
        String file = url.getLastPathSegment();
        if ("https".equals(url.getScheme()) && ASSET_HOST.equals(url.getHost()) && url.getPort() == -1
                && file != null && file.matches("[a-z-]+\\.(html|css|js)") && (ASSET_PREFIX + file).equals(url.getPath())) {
            String mime = file.endsWith(".html") ? "text/html" : file.endsWith(".css") ? "text/css" : "text/javascript";
            try {
                return new WebResourceResponse(mime, "UTF-8", activity.getAssets().open("bead-workshop/" + file));
            } catch (IOException ignored) { }
        }
        return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found",
            Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
    }

    public boolean onPickerResult(int request, int result, Intent data) {
        if (request == PICK_IMAGE) {
            ValueCallback<Uri[]> callback = photoChooser;
            photoChooser = null;
            if (callback != null) callback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data));
            return true;
        }
        if (request != SAVE_IMAGE) return false;
        SaveRequest save = pendingSave;
        pendingSave = null;
        if (save == null) return true;
        Uri uri = data == null ? null : data.getData();
        if (result != Activity.RESULT_OK || uri == null) reply(save.id, false, null);
        else io.execute(() -> {
            try (OutputStream stream = activity.getContentResolver().openOutputStream(uri)) {
                if (stream == null) throw new IOException("文件无法写入");
                stream.write(save.bytes);
            } catch (IOException | SecurityException e) {
                reply(save.id, null, "无法保存图片，请选其他位置。");
                return;
            }
            reply(save.id, "file", null);
        });
        return true;
    }

    public void goBackInStudio() {
        if (!closed) onClose.run();
    }

    boolean isOldWork(int round, JSONObject state) {
        return workRound >= 1 && (workRound != round || workVersion != state.optInt("referenceVersion", 0));
    }

    public void updateWork(JSONArray signatures, String finish) {
        if (!closed && onSign != null && signatures != null) {
            String updated = signatures.toString();
            if (!latestSignatures.equals(updated)) {
                latestSignatures = updated;
                evaluateJavascript("window.beadWorkshopSignatures?.(" + updated + ")", null);
            }
        }
        if (!closed && onFinish != null && !latestFinish.equals(finish)) {
            latestFinish = finish;
            evaluateJavascript("window.beadWorkshopFinish?.(" + JSONObject.quote(finish) + ")", null);
        }
    }

    public void release() {
        closed = true;
        if (photoChooser != null) photoChooser.onReceiveValue(null);
        photoChooser = null;
        pendingSave = null;
        ImageRequest active = generating.getAndSet(null);
        if (active != null) active.cancel();
        io.shutdown();
        removeJavascriptInterface("BeadWorkshop");
        stopLoading();
        destroy();
    }

    private void reply(int id, Object value, String error) {
        JSONArray args = new JSONArray().put(id).put(value == null ? JSONObject.NULL : value)
            .put(error == null ? JSONObject.NULL : error);
        activity.runOnUiThread(() -> {
            if (!closed) evaluateJavascript("window.beadWorkshopReply.apply(null," + args + ")", null);
        });
    }

    private HttpURLConnection connect(String path, int timeout) throws IOException {
        if (server.isEmpty()) throw new IOException("请先在大厅配置联机服务器");
        URL url = new URL(server + path);
        String scheme = url.getProtocol();
        if ((!("http".equals(scheme) || "https".equals(scheme))) || url.getHost().isEmpty()
                || url.getUserInfo() != null || url.getRef() != null || url.getQuery() != null) throw new IOException("服务器地址无效");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(timeout);
        return connection;
    }

    private static byte[] read(InputStream input, int limit) throws IOException {
        if (input == null) return new byte[0];
        try (InputStream stream = input; ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = stream.read(buffer)) != -1) {
                if (bytes.size() + count > limit) throw new IOException("图片内容过大");
                bytes.write(buffer, 0, count);
            }
            return bytes.toByteArray();
        }
    }

    private void generate(ImageRequest request, String json) {
        HttpURLConnection connection = null;
        try {
            if (generating.get() != request) return;
            JSONObject body = new JSONObject(json);
            if (body.optString("password").isEmpty()) body.put("password", password);
            connection = connect("/api/beads/generate", 120000);
            request.connection = connection;
            if (generating.get() != request) return;
            byte[] encoded = body.toString().getBytes(StandardCharsets.UTF_8);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(encoded.length);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream output = connection.getOutputStream()) { output.write(encoded); }
            if (connection.getResponseCode() != 200) {
                byte[] error = read(connection.getErrorStream(), 32768);
                String message = error.length == 0 ? "生图失败，请再试一次。"
                    : new JSONObject(new String(error, StandardCharsets.UTF_8)).optString("error", "生图失败，请再试一次。");
                if (generating.get() == request) reply(request.id, null, message);
                return;
            }
            String type = connection.getContentType();
            if (!("image/jpeg".equals(type) || "image/png".equals(type) || "image/webp".equals(type))) throw new IOException("生图服务返回格式异常");
            byte[] picture = read(connection.getInputStream(), MAX_IMAGE);
            if (generating.get() == request) reply(request.id, new JSONObject().put("type", type)
                .put("base64", Base64.encodeToString(picture, Base64.NO_WRAP)), null);
        } catch (Exception e) {
            if (generating.get() == request) reply(request.id, null, "生图服务连接失败，请稍后再试。");
        } finally {
            generating.compareAndSet(request, null);
            if (connection != null) connection.disconnect();
        }
    }

    private void saveToGallery(int id, byte[] bytes) {
        try {
            BeadImageExport.saveToGallery(activity, "DuoBeads_" + System.currentTimeMillis() + ".png",
                output -> output.write(bytes));
            reply(id, "gallery", null);
        } catch (IOException | RuntimeException e) {
            reply(id, null, "无法保存到手机相册，请检查可用空间后重试。");
        }
    }

    public final class Bridge {
        @JavascriptInterface public String artwork() { return artwork; }
        @JavascriptInterface public String signatures() { return latestSignatures; }
        @JavascriptInterface public String finishStyle() { return latestFinish; }
        @JavascriptInterface public boolean hasRoomWorks() { return roomWorks != null; }
        @JavascriptInterface public boolean sharesFinish() { return onFinish != null; }
        @JavascriptInterface public boolean canChooseReference() { return onChooseReference != null; }
        @JavascriptInterface public void close() { activity.runOnUiThread(onClose); }
        @JavascriptInterface public void chooseReference() {
            if (onChooseReference != null) activity.runOnUiThread(onChooseReference);
        }

        @JavascriptInterface public void generate(int id, String json) {
            if (closed || onReference == null) return;
            if (json.length() > 1100000) { reply(id, null, "参考照片太大。"); return; }
            ImageRequest request = new ImageRequest(id);
            ImageRequest previous = generating.getAndSet(request);
            if (previous != null) previous.cancel();
            io.execute(() -> BeadStudioView.this.generate(request, json));
        }

        @JavascriptInterface public void useReference(int id, String json) {
            if (onReference == null || json.length() > 32768) { reply(id, null, "无法读取参考图。"); return; }
            activity.runOnUiThread(() -> {
                if (closed) return;
                try {
                    onReference.accept(new JSONObject(json), error -> finishChoosing(id, error));
                } catch (Exception e) { reply(id, null, "无法读取参考图。"); }
            });
        }

        @JavascriptInterface public void listWorks(int id, int offset) {
            if (roomWorks == null) { reply(id, null, "无法读取房间作品。"); return; }
            activity.runOnUiThread(() -> {
                if (!closed) roomWorks.list(offset, (value, error) -> reply(id, value, error));
            });
        }

        @JavascriptInterface public void openWork(int id, String workId) {
            if (roomWorks == null || workId.length() > 40) { reply(id, null, "找不到这张作品。"); return; }
            activity.runOnUiThread(() -> {
                if (!closed) roomWorks.open(workId, error -> finishChoosing(id, error));
            });
        }

        @JavascriptInterface public void finish(int id, String value) {
            if (onFinish == null || value.length() > 12) { reply(id, null, "无法同步烫豆效果。"); return; }
            activity.runOnUiThread(() -> {
                if (!closed) onFinish.accept(value, error -> reply(id, error == null, error));
            });
        }

        @JavascriptInterface public void sign(int id, String value) {
            if (onSign == null || value.length() > 16) { reply(id, null, "无法同步签名。"); return; }
            activity.runOnUiThread(() -> {
                if (!closed) onSign.accept(value, error -> reply(id, error == null, error));
            });
        }

        @JavascriptInterface public void save(int id, String base64) {
            if (onReference != null || base64.length() > MAX_IMAGE * 2) { reply(id, null, "图片大小无法保存。"); return; }
            byte[] bytes;
            try { bytes = Base64.decode(base64, Base64.DEFAULT); }
            catch (IllegalArgumentException e) { reply(id, null, "图片读取失败。"); return; }
            if (bytes.length == 0 || bytes.length > MAX_IMAGE) { reply(id, null, "图片大小无法保存。"); return; }
            activity.runOnUiThread(() -> {
                if (closed) return;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    io.execute(() -> saveToGallery(id, bytes));
                    return;
                }
                if (pendingSave != null) { reply(id, null, "请先完成上一张图片的保存。"); return; }
                pendingSave = new SaveRequest(id, bytes);
                Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("image/png").putExtra(Intent.EXTRA_TITLE, "duo-beads.png");
                try { activity.startActivityForResult(save, SAVE_IMAGE); }
                catch (ActivityNotFoundException e) {
                    pendingSave = null;
                    reply(id, null, "设备暂时无法打开保存位置。");
                }
            });
        }
    }

    private void finishChoosing(int id, String error) {
        if (closed) return;
        if (error == null) onClose.run();
        else reply(id, null, error);
    }
}
