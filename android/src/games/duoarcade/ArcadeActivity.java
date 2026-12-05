package games.duoarcade;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.widget.Toast;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ArcadeActivity extends Activity implements GameView.HostCallback {
    private static final String PREF_SERVER = "server";
    private static final String PREF_PASS = "password";
    private static final String PREF_ROOM_PRESET_VERSION = "production_room_preset_version";
    private static final String DEFAULT_SERVER = "https://game.bloomyeon.site";
    private static final int SAVE_SNAPSHOT = 1004;
    private final ExecutorService snapshotExports = Executors.newSingleThreadExecutor();

    private SharedPreferences prefs;
    private FrameLayout root;
    private Haptics haptics;
    private SoundEngine sound;
    private NetworkClient network;

    private LobbyView lobbyView;
    private GameView activeGame;
    private BeadStudioView beadStudio;
    private boolean returnToLobbyAfterStudio;
    private boolean snapshotExporting;
    private JSONObject pendingSnapshot;
    private String pendingProgressNotice;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("arcade", Context.MODE_PRIVATE);
        applyProductionRoomPreset();
        haptics = new Haptics(this);
        sound = new SoundEngine();
        network = new NetworkClient(this);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(12, 17, 30));
        setContentView(root);
        immerse();

        showLobby();
    }

    @Override
    protected void onResume() {
        super.onResume();
        immerse();
        if (beadStudio != null) beadStudio.onResume();
        else if (activeGame != null) activeGame.startLoop();
    }

    @Override
    protected void onPause() {
        if (beadStudio != null) beadStudio.onPause();
        if (activeGame != null) activeGame.stopLoop();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        removeBeadStudio();
        if (activeGame != null) activeGame.onDestroy();
        if (network != null) network.leave();
        if (sound != null) sound.release();
        snapshotExports.shutdown();
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) immerse();
    }

    @Override
    public void onBackPressed() {
        if (beadStudio != null) {
            beadStudio.goBackInStudio();
        } else if (activeGame != null) {
            onExitGame();
        } else {
            super.onBackPressed();
        }
    }

    private void immerse() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.systemBars());
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            );
        }
    }

    private void showLobby() {
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
        if (activeGame != null) {
            activeGame.onDestroy();
            root.removeView(activeGame);
            activeGame = null;
        }
        network.setListener(null);
        network.leave();

        // On a real phone, 127.0.0.1 is the phone itself, not the host computer.
        String savedUrl = prefs.getString(PREF_SERVER, DEFAULT_SERVER);
        String savedPass = prefs.getString(PREF_PASS, "");

        root.removeAllViews();
        lobbyView = new LobbyView(this, haptics, savedUrl, savedPass, new LobbyView.Callback() {
            @Override
            public void onStartSolo(String gameId) {
                launchGame(gameId, false);
            }

            @Override
            public void onCreateOnline(String gameId, String serverUrl, String password) {
                saveConfig(serverUrl, password);
                onToast("正在创建联机房间…");
                network.createRoom(serverUrl, password, gameId, new NetworkClient.TicketCallback() {
                    @Override
                    public void onSuccess(NetworkClient.RoomTicket ticket) {
                        launchGame(ticket.game, true);
                        showInvite(ticket);
                    }

                    @Override
                    public void onFailure(String error) {
                        onToast("建房失败: " + error);
                    }
                });
            }

            @Override
            public void onJoinOnline(String serverUrl, String password, String roomCode) {
                saveConfig(serverUrl, password);
                onToast("正在加入房间 " + roomCode + "…");
                network.joinRoom(serverUrl, password, roomCode, new NetworkClient.TicketCallback() {
                    @Override
                    public void onSuccess(NetworkClient.RoomTicket ticket) {
                        if (!supportsNativeGame(ticket.game)) {
                            network.leave();
                            new AlertDialog.Builder(ArcadeActivity.this)
                                .setTitle("此游戏仅支持网页端")
                                .setMessage("当前 APK 暂不支持这个游戏。请双方使用网页端重新建房；本次加入的房间已关闭。")
                                .setPositiveButton("知道了", null).show();
                            return;
                        }
                        onToast("已加入房间 " + ticket.code + "！");
                        launchGame(ticket.game, true);
                    }

                    @Override
                    public void onFailure(String error) {
                        onToast("加入失败: " + error);
                    }
                });
            }

            @Override
            public void onSaveServerConfig(String serverUrl, String password) {
                saveConfig(serverUrl, password);
                onToast("服务器设置已保存");
            }
        });
        root.addView(lobbyView, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        immerse();
    }

    private void saveConfig(String url, String pass) {
        prefs.edit().putString(PREF_SERVER, url).putString(PREF_PASS, pass).apply();
    }

    private void applyProductionRoomPreset() {
        String server = NetworkClient.normalizeUrl(prefs.getString(PREF_SERVER, DEFAULT_SERVER));
        if (!DEFAULT_SERVER.equalsIgnoreCase(server)) return;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                getAssets().open("production-room.json"), StandardCharsets.UTF_8))) {
            JSONObject preset = new JSONObject(reader.readLine());
            String version = preset.getString("version");
            String password = preset.getString("password");
            if (password.isEmpty() || version.equals(prefs.getString(PREF_ROOM_PRESET_VERSION, ""))) return;
            prefs.edit()
                .putString(PREF_SERVER, DEFAULT_SERVER)
                .putString(PREF_PASS, password)
                .putString(PREF_ROOM_PRESET_VERSION, version)
                .apply();
        } catch (IOException | JSONException ignored) {
            // A build can omit the production room preset.
        }
    }

    private boolean supportsNativeGame(String gameId) {
        return "hockey".equals(gameId) || "pool".equals(gameId)
            || "carry".equals(gameId) || "beads".equals(gameId);
    }

    private void showInvite(NetworkClient.RoomTicket ticket) {
        new AlertDialog.Builder(this)
            .setTitle("房间已创建")
            .setMessage("邀请码：" + ticket.code + "\n请把邀请码和服务器地址发给搭档；双方使用相同的双人口令。")
            .setPositiveButton("复制邀请码", (dialog, which) -> {
                ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                clipboard.setPrimaryClip(ClipData.newPlainText("邀请码", ticket.code));
                onToast("邀请码已复制");
            })
            .setNegativeButton("继续等待", null)
            .show();
    }

    private void launchGame(String gameId, boolean online) {
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        removeBeadStudio();
        returnToLobbyAfterStudio = false;
        root.removeAllViews();
        NetworkClient net = online ? network : null;
        if ("hockey".equals(gameId)) {
            activeGame = new HockeyGameView(this, haptics, sound, net, this);
        } else if ("pool".equals(gameId)) {
            activeGame = new PoolGameView(this, haptics, sound, net, this);
        } else if ("carry".equals(gameId)) {
            activeGame = new CarryGameView(this, haptics, sound, net, this);
        } else {
            activeGame = new BeadsGameView(this, haptics, sound, net, this);
        }

        if (online) {
            NetworkClient.RoomTicket ticket = network.getTicket();
            if (ticket != null) activeGame.setRoomStatus(ticket.code, "waiting");
            network.setListener(new NetworkClient.Listener() {
                @Override
                public void onState(JSONObject snapshot) {
                    GameView g = activeGame;
                    if (g != null) {
                        g.setRoomStatus(snapshot.optString("code", ""), snapshot.optString("phase", ""));
                        g.onServerSnapshot(snapshot);
                        JSONObject state = snapshot.optJSONObject("state");
                        if (beadStudio != null && state != null) {
                            if (beadStudio.isOldWork(snapshot.optInt("round"), state)) closeBeadStudio();
                            else beadStudio.updateWork(state.optJSONArray("signatures"), state.optString("finish", "raw"));
                        }
                    }
                }

                @Override
                public void onClosed(String reason) {
                    onToast(reason);
                    onExitGame();
                }

                @Override
                public void onError(String message) {
                    onToast("网络断开: " + message);
                }

                @Override
                public void onReconnecting() {
                    NetworkClient.RoomTicket ticket = network.getTicket();
                    if (activeGame != null && ticket != null) activeGame.setRoomStatus(ticket.code, "reconnecting");
                }
            });
        }

        root.addView(activeGame, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        activeGame.startLoop();
        immerse();
    }

    @Override
    public void onExitGame() {
        runOnUiThread(() -> {
            if (beadStudio != null) returnToLobbyAfterStudio = true;
            else showLobby();
        });
    }

    @Override
    public void onChooseBeadReference() {
        if (!(activeGame instanceof BeadsGameView) || beadStudio != null) return;
        BeadsGameView game = (BeadsGameView) activeGame;
        int version = game.referenceVersion();
        int round = game.serverRound();
        if (game.hasRoomWorks()) {
            BeadStudioView.RoomWorks works = new BeadStudioView.RoomWorks() {
                public void list(int offset, BiConsumer<JSONObject, String> callback) {
                    network.listBeadSessions(offset, callback);
                }

                public void open(String id, Consumer<String> callback) {
                    changeRoomWork(game, round, version, "id", id, callback);
                }
            };
            openBeadStudio(null, (reference, callback) ->
                changeRoomWork(game, round, version, "reference", reference, callback), works, null, null, null);
            return;
        }
        Runnable choose = () -> {
            if (activeGame == game) openBeadStudio(null, (reference, callback) ->
                callback.accept(game.replaceReference(version, reference)), null, null, null, null);
        };
        if (game.hasBeadsPlaced()) {
            new AlertDialog.Builder(this).setTitle("更换参考图？")
                .setMessage("应用新图后，本局已放的豆子会清空。")
                .setNegativeButton("继续拼", null)
                .setPositiveButton("换参考图", (dialog, which) -> choose.run()).show();
        } else choose.run();
    }

    private void changeRoomWork(BeadsGameView game, int round, int version, String key, Object value,
                                Consumer<String> callback) {
        if (activeGame != game || game.serverRound() != round || game.referenceVersion() != version) {
            callback.accept("房间已切换豆板，请打开当前作品后重试。");
            return;
        }
        try {
            network.changeBeadSession(round, version, new JSONObject().put(key, value), callback);
        } catch (JSONException e) { callback.accept("无法读取作品。"); }
    }

    @Override
    public void onOpenBeadStudio(JSONObject artwork) {
        int round = artwork.optInt("round", -1);
        int version = artwork.optInt("referenceVersion", -1);
        BeadsGameView game = (BeadsGameView) activeGame;
        boolean roomWorks = game.hasRoomWorks();
        BiConsumer<String, Consumer<String>> finish = null;
        if (roomWorks) finish = (value, callback) -> network.finishBeadWork(round, version, value, callback);
        else if (round < 1) finish = (value, callback) -> { game.setLocalFinish(value); callback.accept(null); };
        openBeadStudio(artwork, null, null, round >= 1
            ? (value, callback) -> network.signBeadWork(round, version, value, callback) : null, finish,
            roomWorks ? () -> { closeBeadStudio(); onChooseBeadReference(); } : null);
    }

    @Override
    public void onSaveBeadSnapshot(JSONObject artwork, String progressNotice) {
        if (snapshotExporting || isDestroyed()) return;
        snapshotExporting = true;
        String name = "DuoBeads_Snapshot_" + System.currentTimeMillis() + ".png";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exportSnapshot(artwork, progressNotice, name, null);
            return;
        }
        pendingSnapshot = artwork;
        pendingProgressNotice = progressNotice;
        Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/png").putExtra(Intent.EXTRA_TITLE, name);
        try {
            startActivityForResult(save, SAVE_SNAPSHOT);
        } catch (ActivityNotFoundException e) {
            finishSnapshotExport("设备暂时无法打开保存位置", progressNotice);
        }
    }

    private void exportSnapshot(JSONObject artwork, String progressNotice, String name, Uri uri) {
        snapshotExports.execute(() -> {
            String message;
            try {
                if (uri == null) {
                    BeadImageExport.saveToGallery(this, name, output -> BeadImageExport.writeSnapshot(artwork, output));
                    message = "快照已保存到相册";
                } else {
                    try (OutputStream output = getContentResolver().openOutputStream(uri)) {
                        if (output == null) throw new IOException("文件无法写入");
                        BeadImageExport.writeSnapshot(artwork, output);
                    }
                    message = "快照已保存";
                }
            } catch (IOException | RuntimeException e) {
                message = "无法保存快照，请重试";
            }
            String result = message;
            runOnUiThread(() -> finishSnapshotExport(result, progressNotice));
        });
    }

    private void finishSnapshotExport(String message, String progressNotice) {
        snapshotExporting = false;
        pendingSnapshot = null;
        pendingProgressNotice = null;
        if (progressNotice != null) onToast(message + " · " + progressNotice);
        else onToast(message);
    }

    private void openBeadStudio(JSONObject artwork, BiConsumer<JSONObject, Consumer<String>> reference,
                                BeadStudioView.RoomWorks works, BiConsumer<String, Consumer<String>> sign,
                                BiConsumer<String, Consumer<String>> finish, Runnable choose) {
        if (beadStudio != null) return;
        beadStudio = new BeadStudioView(this, prefs.getString(PREF_SERVER, DEFAULT_SERVER),
            prefs.getString(PREF_PASS, ""), artwork, this::closeBeadStudio, reference, works, sign, finish, choose);
        if (activeGame != null) {
            activeGame.stopLoop();
            activeGame.setVisibility(View.INVISIBLE);
        } else if (lobbyView != null) lobbyView.setVisibility(View.INVISIBLE);
        root.addView(beadStudio, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private void removeBeadStudio() {
        if (beadStudio == null) return;
        BeadStudioView studio = beadStudio;
        beadStudio = null;
        root.removeView(studio);
        studio.release();
    }

    private void closeBeadStudio() {
        if (beadStudio == null) return;
        removeBeadStudio();
        if (returnToLobbyAfterStudio) {
            returnToLobbyAfterStudio = false;
            showLobby();
        } else if (activeGame != null) {
            activeGame.setVisibility(View.VISIBLE);
            activeGame.startLoop();
        } else if (lobbyView != null) lobbyView.setVisibility(View.VISIBLE);
        immerse();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == SAVE_SNAPSHOT && pendingSnapshot != null) {
            Uri uri = data == null ? null : data.getData();
            if (resultCode == RESULT_OK && uri != null) exportSnapshot(pendingSnapshot, pendingProgressNotice, null, uri);
            else finishSnapshotExport("已取消保存图片", pendingProgressNotice);
            return;
        }
        if (beadStudio != null) beadStudio.onPickerResult(requestCode, resultCode, data);
    }

    @Override
    public void onToast(String message) {
        runOnUiThread(() -> Toast.makeText(ArcadeActivity.this, message, Toast.LENGTH_SHORT).show());
    }
}
