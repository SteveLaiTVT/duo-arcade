package games.duoarcade;

import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

public final class BeadsGameView extends GameView {
    private static final int TOOL_BRUSH = 0;
    private static final int TOOL_PICK = 1;
    private static final int TOOL_ERASE = 2;

    // Keep these indices and RGB values identical to public/games.js beadColors.
    private static final int[] MASTER_PALETTE = {
        Color.TRANSPARENT,
        Color.rgb(244, 117, 165), // 1: #f475a5
        Color.rgb(255, 180, 206), // 2: #ffb4ce
        Color.rgb(255, 235, 190), // 3: #ffebbe
        Color.rgb(121, 220, 192), // 4: #79dcc0
        Color.rgb(173, 153, 241), // 5: #ad99f1
        Color.rgb(249, 188, 100)  // 6: #f9bc64
    };
    private static final String[] COLOR_CODES = {
        "橡皮", "莓红", "浅粉", "奶油白", "薄荷绿", "丁香紫", "蜂蜜黄"
    };

    // The three rows below mirror public/games.js patterns exactly.
    private static final String[][] DEFAULT_PATTERNS = {
        {
            "000000000000", "001100001100", "012210012210", "122221122221",
            "123222222221", "122222222221", "012222222210", "001222222100",
            "000122221000", "000012210000", "000001100000", "000000000000"
        },
        {
            "000000000000", "000100010000", "001210121000", "001212121000",
            "001222221000", "000122210000", "000011100000", "000004000000",
            "002004002000", "000444440000", "000004000000", "000004000000"
        },
        {
            "000000000000", "000006600000", "000063360000", "000063360000",
            "066663366660", "063333333360", "006333333600", "000633336000",
            "000633336000", "006336633600", "006660066600", "000000000000"
        }
    };

    private static final String[] EMOJIS = {"👍", "❤️", "✨", "🔥"};
    private static final String[] STICKER_ICONS = {"⭐", "💖", "👑", "✨", "🎀", "🏆"};
    private static final String[] FRAME_NAMES = {"拍立得", "霓虹框", "复古木", "奶油手账", "胶片"};

    private static final class BeadEdit {
        final int index;
        final int prevColor;
        final int prevOwner;
        final int newColor;
        BeadEdit(int index, int prevColor, int prevOwner, int newColor) {
            this.index = index;
            this.prevColor = prevColor;
            this.prevOwner = prevOwner;
            this.newColor = newColor;
        }
    }

    private static final class FloatingEmoji {
        String text;
        float x, y, vy, life;
    }

    private static final class PosterSticker {
        String text;
        float normX, normY;
    }

    private final NetworkClient network;
    private final boolean online;
    private final int mySeat;

    // Board state
    private int gridSize = 12;
    private int[] palette = MASTER_PALETTE.clone();
    private int[] target = new int[144];
    private int[] cells = new int[144];
    private int[] cellOwner = new int[144]; // -1 none, 0 P1, 1 P2
    private int correctCount = 0;
    private int totalTarget = 0;
    private final int[] placedCount = {0, 0};
    private final int[] partnerMark = {-1, -1};
    private int serverRound = -1;
    private int defaultPatternIndex = 0;
    private String serverPhase = "";
    private String serverResult = null;
    private boolean myReplayVote = false;
    private boolean partnerReplayVote = false;
    private int selectedColor = 3;
    private int activeTool = TOOL_BRUSH;
    private boolean showGhost = false;

    // Per-player Undo stack (ONLY my own edits; never undoes partner's edits!)
    private final Deque<List<BeadEdit>> undoStack = new ArrayDeque<>();
    private List<BeadEdit> activeStrokeEdits = null;
    private int[] pendingCellSeq = new int[144];
    private int[] pendingCellValue = new int[144];

    // Reference comparison image
    private Bitmap originalPhoto = null;
    private boolean compareShowPhoto = true;
    private final Rect srcBmpRect = new Rect();

    // Zoom & Pan
    private float zoom = 1f;
    private float panX = 0f, panY = 0f;
    private final ScaleGestureDetector scaleDetector;
    private boolean isPanning = false;
    private float lastPanX = 0f, lastPanY = 0f;

    // Co-op reactions & AI partner
    private final List<FloatingEmoji> emojis = new ArrayList<>();
    private float aiPartnerTimer = 0f;
    private int popAnimCell = -1;
    private float popAnimTimer = 0f;

    // Poster Studio
    private boolean posterMode = false;
    private int frameStyle = 0;
    private final List<PosterSticker> stickers = new ArrayList<>();
    private PosterSticker draggingSticker = null;

    // UI Hit Rects
    private final RectF refPanelRect = new RectF();
    private final RectF boardViewport = new RectF();
    private final RectF btnUndo = new RectF();
    private final RectF btnPhoto = new RectF();
    private final RectF btnResetZoom = new RectF();
    private final RectF btnPoster = new RectF();
    private final RectF[] toolBtns = new RectF[3];
    private final RectF[] emojiBtns = new RectF[4];
    private final List<Integer> activePaletteIndices = new ArrayList<>();
    private final List<RectF> swatchRects = new ArrayList<>();
    private float paletteScrollY = 0f;
    private boolean scrollingPalette = false;
    private float lastPalTouchY = 0f;

    // Poster UI Rects
    private final RectF posterCardRect = new RectF();
    private final RectF btnSavePoster = new RectF();
    private final RectF btnHdPoster = new RectF();
    private final RectF btnClosePoster = new RectF();
    private final RectF btnReplayPoster = new RectF();
    private final RectF[] frameBtns = new RectF[5];
    private final RectF[] stickerBtns = new RectF[6];

    // Paints
    private final Paint bgPaint = new Paint();
    private final Paint solidPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    public BeadsGameView(Context context, Haptics haptics, SoundEngine sound, NetworkClient network, HostCallback host) {
        super(context, haptics, sound, host);
        this.network = network;
        this.online = network != null && network.isOnline();
        this.mySeat = (online && network.getTicket() != null) ? network.getTicket().seat : 0;

        bgPaint.setColor(Color.rgb(14, 18, 30));
        strokePaint.setStyle(Paint.Style.STROKE);
        textPaint.setColor(Color.WHITE);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.CENTER);

        for (int i = 0; i < toolBtns.length; i++) toolBtns[i] = new RectF();
        for (int i = 0; i < emojiBtns.length; i++) emojiBtns[i] = new RectF();
        for (int i = 0; i < frameBtns.length; i++) frameBtns[i] = new RectF();
        for (int i = 0; i < stickerBtns.length; i++) stickerBtns[i] = new RectF();

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                if (posterMode) return false;
                zoom = clamp(zoom * detector.getScaleFactor(), 0.75f, 3.8f);
                return true;
            }
        });

        loadDefaultPattern(0);
    }

    private void loadDefaultPattern(int pattern) {
        defaultPatternIndex = Math.max(0, Math.min(DEFAULT_PATTERNS.length - 1, pattern));
        gridSize = 12;
        palette = MASTER_PALETTE.clone();
        target = new int[144];
        cells = new int[144];
        cellOwner = new int[144];
        pendingCellSeq = new int[144];
        pendingCellValue = new int[144];
        for (int i = 0; i < 144; i++) cellOwner[i] = -1;
        totalTarget = 0;
        for (int r = 0; r < 12; r++) {
            String row = DEFAULT_PATTERNS[defaultPatternIndex][r];
            for (int c = 0; c < 12; c++) {
                int v = row.charAt(c) - '0';
                target[r * 12 + c] = v;
                if (v > 0) totalTarget++;
            }
        }
        correctCount = 0;
        placedCount[0] = placedCount[1] = 0;
        undoStack.clear();
        clearPendingCells();
        posterMode = false;
        stickers.clear();
        serverResult = null;
        serverPhase = online ? serverPhase : "";
        myReplayVote = false;
        partnerReplayVote = false;
        rebuildActivePalette();
    }

    private void rebuildActivePalette() {
        activePaletteIndices.clear();
        swatchRects.clear();
        boolean[] used = new boolean[palette.length];
        for (int v : target) {
            if (v > 0 && v < used.length) used[v] = true;
        }
        for (int i = 1; i < used.length; i++) {
            if (used[i]) {
                activePaletteIndices.add(i);
                swatchRects.add(new RectF());
            }
        }
        if (!activePaletteIndices.isEmpty() && !activePaletteIndices.contains(selectedColor)) {
            selectedColor = activePaletteIndices.get(0);
        }
        paletteScrollY = 0f;
    }

    @Override
    public void onPhotoSelected(Bitmap src) {
        if (src == null) return;
        int sz = 16;
        int minDim = Math.min(src.getWidth(), src.getHeight());
        int cropX = (src.getWidth() - minDim) / 2;
        int cropY = (src.getHeight() - minDim) / 2;
        Bitmap cropped = Bitmap.createBitmap(src, cropX, cropY, minDim, minDim);
        if (originalPhoto != null && !originalPhoto.isRecycled()) originalPhoto.recycle();
        originalPhoto = Bitmap.createScaledBitmap(cropped, 256, 256, true);
        compareShowPhoto = true;

        Bitmap scaled = Bitmap.createScaledBitmap(cropped, sz, sz, true);
        int[] newTarget = new int[sz * sz];
        int count = 0;
        for (int y = 0; y < sz; y++) {
            for (int x = 0; x < sz; x++) {
                int px = scaled.getPixel(x, y);
                if (Color.alpha(px) < 40) {
                    newTarget[y * sz + x] = 0;
                    continue;
                }
                int bestIdx = nearestMasterColor(Color.red(px), Color.green(px), Color.blue(px));
                newTarget[y * sz + x] = bestIdx;
                count++;
            }
        }
        if (cropped != src) cropped.recycle();
        scaled.recycle();

        gridSize = sz;
        palette = MASTER_PALETTE.clone();
        target = newTarget;
        cells = new int[sz * sz];
        cellOwner = new int[sz * sz];
        pendingCellSeq = new int[sz * sz];
        pendingCellValue = new int[sz * sz];
        for (int i = 0; i < cellOwner.length; i++) cellOwner[i] = -1;
        totalTarget = count;
        correctCount = 0;
        placedCount[0] = placedCount[1] = 0;
        undoStack.clear();
        clearPendingCells();
        zoom = 1f; panX = 0f; panY = 0f;
        posterMode = false;
        rebuildActivePalette();
        sound.playBeadFill();
        haptics.goal();
        if (host != null) host.onToast("已生成 " + sz + "×" + sz + " 拼豆图，左侧可随时对照原图！");

        if (online && network != null) {
            try {
                JSONObject ev = new JSONObject();
                ev.put("type", "customPattern");
                ev.put("size", sz);
                JSONArray pal = new JSONArray();
                for (int col : palette) pal.put(String.format("#%06X", (0xFFFFFF & col)));
                JSONArray tgt = new JSONArray();
                for (int v : target) tgt.put(v);
                ev.put("palette", pal);
                ev.put("target", tgt);
                if (network.sendEventTracked(ev) < 0 && host != null) {
                    host.onToast("操作队列已满，图案尚未同步");
                }
            } catch (Throwable ignored) {}
        }
    }

    private static int nearestMasterColor(int r, int g, int b) {
        int best = 1;
        long bestDist = Long.MAX_VALUE;
        for (int i = 1; i < MASTER_PALETTE.length; i++) {
            int c = MASTER_PALETTE[i];
            long dr = r - Color.red(c);
            long dg = g - Color.green(c);
            long db = b - Color.blue(c);
            long d = 2 * dr * dr + 4 * dg * dg + 3 * db * db;
            if (d < bestDist) {
                bestDist = d;
                best = i;
            }
        }
        return best;
    }

    @Override
    protected void onViewportChanged(int width, int height) {
        float topH = 48f * dp;
        float leftPanelW = Math.min(156f * dp, width * 0.22f);
        float rightW = 86f * dp;

        // Top action buttons (clean single row, with prominent Undo!)
        float btnY = 8f * dp;
        float btnH = 32f * dp;
        btnUndo.set(width - 324f * dp, btnY, width - 252f * dp, btnY + btnH);
        btnPhoto.set(width - 246f * dp, btnY, width - 166f * dp, btnY + btnH);
        btnResetZoom.set(width - 160f * dp, btnY, width - 96f * dp, btnY + btnH);
        btnPoster.set(width - 90f * dp, btnY, width - 10f * dp, btnY + btnH);

        // Left side: Dedicated Reference Picture Comparison Panel on top + 2x2 simple tools below
        float refSize = Math.min(leftPanelW - 16f * dp, height * 0.44f);
        refPanelRect.set(10f * dp, topH + 6f * dp, 10f * dp + refSize, topH + 6f * dp + refSize);

        float toolTop = refPanelRect.bottom + 20f * dp;
        float tw = (refSize - 8f * dp) / 3f;
        float th = 36f * dp;
        for (int i = 0; i < 3; i++) {
            float l = refPanelRect.left + i * (tw + 4f * dp);
            toolBtns[i].set(l, toolTop, l + tw, toolTop + th);
        }

        // Bottom-left quick reactions under tools
        float ey = height - 36f * dp;
        float ew = (refSize - 9f * dp) / 4f;
        for (int i = 0; i < 4; i++) {
            float ex = refPanelRect.left + i * (ew + 3f * dp);
            emojiBtns[i].set(ex, ey, ex + ew, ey + 28f * dp);
        }

        // Main Bead Pegboard in center
        boardViewport.set(refPanelRect.right + 10f * dp, topH + 6f * dp, width - rightW - 8f * dp, height - 10f * dp);

        // Poster Studio layout
        float ph = height - 66f * dp;
        float pw = Math.min(ph * 0.78f, width * 0.44f);
        posterCardRect.set(width * 0.32f - pw * 0.5f, 52f * dp, width * 0.32f + pw * 0.5f, 52f * dp + ph);

        float panelLeft = posterCardRect.right + 22f * dp;
        float panelW = width - panelLeft - 18f * dp;
        float fw = (panelW - 16f * dp) / 5f;
        for (int i = 0; i < 5; i++) {
            frameBtns[i].set(panelLeft + i * (fw + 4f * dp), 92f * dp, panelLeft + i * (fw + 4f * dp) + fw, 128f * dp);
        }
        float sw = (panelW - 20f * dp) / 6f;
        for (int i = 0; i < 6; i++) {
            stickerBtns[i].set(panelLeft + i * (sw + 4f * dp), 166f * dp, panelLeft + i * (sw + 4f * dp) + sw, 204f * dp);
        }
        float gap = 8f * dp, buttonW = (panelW - 2f * gap) / 3f;
        float actionsTop = height - 62f * dp, actionsBottom = height - 18f * dp;
        btnSavePoster.set(panelLeft, actionsTop, panelLeft + buttonW, actionsBottom);
        btnHdPoster.set(btnSavePoster.right + gap, actionsTop, btnSavePoster.right + gap + buttonW, actionsBottom);
        btnClosePoster.set(btnHdPoster.right + gap, actionsTop, panelLeft + panelW, actionsBottom);
        btnReplayPoster.set(panelLeft, height - 112f * dp, panelLeft + panelW, height - 70f * dp);
    }

    @Override
    public void onServerSnapshot(JSONObject snapshot) {
        if (!online) return;
        try {
            JSONObject s = snapshot.optJSONObject("state");
            if (s == null) return;
            int snapshotRound = snapshot.optInt("round", -1);
            boolean roundChanged = snapshotRound >= 0 && snapshotRound != serverRound;
            if (snapshotRound >= 0) serverRound = snapshotRound;
            serverPhase = snapshot.optString("phase", serverPhase);
            serverResult = s.optString("result", null);
            if (s.isNull("result")) serverResult = null;
            JSONArray players = snapshot.optJSONArray("players");
            if (players != null && players.length() >= 2) {
                myReplayVote = players.optJSONObject(mySeat) != null
                    && players.optJSONObject(mySeat).optBoolean("vote", false);
                partnerReplayVote = players.optJSONObject(1 - mySeat) != null
                    && players.optJSONObject(1 - mySeat).optBoolean("vote", false);
            }

            int gs = s.optInt("gridSize", 12);
            JSONArray cPal = s.optJSONArray("customPalette");
            JSONArray cTgt = s.optJSONArray("customTarget");
            int[] nextPalette;
            int[] nextTarget;
            if (cPal != null && cTgt != null && gs >= 1 && cTgt.length() == gs * gs) {
                nextPalette = new int[cPal.length()];
                for (int i = 0; i < cPal.length(); i++) {
                    nextPalette[i] = i == 0 ? Color.TRANSPARENT : Color.parseColor(cPal.getString(i));
                }
                nextTarget = new int[cTgt.length()];
                for (int i = 0; i < cTgt.length(); i++) nextTarget[i] = cTgt.getInt(i);
            } else {
                // The server exposes standard patterns by index; do not keep the
                // constructor's pattern when a replay advances to the next one.
                int pattern = s.optInt("pattern", 0);
                String[] rows = DEFAULT_PATTERNS[Math.max(0, Math.min(DEFAULT_PATTERNS.length - 1, pattern))];
                gs = 12;
                nextPalette = MASTER_PALETTE.clone();
                nextTarget = new int[144];
                for (int r = 0; r < 12; r++) {
                    for (int col = 0; col < 12; col++) nextTarget[r * 12 + col] = rows[r].charAt(col) - '0';
                }
            }

            boolean changed = roundChanged || gridSize != gs || !sameArray(target, nextTarget)
                || !sameArray(palette, nextPalette);
            gridSize = gs;
            target = nextTarget;
            palette = nextPalette;
            totalTarget = 0;
            for (int v : target) if (v > 0) totalTarget++;
            if (cells.length != target.length) {
                cells = new int[target.length];
                cellOwner = new int[target.length];
                pendingCellSeq = new int[target.length];
                pendingCellValue = new int[target.length];
                changed = true;
            }
            if (changed) {
                undoStack.clear();
                clearPendingCells();
                posterMode = false;
                stickers.clear();
                partnerMark[0] = partnerMark[1] = -1;
                placedCount[0] = placedCount[1] = 0;
                for (int i = 0; i < cellOwner.length; i++) cellOwner[i] = -1;
                rebuildActivePalette();
            }
            if (roundChanged) {
                myReplayVote = false;
                partnerReplayVote = false;
                clearPendingCells();
            }
            JSONArray arr = s.optJSONArray("cells");
            JSONArray mk = s.optJSONArray("marks");
            int otherSeat = 1 - mySeat;
            int otherMark = (mk != null && mk.length() >= 2) ? mk.optInt(otherSeat, -1) : -1;
            int myAck = 0;
            if (players != null && mySeat < players.length()) {
                JSONObject me = players.optJSONObject(mySeat);
                if (me != null) myAck = me.optInt("ack", 0);
            }
            boolean playing = "playing".equals(serverPhase);
            if (!playing) clearPendingCells();
            if (arr != null && arr.length() == cells.length) {
                int corr = 0;
                for (int i = 0; i < arr.length(); i++) {
                    int nv = arr.getInt(i);
                    int pendingSeq = pendingCellSeq[i];
                    boolean waitingForLocal = playing && pendingSeq > myAck;
                    boolean confirmedLocal = pendingSeq > 0 && pendingSeq <= myAck;
                    if (waitingForLocal) {
                        if (target[i] > 0 && cells[i] == target[i]) corr++;
                        continue;
                    }
                    if (confirmedLocal) pendingCellSeq[i] = 0;
                    if (nv != cells[i]) {
                        if (nv == 0) {
                            cellOwner[i] = -1;
                        } else {
                            cellOwner[i] = confirmedLocal && nv == pendingCellValue[i] ? mySeat : otherSeat;
                        }
                        cells[i] = nv;
                    }
                    if (target[i] > 0 && cells[i] == target[i]) corr++;
                }
                correctCount = corr;
            }
            if (mk != null && mk.length() >= 2) {
                partnerMark[0] = mk.optInt(0, -1);
                partnerMark[1] = mk.optInt(1, -1);
            }
            JSONArray pl = s.optJSONArray("placed");
            if (pl != null && pl.length() >= 2) {
                placedCount[0] = pl.optInt(0, 0);
                placedCount[1] = pl.optInt(1, 0);
            }
            JSONObject react = s.optJSONObject("react");
            if (react != null) {
                String em = react.optString("emoji", "");
                if (!em.isEmpty()) spawnFloatingEmoji(em);
            }
            if ("finished".equals(serverPhase) || serverResult != null) {
                posterMode = true;
            }
        } catch (Throwable ignored) {}
    }

    private static boolean sameArray(int[] a, int[] b) {
        if (a == null || b == null || a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return false;
        return true;
    }

    private void clearPendingCells() {
        java.util.Arrays.fill(pendingCellSeq, 0);
        java.util.Arrays.fill(pendingCellValue, 0);
    }

    private void spawnFloatingEmoji(String text) {
        FloatingEmoji fe = new FloatingEmoji();
        fe.text = text;
        fe.x = boardViewport.centerX() + (float) ((Math.random() - 0.5) * 120f * dp);
        fe.y = boardViewport.bottom - 26f * dp;
        fe.vy = -85f * dp;
        fe.life = 1.35f;
        emojis.add(fe);
    }

    @Override
    protected void updateGame(float dt) {
        if (popAnimTimer > 0f) popAnimTimer = Math.max(0f, popAnimTimer - dt * 5f);
        for (int i = emojis.size() - 1; i >= 0; i--) {
            FloatingEmoji fe = emojis.get(i);
            fe.life -= dt;
            fe.y += fe.vy * dt;
            if (fe.life <= 0f) emojis.remove(i);
        }

        // Solo mode: friendly AI partner helps occasionally (marked as partner owner so my Undo won't undo AI's beads!)
        if (!online && !posterMode && correctCount < totalTarget && placedCount[0] > 0) {
            aiPartnerTimer += dt;
            if (aiPartnerTimer > 3.2f) {
                aiPartnerTimer = 0f;
                for (int i = 0; i < target.length; i++) {
                    if (target[i] > 0 && cells[i] != target[i]) {
                        cells[i] = target[i];
                        cellOwner[i] = 1;
                        partnerMark[1] = i;
                        placedCount[1]++;
                        recalcCorrect();
                        break;
                    }
                }
            }
        }
    }

    private void recalcCorrect() {
        int c = 0;
        for (int i = 0; i < target.length; i++) {
            if (target[i] > 0 && cells[i] == target[i]) c++;
        }
        correctCount = c;
        if (totalTarget > 0 && correctCount == totalTarget && !posterMode) {
            sound.playGoal();
            haptics.goal();
            posterMode = true;
            if (host != null) host.onToast("拼豆完成！已进入海报工坊！");
        }
    }

    private void placeSingleBead(int idx, int color, List<BeadEdit> batch) {
        if (idx < 0 || idx >= target.length) return;
        if (cells[idx] == color) return;
        int prev = cells[idx];
        int prevOwner = cellOwner[idx];
        cells[idx] = color;
        cellOwner[idx] = mySeat;
        partnerMark[mySeat] = idx;
        placedCount[mySeat]++;
        popAnimCell = idx;
        popAnimTimer = 1f;
        if (batch != null) batch.add(new BeadEdit(idx, prev, prevOwner, color));
        sound.playBeadPop();
        haptics.tick();
        recalcCorrect();

        if (online && network != null) {
            try {
                JSONObject ev = new JSONObject();
                ev.put("type", "bead");
                ev.put("index", idx);
                ev.put("color", color);
                int seq = network.sendEventTracked(ev);
                if (seq < 0) {
                    cells[idx] = prev;
                    cellOwner[idx] = prevOwner;
                    placedCount[mySeat]--;
                    if (batch != null && !batch.isEmpty()) batch.remove(batch.size() - 1);
                    recalcCorrect();
                    return;
                }
                pendingCellSeq[idx] = seq;
                pendingCellValue[idx] = color;
            } catch (Throwable ignored) {
                cells[idx] = prev;
                cellOwner[idx] = prevOwner;
                placedCount[mySeat]--;
                if (batch != null && !batch.isEmpty()) batch.remove(batch.size() - 1);
                recalcCorrect();
            }
        }
    }

    private void floodFillBeads(int startIdx, int fillColor) {
        if (startIdx < 0 || startIdx >= target.length || target[startIdx] == 0) return;
        int matchTarget = target[startIdx];
        boolean[] visited = new boolean[target.length];
        ArrayDeque<Integer> q = new ArrayDeque<>();
        List<BeadEdit> batch = new ArrayList<>();
        List<Integer> changed = new ArrayList<>();
        q.add(startIdx);
        visited[startIdx] = true;

        while (!q.isEmpty()) {
            int cur = q.poll();
            if (cells[cur] != fillColor) {
                batch.add(new BeadEdit(cur, cells[cur], cellOwner[cur], fillColor));
                cells[cur] = fillColor;
                cellOwner[cur] = mySeat;
                placedCount[mySeat]++;
                changed.add(cur);
            }
            int r = cur / gridSize, col = cur % gridSize;
            int[][] dirs = {{-1,0},{1,0},{0,-1},{0,1}};
            for (int[] d : dirs) {
                int nr = r + d[0], nc = col + d[1];
                if (nr >= 0 && nr < gridSize && nc >= 0 && nc < gridSize) {
                    int ni = nr * gridSize + nc;
                    if (!visited[ni] && target[ni] == matchTarget) {
                        visited[ni] = true;
                        q.add(ni);
                    }
                }
            }
        }
        if (!changed.isEmpty()) {
            partnerMark[mySeat] = startIdx;
            sound.playBeadFill();
            haptics.hit(0.5f);
            recalcCorrect();
            if (online && network != null) {
                try {
                    JSONObject ev = new JSONObject();
                    ev.put("type", "beadFill");
                    ev.put("color", fillColor);
                    JSONArray arr = new JSONArray();
                    for (int i : changed) arr.put(i);
                    ev.put("indices", arr);
                    int seq = network.sendEventTracked(ev);
                    if (seq < 0) {
                        for (BeadEdit edit : batch) {
                            cells[edit.index] = edit.prevColor;
                            cellOwner[edit.index] = edit.prevOwner;
                            placedCount[mySeat]--;
                        }
                        recalcCorrect();
                        return;
                    }
                    for (int i : changed) {
                        pendingCellSeq[i] = seq;
                        pendingCellValue[i] = fillColor;
                    }
                } catch (Throwable ignored) {
                    for (BeadEdit edit : batch) {
                        cells[edit.index] = edit.prevColor;
                        cellOwner[edit.index] = edit.prevOwner;
                        placedCount[mySeat]--;
                    }
                    recalcCorrect();
                    return;
                }
            }
            pushUndoBatch(batch);
        }
    }

    private void pushUndoBatch(List<BeadEdit> batch) {
        if (batch == null || batch.isEmpty()) return;
        undoStack.push(batch);
        while (undoStack.size() > 40) undoStack.removeLast();
    }

    // Per-player Undo: ONLY reverts MY own beads that have NOT been overwritten by the other player!
    private void performMyUndo() {
        while (!undoStack.isEmpty()) {
            List<BeadEdit> batch = undoStack.pop();
            int reverted = 0;
            for (int i = batch.size() - 1; i >= 0; i--) {
                BeadEdit ed = batch.get(i);
                if (ed.index < 0 || ed.index >= cells.length) continue;
                // Skip if the other player has since modified this cell!
                if (cellOwner[ed.index] != mySeat || cells[ed.index] != ed.newColor) continue;
                cells[ed.index] = ed.prevColor;
                cellOwner[ed.index] = ed.prevOwner;
                reverted++;
                if (online && network != null) {
                    try {
                        JSONObject ev = new JSONObject();
                        ev.put("type", "bead");
                        ev.put("index", ed.index);
                        ev.put("color", ed.prevColor);
                        int seq = network.sendEventTracked(ev);
                        if (seq < 0) {
                            cells[ed.index] = ed.newColor;
                            cellOwner[ed.index] = mySeat;
                            reverted--;
                            continue;
                        }
                        pendingCellSeq[ed.index] = seq;
                        pendingCellValue[ed.index] = ed.prevColor;
                    } catch (Throwable ignored) {
                        cells[ed.index] = ed.newColor;
                        cellOwner[ed.index] = mySeat;
                        reverted--;
                    }
                }
            }
            if (reverted > 0) {
                recalcCorrect();
                sound.playBeadPop();
                haptics.tick();
                return;
            }
        }
        haptics.error();
        if (host != null) host.onToast("没有可撤回的本人操作（不会撤回搭档的豆子）");
    }

    private float getBaseCellSize() {
        float side = Math.min(boardViewport.width(), boardViewport.height()) - 12f * dp;
        return Math.max(8f, side / gridSize);
    }

    private int screenToCell(float sx, float sy) {
        float cellSz = getBaseCellSize() * zoom;
        float boardPx = cellSz * gridSize;
        float left = boardViewport.centerX() - boardPx * 0.5f + panX;
        float top = boardViewport.centerY() - boardPx * 0.5f + panY;
        int c = (int) Math.floor((sx - left) / cellSz);
        int r = (int) Math.floor((sy - top) / cellSz);
        if (r < 0 || r >= gridSize || c < 0 || c >= gridSize) return -1;
        return r * gridSize + c;
    }

    @Override
    protected void renderGame(Canvas c, int width, int height) {
        c.drawRect(0, 0, width, height, bgPaint);
        if (posterMode) {
            renderPosterStudio(c, width, height);
            return;
        }
        renderPegboardWorkspace(c, width, height);
    }

    private void renderPegboardWorkspace(Canvas c, int width, int height) {
        // 1. Left Reference Comparison Panel (原图 / 像素对照区)
        drawReferenceComparisonPanel(c);

        // 2. Center Zoomable/Pannable Pegboard
        c.save();
        c.clipRect(boardViewport);
        solidPaint.setColor(Color.rgb(20, 27, 44));
        c.drawRoundRect(boardViewport, 14f * dp, 14f * dp, solidPaint);

        float cellSz = getBaseCellSize() * zoom;
        float boardPx = cellSz * gridSize;
        float left = boardViewport.centerX() - boardPx * 0.5f + panX;
        float top = boardViewport.centerY() - boardPx * 0.5f + panY;

        solidPaint.setColor(Color.rgb(29, 38, 58));
        c.drawRoundRect(left - 6f * dp, top - 6f * dp, left + boardPx + 6f * dp, top + boardPx + 6f * dp, 10f * dp, 10f * dp, solidPaint);

        // Subtle grid guide lines every 4 cells + crisp Center Point crosshair (中心点)
        strokePaint.setStrokeWidth(1f * dp);
        strokePaint.setColor(Color.argb(42, 160, 190, 235));
        for (int g = 4; g < gridSize; g += 4) {
            c.drawLine(left + g * cellSz, top, left + g * cellSz, top + boardPx, strokePaint);
            c.drawLine(left, top + g * cellSz, left + boardPx, top + g * cellSz, strokePaint);
        }
        float centerBoardX = left + boardPx * 0.5f;
        float centerBoardY = top + boardPx * 0.5f;
        strokePaint.setStrokeWidth(1.6f * dp);
        strokePaint.setColor(Color.argb(150, 255, 196, 112));
        c.drawLine(centerBoardX - cellSz * 0.45f, centerBoardY, centerBoardX + cellSz * 0.45f, centerBoardY, strokePaint);
        c.drawLine(centerBoardX, centerBoardY - cellSz * 0.45f, centerBoardX, centerBoardY + cellSz * 0.45f, strokePaint);
        solidPaint.setColor(Color.argb(215, 255, 206, 120));
        c.drawCircle(centerBoardX, centerBoardY, Math.max(2.6f * dp, cellSz * 0.13f), solidPaint);

        for (int r = 0; r < gridSize; r++) {
            for (int col = 0; col < gridSize; col++) {
                int idx = r * gridSize + col;
                float cx = left + (col + 0.5f) * cellSz;
                float cy = top + (r + 0.5f) * cellSz;

                solidPaint.setColor(Color.rgb(48, 60, 86));
                c.drawCircle(cx, cy, cellSz * 0.14f, solidPaint);

                int tgt = target[idx];
                int placed = cells[idx];

                // Optional subtle ghost overlay only if user explicitly toggles it on; NEVER highlight/circle selected color range!
                if (tgt > 0 && placed == 0 && showGhost) {
                    int tc = palette[tgt];
                    solidPaint.setColor(Color.argb(65, Color.red(tc), Color.green(tc), Color.blue(tc)));
                    c.drawCircle(cx, cy, cellSz * 0.34f, solidPaint);
                }

                if (placed > 0 && placed < palette.length) {
                    float pop = (idx == popAnimCell) ? (1f + popAnimTimer * 0.22f) : 1f;
                    float rad = cellSz * 0.44f * pop;
                    solidPaint.setColor(palette[placed]);
                    c.drawCircle(cx, cy, rad, solidPaint);
                    solidPaint.setColor(Color.rgb(22, 29, 46));
                    c.drawCircle(cx, cy, rad * 0.30f, solidPaint);
                    solidPaint.setColor(Color.argb(95, 255, 255, 255));
                    c.drawCircle(cx - rad * 0.25f, cy - rad * 0.25f, rad * 0.16f, solidPaint);
                }

                int other = 1 - mySeat;
                if (partnerMark[other] == idx) {
                    strokePaint.setStrokeWidth(2.4f * dp);
                    strokePaint.setColor(Color.rgb(255, 198, 102));
                    c.drawRect(cx - cellSz * 0.48f, cy - cellSz * 0.48f, cx + cellSz * 0.48f, cy + cellSz * 0.48f, strokePaint);
                }
            }
        }
        c.restore();

        // Floating Co-op Emojis
        textPaint.setTextSize(22f * dp);
        for (FloatingEmoji fe : emojis) {
            textPaint.setColor(Color.argb((int) (Math.min(1f, fe.life) * 255), 255, 255, 255));
            c.drawText(fe.text, fe.x, fe.y, textPaint);
        }

        // Top Bar
        drawBackButton(c, 10f * dp, 8f * dp);
        textPaint.setTextSize(12.5f * dp);
        textPaint.setColor(Color.rgb(247, 166, 209));
        int pct = totalTarget > 0 ? Math.round(correctCount * 100f / totalTarget) : 0;
        c.drawText("进度 " + correctCount + "/" + totalTarget + " (" + pct + "%)", width * 0.28f, 29f * dp, textPaint);

        boolean canUndo = !undoStack.isEmpty();
        drawTopPill(c, btnUndo, "↩ 撤回", canUndo ? Color.rgb(66, 84, 122) : Color.rgb(32, 40, 58),
            canUndo ? Color.WHITE : Color.rgb(110, 125, 150));
        drawTopPill(c, btnPhoto, "📷 传照片", Color.rgb(66, 136, 245), Color.WHITE);
        drawTopPill(c, btnResetZoom, String.format(Locale.US, "%.1fx 复位", zoom), Color.rgb(40, 52, 78), Color.WHITE);
        drawTopPill(c, btnPoster, "🎨 海报", Color.rgb(247, 144, 198), Color.rgb(18, 22, 34));

        // Clean 3-button hand-craft tools (放豆 / 取色 / 橡皮 — no area auto-fill!)
        String[] toolLabels = {"放豆", "取色", "橡皮"};
        for (int i = 0; i < 3; i++) {
            boolean sel = activeTool == i;
            solidPaint.setColor(sel ? Color.rgb(207, 247, 148) : Color.rgb(26, 35, 56));
            c.drawRoundRect(toolBtns[i], 9f * dp, 9f * dp, solidPaint);
            textPaint.setTextSize(11.5f * dp);
            textPaint.setColor(sel ? Color.rgb(16, 22, 34) : Color.rgb(200, 215, 238));
            c.drawText(toolLabels[i], toolBtns[i].centerX(), toolBtns[i].centerY() + 4f * dp, textPaint);
        }

        // Bottom-left Quick Co-op Emoji Reactions
        for (int i = 0; i < 4; i++) {
            solidPaint.setColor(Color.argb(170, 26, 35, 56));
            c.drawRoundRect(emojiBtns[i], 10f * dp, 10f * dp, solidPaint);
            textPaint.setTextSize(14f * dp);
            textPaint.setColor(Color.WHITE);
            c.drawText(EMOJIS[i], emojiBtns[i].centerX(), emojiBtns[i].centerY() + 5f * dp, textPaint);
        }

        // Right Color Card
        drawColorCardDock(c, width, height);
    }

    private void drawReferenceComparisonPanel(Canvas c) {
        solidPaint.setColor(Color.rgb(22, 30, 48));
        c.drawRoundRect(refPanelRect, 12f * dp, 12f * dp, solidPaint);
        strokePaint.setStrokeWidth(1.5f * dp);
        strokePaint.setColor(Color.rgb(62, 82, 118));
        c.drawRoundRect(refPanelRect, 12f * dp, 12f * dp, strokePaint);

        float pad = 6f * dp;
        float inner = refPanelRect.width() - pad * 2f;
        float il = refPanelRect.left + pad;
        float it = refPanelRect.top + pad;

        if (compareShowPhoto && originalPhoto != null && !originalPhoto.isRecycled()) {
            srcBmpRect.set(0, 0, originalPhoto.getWidth(), originalPhoto.getHeight());
            c.drawBitmap(originalPhoto, srcBmpRect, new RectF(il, it, il + inner, it + inner), bmpPaint);
        } else {
            float cell = inner / gridSize;
            for (int r = 0; r < gridSize; r++) {
                for (int col = 0; col < gridSize; col++) {
                    int v = target[r * gridSize + col];
                    if (v <= 0 || v >= palette.length) continue;
                    solidPaint.setColor(palette[v]);
                    c.drawRect(il + col * cell, it + r * cell, il + (col + 1) * cell, it + (r + 1) * cell, solidPaint);
                }
            }
        }

        // Matching Center Point crosshair on the reference image so player can align easily!
        float refCx = il + inner * 0.5f;
        float refCy = it + inner * 0.5f;
        strokePaint.setStrokeWidth(1.4f * dp);
        strokePaint.setColor(Color.argb(180, 255, 196, 112));
        c.drawLine(refCx - 7f * dp, refCy, refCx + 7f * dp, refCy, strokePaint);
        c.drawLine(refCx, refCy - 7f * dp, refCx, refCy + 7f * dp, strokePaint);
        solidPaint.setColor(Color.argb(225, 255, 206, 120));
        c.drawCircle(refCx, refCy, 2.6f * dp, solidPaint);

        textPaint.setTextSize(10f * dp);
        textPaint.setColor(Color.rgb(175, 200, 232));
        String tag = (originalPhoto != null) ? (compareShowPhoto ? "原图对比（点切像素）" : "像素对比（点切原图）") : "目标对照图（点开关底图）";
        c.drawText(tag, refPanelRect.centerX(), refPanelRect.bottom + 13f * dp, textPaint);
    }

    private void drawColorCardDock(Canvas c, int width, int height) {
        float left = width - 82f * dp;
        float top = 52f * dp;
        c.save();
        c.clipRect(left, top, width - 6f * dp, height - 8f * dp);

        float itemH = 38f * dp;
        for (int i = 0; i < activePaletteIndices.size(); i++) {
            int cIdx = activePaletteIndices.get(i);
            float y = top + i * (itemH + 6f * dp) - paletteScrollY;
            RectF r = swatchRects.get(i);
            r.set(left, y, width - 10f * dp, y + itemH);

            boolean sel = (selectedColor == cIdx && activeTool != TOOL_ERASE);
            solidPaint.setColor(sel ? Color.rgb(52, 68, 104) : Color.rgb(24, 32, 50));
            c.drawRoundRect(r, 10f * dp, 10f * dp, solidPaint);
            if (sel) {
                strokePaint.setStrokeWidth(2f * dp);
                strokePaint.setColor(Color.rgb(207, 247, 148));
                c.drawRoundRect(r, 10f * dp, 10f * dp, strokePaint);
            }

            solidPaint.setColor(palette[cIdx]);
            c.drawCircle(r.left + 16f * dp, r.centerY(), 10f * dp, solidPaint);
            solidPaint.setColor(Color.rgb(24, 32, 50));
            c.drawCircle(r.left + 16f * dp, r.centerY(), 3f * dp, solidPaint);

            int rem = countRemaining(cIdx);
            textPaint.setTextSize(10.5f * dp);
            textPaint.setColor(rem == 0 ? Color.rgb(110, 230, 150) : Color.WHITE);
            String code = cIdx < COLOR_CODES.length ? COLOR_CODES[cIdx] : ("C" + cIdx);
            c.drawText(code + (rem == 0 ? " ✓" : (" ·" + rem)), r.left + 46f * dp, r.centerY() + 4f * dp, textPaint);
        }
        c.restore();
    }

    private int countRemaining(int colorIdx) {
        int rem = 0;
        for (int i = 0; i < target.length; i++) {
            if (target[i] == colorIdx && cells[i] != colorIdx) rem++;
        }
        return rem;
    }

    private void renderPosterStudio(Canvas c, int width, int height) {
        drawBackButton(c, 12f * dp, 9f * dp);
        textPaint.setTextSize(16f * dp);
        textPaint.setColor(Color.rgb(255, 212, 232));
        c.drawText("拼豆海报工坊 · 选相框 · 贴贴纸 · 保存快照", width * 0.52f, 30f * dp, textPaint);

        drawPosterToCanvas(c, posterCardRect);

        float panelLeft = posterCardRect.right + 22f * dp;
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(13f * dp);
        textPaint.setColor(Color.rgb(185, 208, 238));
        c.drawText("1. 选择海报相框", panelLeft, 82f * dp, textPaint);
        c.drawText("2. 点击添加贴纸（可在海报上拖动位置）", panelLeft, 156f * dp, textPaint);
        textPaint.setTextAlign(Paint.Align.CENTER);

        textPaint.setTextSize(11.5f * dp);
        textPaint.setColor(Color.rgb(207, 247, 148));
        if (online) {
            String voteText = (myReplayVote ? "你已投票" : "你未投票") + " · "
                + (partnerReplayVote ? "搭档已投票" : "等待搭档投票");
            c.drawText(("finished".equals(serverPhase) || serverResult != null ? "已完成" : "完成待同步")
                + " · " + voteText, panelLeft, 52f * dp, textPaint);
        } else {
            c.drawText("已完成 · 单人模式可进入下一张图样", panelLeft, 52f * dp, textPaint);
        }

        for (int i = 0; i < 5; i++) {
            boolean sel = frameStyle == i;
            solidPaint.setColor(sel ? Color.rgb(247, 144, 198) : Color.rgb(30, 40, 64));
            c.drawRoundRect(frameBtns[i], 9f * dp, 9f * dp, solidPaint);
            textPaint.setTextSize(11f * dp);
            textPaint.setColor(sel ? Color.rgb(18, 22, 34) : Color.WHITE);
            c.drawText(FRAME_NAMES[i], frameBtns[i].centerX(), frameBtns[i].centerY() + 4f * dp, textPaint);
        }

        for (int i = 0; i < 6; i++) {
            solidPaint.setColor(Color.rgb(30, 40, 64));
            c.drawRoundRect(stickerBtns[i], 10f * dp, 10f * dp, solidPaint);
            textPaint.setTextSize(18f * dp);
            textPaint.setColor(Color.WHITE);
            c.drawText(STICKER_ICONS[i], stickerBtns[i].centerX(), stickerBtns[i].centerY() + 6f * dp, textPaint);
        }

        drawTopPill(c, btnSavePoster, "保存贴纸海报", Color.rgb(44, 58, 86), Color.WHITE);
        drawTopPill(c, btnHdPoster, "高清装裱", Color.rgb(207, 247, 148), Color.rgb(14, 20, 30));
        drawTopPill(c, btnClosePoster, "返回拼豆", Color.rgb(44, 58, 86), Color.WHITE);
        boolean canVote = online && !myReplayVote;
        String replayLabel = online ? (myReplayVote ? "已投票 · 等待搭档" : "↻ 下一张图样（投票）") : "↻ 下一张图样";
        drawTopPill(c, btnReplayPoster, replayLabel,
            canVote || !online ? Color.rgb(207, 247, 148) : Color.rgb(54, 68, 92),
            canVote || !online ? Color.rgb(14, 20, 30) : Color.rgb(170, 185, 210));
    }

    private void openHdPoster() {
        if (host == null) return;
        int size = gridSize;
        int[] placed = cells.clone(), pattern = target.clone(), colors = palette.clone();
        if (placed.length != size * size || pattern.length != placed.length) {
            host.onToast("豆板正在同步，请稍后再试。");
            return;
        }
        JSONArray colorList = new JSONArray(), beads = new JSONArray();
        for (int color : colors) colorList.put(String.format(Locale.US, "#%06x", color & 0xffffff));
        for (int i = 0; i < placed.length; i++) {
            int color = placed[i] > 0 ? placed[i] : pattern[i];
            beads.put(color > 0 && color < colors.length ? color : 0);
        }
        try {
            JSONObject artwork = new JSONObject().put("size", size).put("palette", colorList).put("cells", beads)
                .put("label", correctCount == totalTarget ? "已完成的豆板" : "当前拼豆图样");
            host.onOpenBeadStudio(artwork);
        } catch (org.json.JSONException e) { host.onToast("无法读取当前豆板。"); }
    }

    private void drawPosterToCanvas(Canvas c, RectF rect) {
        int bgCol, borderCol, titleCol;
        if (frameStyle == 0) { bgCol = Color.rgb(248, 246, 240); borderCol = Color.rgb(220, 216, 208); titleCol = Color.rgb(40, 46, 62); }
        else if (frameStyle == 1) { bgCol = Color.rgb(14, 18, 36); borderCol = Color.rgb(92, 224, 255); titleCol = Color.rgb(207, 247, 148); }
        else if (frameStyle == 2) { bgCol = Color.rgb(98, 62, 38); borderCol = Color.rgb(218, 174, 112); titleCol = Color.rgb(252, 236, 204); }
        else if (frameStyle == 3) { bgCol = Color.rgb(255, 236, 244); borderCol = Color.rgb(245, 162, 198); titleCol = Color.rgb(122, 62, 92); }
        else { bgCol = Color.rgb(22, 22, 26); borderCol = Color.rgb(235, 198, 108); titleCol = Color.rgb(240, 232, 210); }

        float pad = rect.width() * 0.08f;
        solidPaint.setColor(bgCol);
        c.drawRoundRect(rect, pad * 0.6f, pad * 0.6f, solidPaint);
        strokePaint.setStrokeWidth(Math.max(3f, rect.width() * 0.015f));
        strokePaint.setColor(borderCol);
        c.drawRoundRect(rect, pad * 0.6f, pad * 0.6f, strokePaint);

        float artSide = rect.width() - pad * 2f;
        float artLeft = rect.left + pad;
        float artTop = rect.top + pad;
        solidPaint.setColor(Color.rgb(24, 30, 44));
        c.drawRoundRect(artLeft, artTop, artLeft + artSide, artTop + artSide, pad * 0.35f, pad * 0.35f, solidPaint);

        float cell = artSide / gridSize;
        for (int r = 0; r < gridSize; r++) {
            for (int col = 0; col < gridSize; col++) {
                int idx = r * gridSize + col;
                int v = cells[idx] > 0 ? cells[idx] : target[idx];
                if (v <= 0 || v >= palette.length) continue;
                float bx = artLeft + col * cell;
                float by = artTop + r * cell;
                solidPaint.setColor(palette[v]);
                c.drawRoundRect(bx + cell * 0.04f, by + cell * 0.04f, bx + cell * 0.96f, by + cell * 0.96f, cell * 0.28f, cell * 0.28f, solidPaint);
                solidPaint.setColor(Color.argb(65, 255, 255, 255));
                c.drawCircle(bx + cell * 0.34f, by + cell * 0.34f, cell * 0.14f, solidPaint);
            }
        }

        float footY = artTop + artSide + (rect.bottom - (artTop + artSide)) * 0.44f;
        textPaint.setColor(titleCol);
        textPaint.setTextSize(rect.width() * 0.068f);
        c.drawText("DUO BEAD STUDIO", rect.centerX(), footY, textPaint);

        textPaint.setTextSize(rect.width() * 0.042f);
        String dateStr = new SimpleDateFormat("yyyy.MM.dd", Locale.US).format(new Date());
        c.drawText("P1 拼 " + placedCount[0] + " 颗 · 搭档拼 " + placedCount[1] + " 颗 · " + dateStr,
            rect.centerX(), footY + rect.width() * 0.075f, textPaint);

        textPaint.setTextSize(rect.width() * 0.14f);
        textPaint.setColor(Color.WHITE);
        for (PosterSticker st : stickers) {
            c.drawText(st.text, rect.left + st.normX * rect.width(), rect.top + st.normY * rect.height(), textPaint);
        }
    }

    private void savePosterToGallery() {
        try {
            Bitmap bmp = Bitmap.createBitmap(1080, 1350, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            drawPosterToCanvas(canvas, new RectF(0, 0, 1080, 1350));

            String filename = "DuoBeads_" + System.currentTimeMillis() + ".png";
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, filename);
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/DuoArcade");
            }
            Uri uri = getContext().getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri != null) {
                try (OutputStream os = getContext().getContentResolver().openOutputStream(uri)) {
                    if (os != null) bmp.compress(Bitmap.CompressFormat.PNG, 100, os);
                }
                sound.playGoal();
                haptics.goal();
                if (host != null) host.onToast("海报已保存到相册 Pictures/DuoArcade！");
            } else if (host != null) {
                host.onToast("保存相册失败，请检查权限");
            }
            bmp.recycle();
        } catch (Throwable t) {
            if (host != null) host.onToast("保存失败: " + t.getMessage());
        }
    }

    private void drawTopPill(Canvas c, RectF r, String label, int bg, int fg) {
        solidPaint.setColor(bg);
        c.drawRoundRect(r, 14f * dp, 14f * dp, solidPaint);
        textPaint.setTextSize(11.5f * dp);
        textPaint.setColor(fg);
        c.drawText(label, r.centerX(), r.centerY() + 4f * dp, textPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        scaleDetector.onTouchEvent(e);
        float x = e.getX(), y = e.getY();
        int action = e.getActionMasked();

        if (posterMode) return handlePosterTouch(x, y, action);

        if (e.getPointerCount() >= 2) {
            if (activeStrokeEdits != null) {
                pushUndoBatch(activeStrokeEdits);
                activeStrokeEdits = null;
            }
            if (action == MotionEvent.ACTION_POINTER_DOWN) {
                isPanning = true;
                lastPanX = (e.getX(0) + e.getX(1)) * 0.5f;
                lastPanY = (e.getY(0) + e.getY(1)) * 0.5f;
            } else if (action == MotionEvent.ACTION_MOVE && isPanning) {
                float cx = (e.getX(0) + e.getX(1)) * 0.5f;
                float cy = (e.getY(0) + e.getY(1)) * 0.5f;
                panX += (cx - lastPanX);
                panY += (cy - lastPanY);
                lastPanX = cx; lastPanY = cy;
            }
            return true;
        }

        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (activeStrokeEdits != null) {
                pushUndoBatch(activeStrokeEdits);
                activeStrokeEdits = null;
            }
            isPanning = false;
            scrollingPalette = false;
            return true;
        }

        if (action == MotionEvent.ACTION_DOWN) {
            if (hitBackButton(x, y)) return true;
            if (btnUndo.contains(x, y)) {
                performMyUndo();
                return true;
            }
            if (btnPhoto.contains(x, y)) {
                haptics.tick();
                if (host != null) host.onRequestPhotoPick();
                return true;
            }
            if (btnResetZoom.contains(x, y)) {
                haptics.tick();
                zoom = 1f; panX = 0f; panY = 0f;
                return true;
            }
            if (btnPoster.contains(x, y)) {
                haptics.tick();
                posterMode = true;
                return true;
            }
            if (refPanelRect.contains(x, y)) {
                haptics.tick();
                if (originalPhoto != null) compareShowPhoto = !compareShowPhoto;
                else showGhost = !showGhost;
                return true;
            }
            for (int i = 0; i < 3; i++) {
                if (toolBtns[i].contains(x, y)) {
                    haptics.tick();
                    activeTool = i;
                    return true;
                }
            }
            for (int i = 0; i < 4; i++) {
                if (emojiBtns[i].contains(x, y)) {
                    haptics.tick();
                    sound.playBeadPop();
                    spawnFloatingEmoji(EMOJIS[i]);
                    if (online && network != null) {
                        try {
                            JSONObject ev = new JSONObject();
                            ev.put("type", "beadReact");
                            ev.put("emoji", EMOJIS[i]);
                            network.sendEvent(ev);
                        } catch (Throwable ignored) {}
                    }
                    return true;
                }
            }
            if (x >= getWidth() - 84f * dp && y >= 50f * dp) {
                scrollingPalette = true;
                lastPalTouchY = y;
                for (int i = 0; i < swatchRects.size(); i++) {
                    if (swatchRects.get(i).contains(x, y)) {
                        selectedColor = activePaletteIndices.get(i);
                        if (activeTool == TOOL_ERASE || activeTool == TOOL_PICK) activeTool = TOOL_BRUSH;
                        haptics.tick();
                        return true;
                    }
                }
                return true;
            }
            if (boardViewport.contains(x, y) && (activeTool == TOOL_BRUSH || activeTool == TOOL_ERASE)) {
                activeStrokeEdits = new ArrayList<>();
            }
        }

        if (scrollingPalette && action == MotionEvent.ACTION_MOVE) {
            float dy = y - lastPalTouchY;
            lastPalTouchY = y;
            float maxScroll = Math.max(0f, activePaletteIndices.size() * 44f * dp - (getHeight() - 70f * dp));
            paletteScrollY = clamp(paletteScrollY - dy, 0f, maxScroll);
            return true;
        }

        if (!isPanning && !scaleDetector.isInProgress() && boardViewport.contains(x, y)) {
            int cellIdx = screenToCell(x, y);
            if (cellIdx >= 0) {
                if (activeTool == TOOL_PICK && action == MotionEvent.ACTION_DOWN) {
                    int picked = target[cellIdx] > 0 ? target[cellIdx] : cells[cellIdx];
                    if (picked > 0) {
                        selectedColor = picked;
                        activeTool = TOOL_BRUSH;
                        sound.playBeadPop();
                        haptics.tick();
                        if (host != null) host.onToast("已取色 " + (picked < COLOR_CODES.length ? COLOR_CODES[picked] : ""));
                    }
                } else if (activeTool == TOOL_ERASE) {
                    placeSingleBead(cellIdx, 0, activeStrokeEdits);
                } else if (activeTool == TOOL_BRUSH) {
                    placeSingleBead(cellIdx, selectedColor, activeStrokeEdits);
                }
            }
        }
        return true;
    }

    private boolean handlePosterTouch(float x, float y, int action) {
        if (action == MotionEvent.ACTION_DOWN) {
            if (hitBackButton(x, y)) return true;
            if (btnReplayPoster.contains(x, y)) {
                haptics.tick();
                if (!online) {
                    loadDefaultPattern((defaultPatternIndex + 1) % DEFAULT_PATTERNS.length);
                } else if (myReplayVote) {
                    if (host != null) host.onToast("已投票，等待搭档确认下一张图样");
                } else if (network != null && network.isOnline()) {
                    myReplayVote = true;
                    network.sendReplay();
                    if (host != null) host.onToast("已投票，等待搭档确认下一张图样");
                } else if (host != null) {
                    host.onToast("当前连接不可用，请恢复连接后再投票");
                }
                return true;
            }
            if (btnClosePoster.contains(x, y)) { haptics.tick(); posterMode = false; return true; }
            if (btnSavePoster.contains(x, y)) { haptics.tick(); savePosterToGallery(); return true; }
            if (btnHdPoster.contains(x, y)) { haptics.tick(); openHdPoster(); return true; }
            for (int i = 0; i < 5; i++) {
                if (frameBtns[i].contains(x, y)) { frameStyle = i; haptics.tick(); return true; }
            }
            for (int i = 0; i < 6; i++) {
                if (stickerBtns[i].contains(x, y)) {
                    PosterSticker st = new PosterSticker();
                    st.text = STICKER_ICONS[i];
                    st.normX = 0.25f + (float) Math.random() * 0.5f;
                    st.normY = 0.22f + (float) Math.random() * 0.45f;
                    stickers.add(st);
                    sound.playBeadPop();
                    haptics.tick();
                    return true;
                }
            }
            for (int i = stickers.size() - 1; i >= 0; i--) {
                PosterSticker st = stickers.get(i);
                float sx = posterCardRect.left + st.normX * posterCardRect.width();
                float sy = posterCardRect.top + st.normY * posterCardRect.height();
                if (Math.hypot(x - sx, y - sy) < 28f * dp) {
                    draggingSticker = st;
                    haptics.tick();
                    return true;
                }
            }
        } else if (action == MotionEvent.ACTION_MOVE && draggingSticker != null) {
            draggingSticker.normX = clamp((x - posterCardRect.left) / posterCardRect.width(), 0.08f, 0.92f);
            draggingSticker.normY = clamp((y - posterCardRect.top) / posterCardRect.height(), 0.08f, 0.92f);
            return true;
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            draggingSticker = null;
        }
        return true;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (originalPhoto != null && !originalPhoto.isRecycled()) originalPhoto.recycle();
    }

    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }
}
