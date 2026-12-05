package games.duoarcade;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public final class LobbyView extends FrameLayout {
    public interface Callback {
        void onOpenBeadWorkshop();
        void onStartSolo(String gameId);
        void onCreateOnline(String gameId, String serverUrl, String password);
        void onJoinOnline(String serverUrl, String password, String roomCode);
        void onSaveServerConfig(String serverUrl, String password);
    }

    private static final int BG = Color.rgb(12, 17, 30);
    private static final int CARD = Color.rgb(22, 31, 49);
    private static final int CARD_STROKE = Color.rgb(46, 62, 92);
    private static final int TEXT_PRIMARY = Color.WHITE;
    private static final int TEXT_MUTED = Color.rgb(159, 177, 204);

    private final float dp;
    private final Callback callback;
    private final Haptics haptics;
    private String serverUrl;
    private String password;
    private TextView serverStatusLabel;

    public LobbyView(Context context, Haptics haptics, String initialServer, String initialPassword, Callback callback) {
        super(context);
        this.dp = context.getResources().getDisplayMetrics().density;
        this.haptics = haptics;
        this.serverUrl = initialServer;
        this.password = initialPassword;
        this.callback = callback;
        setBackgroundColor(BG);
        buildUi(context);
    }

    private int dp(int v) {
        return Math.round(v * dp);
    }

    private GradientDrawable box(int fill, int stroke, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (stroke != 0) d.setStroke(Math.max(1, dp(1)), stroke);
        return d;
    }

    private void buildUi(Context ctx) {
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(12), dp(18), dp(12));

        // Top Header Bar
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, dp(10));

        LinearLayout titleCol = new LinearLayout(ctx);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(ctx);
        title.setText("双人街机厅");
        title.setTextSize(22);
        title.setTextColor(TEXT_PRIMARY);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(title);

        serverStatusLabel = new TextView(ctx);
        serverStatusLabel.setTextSize(11);
        serverStatusLabel.setTextColor(TEXT_MUTED);
        updateServerLabel();
        titleCol.addView(serverStatusLabel);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        Button btnJoin = makePillButton(ctx, "输入房间码加入", Color.rgb(34, 49, 77), Color.rgb(132, 188, 255));
        btnJoin.setOnClickListener(v -> {
            haptics.tick();
            showJoinDialog(ctx);
        });
        LinearLayout.LayoutParams joinLp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(36));
        joinLp.rightMargin = dp(8);
        header.addView(btnJoin, joinLp);

        Button btnServer = makePillButton(ctx, "联机设置", Color.rgb(34, 49, 77), Color.rgb(207, 247, 148));
        btnServer.setOnClickListener(v -> {
            haptics.tick();
            showServerDialog(ctx);
        });
        header.addView(btnServer, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(36)));

        root.addView(header);

        // Scrollable 2x2 Grid of 4 Flagship Games
        ScrollView scroll = new ScrollView(ctx);
        scroll.setFillViewport(true);
        LinearLayout grid = new LinearLayout(ctx);
        grid.setOrientation(LinearLayout.VERTICAL);

        LinearLayout row1 = new LinearLayout(ctx);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.addView(makeGameCard(ctx, "beads", "拼豆工坊", "照片转像素 · 裁切和画框 · 高清海报与 CP 头像",
            Color.rgb(247, 144, 198), "合作创作"), cardLp(true));
        row1.addView(makeGameCard(ctx, "hockey", "霓虹气垫球", "1:1 触控球槌 · 震动打击感 · 粒子光尾对决",
            Color.rgb(92, 204, 255), "双人对战"), cardLp(false));
        LinearLayout.LayoutParams r1Lp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
        r1Lp.bottomMargin = dp(10);
        grid.addView(row1, r1Lp);

        LinearLayout row2 = new LinearLayout(ctx);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.addView(makeGameCard(ctx, "carry", "双人抬棺", "物理浮空摇摆 · 灵动步伐 · 障碍交互体验",
            Color.rgb(184, 166, 255), "双人合作"), cardLp(true));
        row2.addView(makeGameCard(ctx, "pool", "台球大师", "全程射线幽灵球 · 拉杆蓄力 · 真实撞击",
            Color.rgb(98, 224, 166), "双人对战"), cardLp(false));
        LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
        grid.addView(row2, r2Lp);

        scroll.addView(grid, new ScrollView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        root.addView(scroll, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));
        addView(root, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private LinearLayout.LayoutParams cardLp(boolean isLeft) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
        if (isLeft) lp.rightMargin = dp(10);
        return lp;
    }

    private View makeGameCard(Context ctx, String gameId, String name, String desc, int accent, String tag) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setBackground(box(CARD, CARD_STROKE, 14));

        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        View dot = new View(ctx);
        dot.setBackground(box(accent, 0, 5));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(10), dp(10));
        dotLp.rightMargin = dp(8);
        top.addView(dot, dotLp);

        TextView tvName = new TextView(ctx);
        tvName.setText(name);
        tvName.setTextSize(17);
        tvName.setTextColor(TEXT_PRIMARY);
        tvName.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(tvName, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        TextView tvTag = new TextView(ctx);
        tvTag.setText(tag);
        tvTag.setTextSize(11);
        tvTag.setTextColor(accent);
        tvTag.setPadding(dp(8), dp(2), dp(8), dp(2));
        tvTag.setBackground(box(Color.argb(35, Color.red(accent), Color.green(accent), Color.blue(accent)), 0, 10));
        top.addView(tvTag);

        card.addView(top);

        TextView tvDesc = new TextView(ctx);
        tvDesc.setText(desc);
        tvDesc.setTextSize(12);
        tvDesc.setTextColor(TEXT_MUTED);
        tvDesc.setPadding(0, dp(6), 0, dp(10));
        card.addView(tvDesc, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout actions = new LinearLayout(ctx);
        actions.setOrientation(LinearLayout.HORIZONTAL);

        boolean beads = "beads".equals(gameId);
        if (beads) {
            Button create = makePillButton(ctx, "照片创作", accent, Color.rgb(12, 18, 28));
            create.setOnClickListener(v -> {
                haptics.tick();
                callback.onOpenBeadWorkshop();
            });
            LinearLayout.LayoutParams createLp = new LinearLayout.LayoutParams(0, dp(36), 1.25f);
            createLp.rightMargin = dp(6);
            actions.addView(create, createLp);
        }
        Button btnSolo = makePillButton(ctx, beads ? "单人练习" : "立即开玩", beads ? Color.rgb(34, 46, 70) : accent,
            beads ? TEXT_PRIMARY : Color.rgb(12, 18, 28));
        btnSolo.setOnClickListener(v -> {
            haptics.tick();
            callback.onStartSolo(gameId);
        });
        LinearLayout.LayoutParams soloLp = new LinearLayout.LayoutParams(0, dp(36), 1.2f);
        soloLp.rightMargin = dp(beads ? 6 : 8);
        actions.addView(btnSolo, soloLp);

        Button btnOnline = makePillButton(ctx, "双人建房", Color.rgb(34, 46, 70), TEXT_PRIMARY);
        btnOnline.setOnClickListener(v -> {
            haptics.tick();
            callback.onCreateOnline(gameId, serverUrl, password);
        });
        actions.addView(btnOnline, new LinearLayout.LayoutParams(0, dp(36), 1f));

        card.addView(actions);
        return card;
    }

    private Button makePillButton(Context ctx, String label, int bg, int fg) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(12);
        b.setTextColor(fg);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(12), 0, dp(12), 0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setBackground(box(bg, 0, 10));
        return b;
    }

    private void updateServerLabel() {
        String host;
        if (serverUrl == null || serverUrl.isEmpty()) {
            host = "未配置服务器 · 可直接单人开玩，联机请先设置";
        } else if (serverUrl.startsWith("https://")) {
            host = "联机服务器（HTTPS 安全）: " + serverUrl;
        } else if (serverUrl.startsWith("http://")) {
            host = "联机服务器（HTTP 明文，有窃听风险）: " + serverUrl;
        } else {
            host = "服务器地址无效 · 请在联机设置中修正";
        }
        serverStatusLabel.setText("原生引擎 · 低功耗 60FPS · " + host);
    }

    private void showServerDialog(Context ctx) {
        LinearLayout form = new LinearLayout(ctx);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18), dp(12), dp(18), dp(4));

        EditText etUrl = new EditText(ctx);
        etUrl.setHint("可达服务器 URL，如 https://arcade.example.com");
        etUrl.setText(serverUrl);
        etUrl.setSingleLine(true);
        etUrl.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        form.addView(etUrl);

        EditText etPass = new EditText(ctx);
        etPass.setHint("双人口令（服务器控制台显示）");
        etPass.setText(password);
        etPass.setSingleLine(true);
        form.addView(etPass);

        new AlertDialog.Builder(ctx)
            .setTitle("联机服务器设置")
            .setView(form)
            .setPositiveButton("保存", (d, w) -> {
                String rawUrl = etUrl.getText().toString().trim();
                String extractedCode = extractRoomCode(rawUrl);
                serverUrl = normalizeServerUrl(rawUrl);
                password = etPass.getText().toString().trim();
                if (serverUrl.isEmpty() && !rawUrl.isEmpty()) {
                    showError(ctx, "服务器地址无效", "请输入以 http:// 或 https:// 开头、且包含主机名的可达服务器地址。不要填写 127.0.0.1，除非服务就在本机。");
                    return;
                }
                updateServerLabel();
                callback.onSaveServerConfig(serverUrl, password);
                if (extractedCode != null) showError(ctx, "已提取房间码", "已保存服务器地址。加入时可使用房间码 " + extractedCode + "。");
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void showJoinDialog(Context ctx) {
        LinearLayout form = new LinearLayout(ctx);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18), dp(10), dp(18), dp(4));

        EditText etUrl = new EditText(ctx);
        etUrl.setHint("服务器 URL，或粘贴完整邀请链接");
        etUrl.setText(serverUrl);
        etUrl.setSingleLine(true);
        etUrl.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        form.addView(etUrl);

        EditText etCode = new EditText(ctx);
        etCode.setHint("6 位房间邀请码，或粘贴邀请链接自动提取");
        etCode.setSingleLine(true);
        etCode.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        form.addView(etCode, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        etUrl.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String code = extractRoomCode(s.toString().trim());
                if (code != null && !code.equals(etCode.getText().toString())) {
                    String root = normalizeServerUrl(s.toString().trim());
                    if (!root.isEmpty()) etUrl.setText(root);
                    etCode.setText(code);
                    etCode.setSelection(etCode.length());
                }
            }
            public void afterTextChanged(Editable s) {}
        });
        etCode.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) {
                String normalized = s.toString().trim().toUpperCase();
                if (normalized.length() == 6 && !normalized.equals(s.toString().trim())) {
                    etCode.setText(normalized);
                    etCode.setSelection(etCode.length());
                }
            }
        });

        new AlertDialog.Builder(ctx)
            .setTitle("加入双人房间")
            .setView(form)
            .setPositiveButton("加入", (d, w) -> {
                String rawUrl = etUrl.getText().toString().trim();
                String normalizedUrl = normalizeServerUrl(rawUrl);
                String code = etCode.getText().toString().trim().toUpperCase();
                if (normalizedUrl.isEmpty()) {
                    showError(ctx, "无法加入", "请先填写可达服务器 URL。真机上的 127.0.0.1 指向手机自己，不是你的电脑。");
                } else if (!code.matches("[A-Z0-9]{6}")) {
                    showError(ctx, "房间码无效", "房间码必须是恰好 6 位字母或数字，请检查邀请链接或邀请码。");
                } else {
                    serverUrl = normalizedUrl;
                    updateServerLabel();
                    callback.onJoinOnline(serverUrl, password, code);
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private String normalizeServerUrl(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "";
        try {
            Uri uri = Uri.parse(raw.trim());
            String scheme = uri.getScheme();
            if (scheme == null || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) || uri.getHost() == null) return "";
            return uri.buildUpon().clearQuery().fragment(null).build().toString().replaceAll("/+$", "");
        } catch (RuntimeException e) {
            return "";
        }
    }

    private String extractRoomCode(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            Uri uri = Uri.parse(raw.trim());
            String code = uri.getQueryParameter("room");
            if (code != null && code.trim().matches("[A-Za-z0-9]{6}")) return code.trim().toUpperCase();
        } catch (RuntimeException ignored) {}
        return null;
    }

    private void showError(Context ctx, String title, String message) {
        new AlertDialog.Builder(ctx).setTitle(title).setMessage(message).setPositiveButton("知道了", null).show();
    }
}
