package games.duoarcade;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.widget.Toast;
import org.json.JSONObject;
import java.io.InputStream;

public final class ArcadeActivity extends Activity implements GameView.HostCallback {
    private static final int REQ_PICK_PHOTO = 1001;
    private static final String PREF_SERVER = "server";
    private static final String PREF_PASS = "password";
    private static final String DEFAULT_SERVER = "https://game.bloomyeon.site";

    private SharedPreferences prefs;
    private FrameLayout root;
    private Haptics haptics;
    private SoundEngine sound;
    private NetworkClient network;

    private LobbyView lobbyView;
    private GameView activeGame;
    private BeadStudioView beadStudio;
    private boolean returnToLobbyAfterStudio;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("arcade", Context.MODE_PRIVATE);
        haptics = new Haptics(this);
        sound = new SoundEngine();
        network = new NetworkClient();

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
            public void onOpenBeadWorkshop() {
                onOpenBeadStudio(null);
            }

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
    public void onOpenBeadStudio(JSONObject artwork) {
        if (beadStudio != null) return;
        beadStudio = new BeadStudioView(this, prefs.getString(PREF_SERVER, DEFAULT_SERVER),
            prefs.getString(PREF_PASS, ""), artwork, this::closeBeadStudio);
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
    public void onRequestPhotoPick() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        startActivityForResult(intent, REQ_PICK_PHOTO);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (beadStudio != null && beadStudio.onPickerResult(requestCode, resultCode, data)) return;
        if (requestCode == REQ_PICK_PHOTO && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try (InputStream is = getContentResolver().openInputStream(uri)) {
                Bitmap bmp = BitmapFactory.decodeStream(is);
                if (bmp != null && activeGame != null) {
                    activeGame.onPhotoSelected(bmp);
                }
            } catch (Throwable t) {
                onToast("读取照片失败: " + t.getMessage());
            }
        }
    }

    @Override
    public void onToast(String message) {
        runOnUiThread(() -> Toast.makeText(ArcadeActivity.this, message, Toast.LENGTH_SHORT).show());
    }
}
