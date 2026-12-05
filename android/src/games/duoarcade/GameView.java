package games.duoarcade;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.Choreographer;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

public abstract class GameView extends SurfaceView implements SurfaceHolder.Callback, Choreographer.FrameCallback {
    protected final Haptics haptics;
    protected final SoundEngine sound;
    protected final float dp;

    private boolean surfaceReady = false;
    private boolean running = false;
    private long lastFrameNs = 0L;

    protected final RectF backBtnRect = new RectF();
    private final Paint uiBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint uiStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint uiTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String roomCode = "";
    private String roomPhase = "";

    public interface HostCallback {
        void onExitGame();
        void onChooseBeadReference();
        void onOpenBeadStudio(org.json.JSONObject artwork);
        void onSaveBeadSnapshot(org.json.JSONObject artwork, String progressNotice);
        void onToast(String message);
    }

    protected HostCallback host;

    public GameView(Context context, Haptics haptics, SoundEngine sound, HostCallback host) {
        super(context);
        this.haptics = haptics;
        this.sound = sound;
        this.host = host;
        this.dp = context.getResources().getDisplayMetrics().density;
        getHolder().addCallback(this);
        setFocusable(true);
        setFocusableInTouchMode(true);

        uiBgPaint.setColor(Color.argb(185, 18, 25, 39));
        uiStrokePaint.setStyle(Paint.Style.STROKE);
        uiStrokePaint.setStrokeWidth(1.4f * dp);
        uiStrokePaint.setColor(Color.argb(120, 180, 210, 255));
        uiTextPaint.setColor(Color.WHITE);
        uiTextPaint.setTextSize(13f * dp);
        uiTextPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        uiTextPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void startLoop() {
        if (running) return;
        running = true;
        lastFrameNs = 0L;
        if (surfaceReady) {
            Choreographer.getInstance().postFrameCallback(this);
        }
    }

    public void stopLoop() {
        running = false;
        Choreographer.getInstance().removeFrameCallback(this);
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        surfaceReady = true;
        lastFrameNs = 0L;
        if (running) {
            Choreographer.getInstance().postFrameCallback(this);
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        onViewportChanged(width, height);
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady = false;
        Choreographer.getInstance().removeFrameCallback(this);
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (!running || !surfaceReady) return;
        float dt = (lastFrameNs == 0L) ? (1f / 60f) : ((frameTimeNanos - lastFrameNs) * 1e-9f);
        lastFrameNs = frameTimeNanos;
        if (dt > 0.05f) dt = 0.05f;
        if (dt < 0.001f) dt = 0.001f;

        updateGame(dt);

        SurfaceHolder holder = getHolder();
        Canvas canvas = null;
        try {
            canvas = holder.lockHardwareCanvas();
        } catch (Throwable ignored) {
            try { canvas = holder.lockCanvas(); } catch (Throwable ignored2) {}
        }
        if (canvas != null) {
            try {
                renderGame(canvas, canvas.getWidth(), canvas.getHeight());
                drawRoomStatus(canvas);
            } finally {
                try { holder.unlockCanvasAndPost(canvas); } catch (Throwable ignored) {}
            }
        }
        if (running && surfaceReady) {
            Choreographer.getInstance().postFrameCallback(this);
        }
    }

    protected void drawBackButton(Canvas c, float left, float top) {
        backBtnRect.set(left, top, left + 74f * dp, top + 34f * dp);
        c.drawRoundRect(backBtnRect, 17f * dp, 17f * dp, uiBgPaint);
        c.drawRoundRect(backBtnRect, 17f * dp, 17f * dp, uiStrokePaint);
        float cy = backBtnRect.centerY() - (uiTextPaint.descent() + uiTextPaint.ascent()) * 0.5f;
        c.drawText("‹ 返回", backBtnRect.centerX(), cy, uiTextPaint);
    }

    protected boolean hitBackButton(float x, float y) {
        if (backBtnRect.contains(x, y)) {
            haptics.tick();
            if (host != null) host.onExitGame();
            return true;
        }
        return false;
    }

    protected void onViewportChanged(int width, int height) {}
    protected abstract void updateGame(float dt);
    protected abstract void renderGame(Canvas canvas, int width, int height);
    public void setRoomStatus(String code, String phase) {
        roomCode = code == null ? "" : code;
        roomPhase = phase == null ? "" : phase;
    }
    private void drawRoomStatus(Canvas canvas) {
        String text;
        if ("waiting".equals(roomPhase)) text = "房间 " + roomCode + " · 等待搭档加入";
        else if ("reconnecting".equals(roomPhase)) text = "连接已断开 · 正在自动重连";
        else if ("paused".equals(roomPhase)) text = "对局已暂停 · 等待搭档重新连接";
        else return;
        float width = Math.min(canvas.getWidth() - 24f * dp, Math.max(220f * dp, uiTextPaint.measureText(text) + 32f * dp));
        float left = (canvas.getWidth() - width) / 2f;
        RectF box = new RectF(left, canvas.getHeight() * .46f, left + width, canvas.getHeight() * .46f + 44f * dp);
        canvas.drawRoundRect(box, 10f * dp, 10f * dp, uiBgPaint);
        canvas.drawRoundRect(box, 10f * dp, 10f * dp, uiStrokePaint);
        canvas.drawText(text, box.centerX(), box.centerY() - (uiTextPaint.descent() + uiTextPaint.ascent()) * .5f, uiTextPaint);
    }
    public void onServerSnapshot(org.json.JSONObject snapshot) {}
    public void onDestroy() { stopLoop(); }
}
