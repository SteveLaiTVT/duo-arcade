package games.duoarcade;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public final class ArcadeActivity extends Activity {
    private static final int DARK = Color.rgb(15, 21, 33);
    private static final int PANEL = Color.rgb(29, 38, 53);
    private static final int LIME = Color.rgb(207, 247, 148);
    private static final int MUTED = Color.rgb(193, 206, 220);
    private static final String PREF_SERVER = "server";

    private SharedPreferences preferences;
    private FrameLayout root;
    private WebView web;
    private View connection;
    private Uri home;
    private String attemptedAddress = "";

    @Override
    public void onCreate(Bundle restored) {
        super.onCreate(restored);
        preferences = getSharedPreferences("arcade", Context.MODE_PRIVATE);
        root = new FrameLayout(this);
        root.setBackgroundColor(DARK);
        setContentView(root);
        immerse();
        attemptedAddress = preferences.getString(PREF_SERVER, "");
        Uri address = serverUri(attemptedAddress);
        if (address == null) showConnection("");
        else openServer(address);
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) immerse();
    }

    private void immerse() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.systemBars());
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    private TextView text(String value, int size, int color) {
        TextView label = new TextView(this);
        label.setText(value);
        label.setTextSize(size);
        label.setTextColor(color);
        return label;
    }

    private void showConnection(String problem) {
        if (connection != null) root.removeView(connection);
        if (web != null) {
            web.evaluateJavascript("window.dispatchEvent(new Event('blur'))", null);
            web.setVisibility(View.GONE);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        FrameLayout page = new FrameLayout(this);
        page.setPadding(dp(18), dp(12), dp(18), dp(12));
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(22), dp(14), dp(22), dp(13));
        form.setBackground(rounded(PANEL, 15));
        int width = Math.min(dp(550), getResources().getDisplayMetrics().widthPixels - dp(36));
        page.addView(form, new FrameLayout.LayoutParams(width, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        scroll.addView(page, new ScrollView.LayoutParams(ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        TextView title = text("双人街机厅", 26, Color.WHITE);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        form.addView(title);
        TextView guide = text("输入你们的游戏服务器网址，也可以直接粘贴带房间码的邀请链接。", 14, MUTED);
        guide.setPadding(0, dp(4), 0, dp(9));
        form.addView(guide);
        EditText address = new EditText(this);
        address.setSingleLine(true);
        address.setTextColor(Color.WHITE);
        address.setHintTextColor(MUTED);
        address.setHint("https://你的服务器 或 http://192.168.1.2:3000");
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        address.setTextSize(15);
        address.setPadding(dp(12), 0, dp(12), 0);
        address.setBackground(rounded(DARK, 8));
        address.setText(attemptedAddress);
        address.setSelectAllOnFocus(true);
        form.addView(address, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(45)));
        TextView notice = text(problem, 13, Color.rgb(255, 168, 148));
        notice.setPadding(0, dp(4), 0, dp(4));
        form.addView(notice);
        Button join = new Button(this);
        join.setText("打开游戏厅");
        join.setTextColor(DARK);
        join.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        join.setMinHeight(dp(42));
        join.setBackground(rounded(LIME, 8));
        form.addView(join);
        join.setOnClickListener(view -> {
            attemptedAddress = address.getText().toString().trim();
            Uri server = serverUri(attemptedAddress);
            if (server == null) {
                notice.setText("请输入有效的 HTTP 或 HTTPS 服务器地址。");
                return;
            }
            InputMethodManager keyboard = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(address.getWindowToken(), 0);
            openServer(server);
        });
        address.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_GO) return false;
            join.performClick();
            return true;
        });
        form.setFocusableInTouchMode(true);
        form.requestFocus();
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        connection = scroll;
        immerse();
    }

    private static Uri serverUri(String address) {
        if (address.isEmpty() || address.matches(".*\\s.*")) return null;
        Uri uri = Uri.parse(address.contains("://") ? address : "https://" + address);
        String scheme = uri.getScheme();
        int port = uri.getPort();
        if (!("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme)) || uri.getHost() == null
            || uri.getHost().isEmpty() || uri.getUserInfo() != null || port == 0 || port > 65535) return null;
        return uri.normalizeScheme();
    }

    private static int port(Uri uri) {
        if (uri.getPort() != -1) return uri.getPort();
        return "https".equals(uri.getScheme()) ? 443 : 80;
    }

    private boolean permitted(Uri target) {
        if (home == null || !home.getHost().equalsIgnoreCase(target.getHost()) || target.getUserInfo() != null) return false;
        boolean upgrade = "http".equals(home.getScheme()) && "https".equals(target.getScheme())
            && port(home) == 80 && port(target) == 443;
        if (upgrade) home = target;
        return upgrade || home.getScheme().equals(target.getScheme()) && port(home) == port(target);
    }

    private void openServer(Uri address) {
        if (connection != null) {
            root.removeView(connection);
            connection = null;
        }
        String saved = address.buildUpon().clearQuery().fragment(null).build().toString();
        if (web != null && address.getQuery() == null && address.equals(home) && web.getUrl() != null) {
            web.setVisibility(View.VISIBLE);
            immerse();
            return;
        }
        if (web != null) {
            root.removeView(web);
            web.destroy();
        }
        preferences.edit().putString(PREF_SERVER, saved).apply();
        home = address;
        web = new WebView(this);
        web.setBackgroundColor(DARK);
        WebSettings config = web.getSettings();
        config.setJavaScriptEnabled(true);
        config.setDomStorageEnabled(true);
        config.setAllowFileAccess(false);
        config.setAllowContentAccess(false);
        config.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return request.isForMainFrame() && !permitted(request.getUrl());
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (view == web && request.isForMainFrame()) connectionFailed("连不上游戏服务器，请检查地址和网络。");
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
                if (view == web && request.isForMainFrame()) connectionFailed("服务器返回 " + response.getStatusCode() + "。请检查游戏服务是否正在运行。");
            }
        });
        root.addView(web, 0, new FrameLayout.LayoutParams(-1, -1));
        web.loadUrl(address.toString());
        immerse();
    }

    private void connectionFailed(String problem) {
        WebView failed = web;
        web = null;
        root.removeView(failed);
        failed.destroy();
        showConnection(problem);
    }

    @Override
    protected void onPause() {
        if (web != null) {
            web.evaluateJavascript("window.dispatchEvent(new Event('blur'))", null);
            web.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
        immerse();
    }

    @Override
    public void onBackPressed() {
        if (connection != null) super.onBackPressed();
        else {
            if (web != null && web.getUrl() != null && home != null) {
                attemptedAddress = home.buildUpon().clearQuery().fragment(null).toString();
                home = Uri.parse(attemptedAddress);
            }
            showConnection("");
        }
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            root.removeView(web);
            web.destroy();
        }
        super.onDestroy();
    }
}
