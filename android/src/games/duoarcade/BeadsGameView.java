package games.duoarcade;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.ViewConfiguration;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

public final class BeadsGameView extends GameView {
    private static final int TOOL_BRUSH = 0;
    private static final int TOOL_PICK = 1;
    private static final int TOOL_ERASE = 2;
    private static final String[] TOOL_LABELS = {"放豆", "取色", "橡皮"};
    private static final int[] NEIGHBOR_ROW = {-1, 1, 0, 0};
    private static final int[] NEIGHBOR_COL = {0, 0, -1, 1};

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

    private final NetworkClient network;
    private final boolean online;
    private final int mySeat;
    private final int touchSlop;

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
    private int highlightedCell = -1;
    private int referenceVersion;
    private boolean workshop;
    private boolean starterReference;
    private boolean fillingStarter;
    private int referenceSequence;
    private int submittedVersion;
    private int[] submittedTarget;
    private boolean completionShown;
    private boolean savingSnapshot;
    private JSONArray signatures = new JSONArray().put("").put("");
    private String beadFinish = "raw";
    private int[] remaining = new int[0];
    private String serverPhase = "";
    private String serverResult = null;
    private double lastReaction = -1;
    private boolean myReplayVote = false;
    private int selectedColor = 3;
    private int activeTool = TOOL_BRUSH;
    private boolean showGhost = true;

    // Per-player Undo stack (ONLY my own edits; never undoes partner's edits!)
    private final Deque<List<BeadEdit>> undoStack = new ArrayDeque<>();
    private List<BeadEdit> activeStrokeEdits = null;
    private int[] pendingCellSeq = new int[144];
    private int[] pendingCellValue = new int[144];

    private Bitmap referencePreview;
    private final RectF previewBounds = new RectF();
    private final RectF boardBounds = new RectF();
    private final Paint previewPaint = new Paint();
    private final Paint ghostPaint = new Paint();
    private int heldCell = -1;
    private int strokeCell = -1;
    private final Runnable fillHeldColor = () -> {
        if (heldCell >= 0 && canEdit() && target[heldCell] == selectedColor) {
            int index = heldCell;
            List<BeadEdit> stroke = activeStrokeEdits;
            activeStrokeEdits = null;
            finishStroke();
            floodFillBeads(index, selectedColor, stroke);
        }
    };
    private int pressedBoardCell = -1;
    private float boardPressX, boardPressY;
    private boolean referencePress;
    private float referencePressX, referencePressY;
    private final Runnable showStarterMenu = () -> {
        if (!referencePress || !starterReference || !canEdit()) return;
        referencePress = false;
        int round = serverRound, version = referenceVersion;
        haptics.tick();
        new AlertDialog.Builder(getContext()).setTitle("默认参考图")
            .setItems(new String[] {"一键铺豆"}, (dialog, selection) -> fillStarter(round, version)).show();
    };
    private final Runnable fillPressedColor = () -> {
        int index = pressedBoardCell;
        pressedBoardCell = -1;
        if (index >= 0 && canEdit() && target[index] == selectedColor) {
            floodFillBeads(index, selectedColor, new ArrayList<>());
        }
    };

    // Zoom & Pan
    private float zoom = 1f;
    private float panX = 0f, panY = 0f;
    private final ScaleGestureDetector scaleDetector;
    private boolean isPanning = false;
    private float lastPanX = 0f, lastPanY = 0f;

    // Co-op reactions
    private final List<FloatingEmoji> emojis = new ArrayList<>();
    private int popAnimCell = -1;
    private float popAnimTimer = 0f;

    // UI Hit Rects
    private final RectF refPanelRect = new RectF();
    private final RectF boardViewport = new RectF();
    private final RectF paletteViewport = new RectF();
    private final RectF btnUndo = new RectF();
    private final RectF btnPhoto = new RectF();
    private final RectF btnResetZoom = new RectF();
    private final RectF btnWork = new RectF();
    private final RectF btnSnapshot = new RectF();
    private final RectF btnProgress = new RectF();
    private final RectF[] toolBtns = new RectF[3];
    private final RectF[] emojiBtns = new RectF[4];
    private final List<Integer> activePaletteIndices = new ArrayList<>();
    private final List<RectF> swatchRects = new ArrayList<>();
    private boolean portraitLayout;
    private float paletteScroll;
    private boolean palettePress, paletteMoved;
    private float palettePressAxis, paletteStartScroll;

    // Paints
    private final Paint bgPaint = new Paint();
    private final Paint solidPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public BeadsGameView(Context context, Haptics haptics, SoundEngine sound, NetworkClient network, HostCallback host) {
        super(context, haptics, sound, host);
        this.network = network;
        this.online = network != null && network.isOnline();
        this.mySeat = online ? network.getTicket().seat : 0;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        workshop = !online || network.getTicket().beadWorkshop;
        starterReference = workshop && !online;
        previewPaint.setFilterBitmap(false);
        ghostPaint.setFilterBitmap(false);
        ghostPaint.setAlpha(176);

        bgPaint.setColor(Color.rgb(14, 18, 30));
        strokePaint.setStyle(Paint.Style.STROKE);
        textPaint.setColor(Color.WHITE);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.CENTER);

        for (int i = 0; i < toolBtns.length; i++) toolBtns[i] = new RectF();
        for (int i = 0; i < emojiBtns.length; i++) emojiBtns[i] = new RectF();

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                setZoom(zoom * detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                return true;
            }
        });
        scaleDetector.setQuickScaleEnabled(false);
        if (workshop) {
            BeadReference starter = BeadReference.starter(context);
            resetReference(BeadReference.SIZE, starter.palette, starter.cells);
        } else resetReference(12, MASTER_PALETTE, standardTarget(0));
    }

    private static int[] standardTarget(int pattern) {
        String[] rows = DEFAULT_PATTERNS[Math.max(0, Math.min(DEFAULT_PATTERNS.length - 1, pattern))];
        int[] result = new int[144];
        for (int row = 0; row < 12; row++) {
            for (int col = 0; col < 12; col++) result[row * 12 + col] = rows[row].charAt(col) - '0';
        }
        return result;
    }

    private void resetReference(int size, int[] colors, int[] pattern) {
        finishStroke();
        resetTouch();
        gridSize = size;
        palette = colors;
        target = pattern;
        cells = new int[target.length];
        cellOwner = new int[target.length];
        Arrays.fill(cellOwner, -1);
        pendingCellSeq = new int[target.length];
        pendingCellValue = new int[target.length];
        placedCount[0] = placedCount[1] = 0;
        partnerMark[0] = partnerMark[1] = -1;
        undoStack.clear();
        completionShown = false;
        highlightedCell = -1;
        lastReaction = -1;
        signatures = new JSONArray().put("").put("");
        beadFinish = "raw";
        popAnimCell = -1;
        selectedColor = 0;
        activeTool = TOOL_BRUSH;
        showGhost = true;
        resetZoom();
        int[] pixels = new int[target.length];
        totalTarget = 0;
        for (int i = 0; i < target.length; i++) {
            pixels[i] = palette[target[i]];
            if (target[i] != 0) totalTarget++;
        }
        if (referencePreview != null) referencePreview.recycle();
        referencePreview = Bitmap.createBitmap(pixels, gridSize, gridSize, Bitmap.Config.ARGB_8888);
        rebuildActivePalette();
        recalcCorrect();
    }

    int referenceVersion() { return referenceVersion; }

    int serverRound() { return serverRound; }

    boolean hasRoomWorks() {
        NetworkClient.RoomTicket ticket = online ? network.getTicket() : null;
        return ticket != null && ticket.beadSessions;
    }

    void setLocalFinish(String finish) { beadFinish = finish; }

    boolean hasBeadsPlaced() { return placedCount[0] + placedCount[1] > 0; }

    String replaceReference(int version, JSONObject json) {
        if (version != referenceVersion) return "豆板已换图，请打开最新的豆板再试。";
        try {
            BeadReference reference = BeadReference.fromJson(json);
            if (online) {
                if (!workshop || !canEdit()) return "请等搭档加入并恢复对局后，再更换参考图。";
                json.put("type", "customPattern");
                json.put("referenceVersion", referenceVersion);
                int seq = network.sendEventTracked(json);
                if (seq < 0) return "参考图尚未同步，请重试。";
                referenceSequence = seq;
                submittedVersion = version;
                submittedTarget = reference.cells;
            } else {
                referenceVersion++;
                starterReference = false;
                resetReference(BeadReference.SIZE, reference.palette, reference.cells);
                if (host != null) host.onToast("已换成 96 × 96 参考图");
            }
            return null;
        } catch (Exception e) {
            return "无法转换成参考图，请换一张图片。";
        }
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
        paletteScroll = 0f;
    }

    @Override
    protected void onViewportChanged(int width, int height) {
        finishStroke();
        resetTouch();
        boolean portrait = height > width;
        if (portraitLayout != portrait) paletteScroll = 0f;
        portraitLayout = portrait;
        if (portraitLayout) layoutPortrait(width, height);
        else layoutLandscape(width, height);
        paletteScroll = clamp(paletteScroll, 0f, maxPaletteScroll());
        clampPan();
    }

    private void layoutPortrait(int width, int height) {
        float edge = 12f * dp;
        float right = width - edge;
        btnPhoto.set(right - 84f * dp, 9f * dp, right, 51f * dp);
        refPanelRect.set(right - 76f * dp, 58f * dp, right, 134f * dp);
        btnProgress.set(edge, 58f * dp, refPanelRect.left - 10f * dp, 98f * dp);
        for (int i = 0; i < emojiBtns.length; i++) {
            float left = edge + i * 37f * dp;
            emojiBtns[i].set(left, 101f * dp, left + 33f * dp, 135f * dp);
        }
        boardViewport.set(edge, 148f * dp, right, height - 164f * dp);
        btnResetZoom.set(right - 80f * dp, height - 157f * dp, right, height - 115f * dp);
        btnWork.set(btnResetZoom);
        btnSnapshot.set(btnResetZoom.left - 88f * dp, btnResetZoom.top, btnResetZoom.left - 6f * dp, btnResetZoom.bottom);
        paletteViewport.set(edge, height - 108f * dp, right, height - 61f * dp);

        float gap = 6f * dp;
        float slot = (right - edge + gap) / (toolBtns.length + 1);
        float top = height - 55f * dp;
        for (int i = 0; i < toolBtns.length; i++) {
            float left = edge + slot * i;
            toolBtns[i].set(left, top, left + slot - gap, height - 8f * dp);
        }
        btnUndo.set(edge + slot * toolBtns.length, top, right, height - 8f * dp);
    }

    private void layoutLandscape(int width, int height) {
        float topH = 48f * dp;
        float leftPanelW = Math.min(156f * dp, width * 0.22f);
        float rightW = 86f * dp;

        float btnY = 8f * dp;
        float right = width - 10f * dp;
        float gap = 6f * dp;
        float slot = Math.min(80f * dp, (right - 170f * dp - gap * 3) / 4f);
        btnWork.set(right - slot, btnY, right, 40f * dp);
        btnResetZoom.set(btnWork.left - gap - slot, btnY, btnWork.left - gap, 40f * dp);
        btnPhoto.set(btnResetZoom.left - gap - slot, btnY, btnResetZoom.left - gap, 40f * dp);
        btnUndo.set(btnPhoto.left - gap - slot, btnY, btnPhoto.left - gap, 40f * dp);
        btnProgress.set(93f * dp, btnY, btnUndo.left - gap, 40f * dp);
        btnSnapshot.set(btnWork);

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
        paletteViewport.set(width - 82f * dp, 52f * dp, width - 8f * dp, height - 8f * dp);
    }

    @Override
    public void onServerSnapshot(JSONObject snapshot) {
        if (!online) return;
        JSONObject state = snapshot.optJSONObject("state");
        JSONArray players = snapshot.optJSONArray("players");
        if (state == null || players == null) return;
        try {
            int round = snapshot.getInt("round");
            int version = state.optInt("referenceVersion", 0);
            boolean roundChanged = round != serverRound;
            workshop = state.optBoolean("workshop", false);
            starterReference = workshop && state.optBoolean("starterReference", false);
            if (roundChanged || version != referenceVersion || !workshop) {
                JSONArray colors = state.optJSONArray("customPalette");
                JSONArray pattern = state.optJSONArray("customTarget");
                int size = state.optInt("gridSize", 12);
                int[] nextPalette = MASTER_PALETTE;
                int[] nextTarget = standardTarget(state.optInt("pattern", 0));
                if (colors != null && pattern != null && colors.length() >= 2 && colors.length() <= 24
                        && size >= 8 && size <= BeadReference.SIZE && pattern.length() == size * size) {
                    nextPalette = new int[colors.length()];
                    for (int i = 1; i < colors.length(); i++) nextPalette[i] = Color.parseColor(colors.getString(i));
                    nextTarget = new int[pattern.length()];
                    for (int i = 0; i < pattern.length(); i++) {
                        int color = pattern.getInt(i);
                        if (color < 0 || color >= nextPalette.length) return;
                        nextTarget[i] = color;
                    }
                } else size = 12;
                if (roundChanged || version != referenceVersion || size != gridSize
                        || !Arrays.equals(target, nextTarget) || !Arrays.equals(palette, nextPalette)) {
                    resetReference(size, nextPalette, nextTarget);
                }
            }
            referenceVersion = version;
            serverRound = round;
            serverPhase = snapshot.optString("phase", "");
            serverResult = state.isNull("result") ? null : state.optString("result", null);

            JSONObject me = players.optJSONObject(mySeat);
            myReplayVote = me != null && me.optBoolean("vote", false);
            int myAck = me == null ? 0 : me.optInt("ack", 0);
            boolean playing = "playing".equals(serverPhase);
            boolean keepPending = playing || ("paused".equals(serverPhase) && network.keepsPausedBeads());
            if (referenceSequence > 0 && (myAck >= referenceSequence || !keepPending || roundChanged)) {
                boolean applied = !roundChanged && version > submittedVersion && Arrays.equals(target, submittedTarget);
                if (host != null) host.onToast(applied ? "已为双方更换 96 × 96 参考图" : "新参考图未同步，请重试。");
                referenceSequence = 0;
                submittedTarget = null;
            }
            if (!keepPending) clearPendingCells();

            JSONArray arr = state.optJSONArray("cells");
            if (arr != null && arr.length() == cells.length) {
                for (int i = 0; i < arr.length(); i++) {
                    int nv = arr.getInt(i);
                    if (nv < 0 || nv >= palette.length) continue;
                    int pendingSeq = pendingCellSeq[i];
                    boolean waitingForLocal = keepPending && pendingSeq > myAck;
                    if (waitingForLocal) continue;
                    boolean confirmedLocal = pendingSeq > 0 && pendingSeq <= myAck;
                    if (confirmedLocal) pendingCellSeq[i] = 0;
                    if (nv != cells[i]) {
                        cellOwner[i] = nv == 0 ? -1 : confirmedLocal && nv == pendingCellValue[i] ? mySeat : 1 - mySeat;
                        cells[i] = nv;
                    }
                }
            }
            JSONArray marks = state.optJSONArray("marks");
            if (marks != null) {
                partnerMark[0] = marks.optInt(0, -1);
                partnerMark[1] = marks.optInt(1, -1);
            }
            JSONArray placed = state.optJSONArray("placed");
            if (placed != null) {
                placedCount[0] = placed.optInt(0, 0);
                placedCount[1] = placed.optInt(1, 0);
            }
            JSONArray names = state.optJSONArray("signatures");
            if (names != null) signatures = names;
            beadFinish = state.optString("finish", "raw");
            JSONObject react = state.optJSONObject("react");
            if (react != null && react.optInt("seat", mySeat) != mySeat) {
                double stamp = react.optDouble("at", -1);
                if (stamp != lastReaction) {
                    lastReaction = stamp;
                    String emoji = react.optString("emoji", "");
                    if (!emoji.isEmpty()) spawnFloatingEmoji(emoji);
                }
            }
            recalcCorrect();
        } catch (org.json.JSONException ignored) { }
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

    }

    private boolean isComplete() {
        return totalTarget > 0 && correctCount == totalTarget && (!online || "team".equals(serverResult));
    }

    private boolean canEdit() {
        return !isComplete() && !fillingStarter && referenceSequence == 0 && (!online
            || "playing".equals(serverPhase) && network.canSendInput());
    }

    private void fillStarter(int round, int version) {
        if (!starterReference || !canEdit() || round != serverRound || version != referenceVersion) return;
        if (online) {
            fillingStarter = true;
            network.fillStarter(round, version, error -> {
                fillingStarter = false;
                if (error != null && host != null && isAttachedToWindow()) host.onToast(error);
            });
            return;
        }
        for (int i = 0; i < target.length; i++) {
            if (target[i] == 0 || cells[i] == target[i]) continue;
            cells[i] = target[i];
            cellOwner[i] = mySeat;
            placedCount[mySeat]++;
            partnerMark[mySeat] = i;
        }
        recalcCorrect();
    }

    private void recalcCorrect() {
        if (remaining.length != palette.length) remaining = new int[palette.length];
        Arrays.fill(remaining, 0);
        correctCount = 0;
        for (int i = 0; i < target.length; i++) {
            if (target[i] == 0) continue;
            if (cells[i] == target[i]) correctCount++;
            else remaining[target[i]]++;
        }
        if (isComplete() && !completionShown) {
            completionShown = true;
            sound.playGoal();
            haptics.goal();
            post(() -> { if (isComplete()) openCompletedWork(); });
        }
    }

    private void openCompletedWork() {
        if (host == null || !isComplete()) return;
        try {
            host.onOpenBeadStudio(artwork().put("seat", online ? mySeat : -1)
                .put("round", online ? serverRound : -1).put("referenceVersion", referenceVersion)
                .put("finish", beadFinish).put("signatures", signatures));
        } catch (org.json.JSONException ignored) { }
    }

    private JSONObject artwork() throws org.json.JSONException {
        JSONArray colors = new JSONArray(), picture = new JSONArray();
        for (int color : palette) colors.put(String.format(Locale.US, "#%06x", color & 0xffffff));
        for (int color : cells) picture.put(color);
        return new JSONObject().put("size", gridSize).put("palette", colors).put("cells", picture);
    }

    private void saveSnapshot() {
        if (host == null || savingSnapshot) return;
        try {
            JSONArray guide = new JSONArray();
            for (int color : target) guide.put(color);
            JSONObject local = artwork().put("target", guide);
            if (!online) {
                host.onSaveBeadSnapshot(local, null);
                return;
            }
            savingSnapshot = true;
            network.saveBeads(serverRound, referenceVersion, (saved, error) -> {
                savingSnapshot = false;
                if (host == null) return;
                JSONObject shared = saved == null ? null : saved.optJSONObject("artwork");
                if (shared != null) {
                    host.onSaveBeadSnapshot(shared, "进度已保存 · 房间码 " + saved.optString("code"));
                } else {
                    host.onSaveBeadSnapshot(local, error == null ? "共享进度暂未保存" : error);
                }
            });
        } catch (org.json.JSONException e) {
            host.onToast("无法读取当前豆板。");
        }
    }

    private JSONObject beadEvent(String type, int color) throws org.json.JSONException {
        return new JSONObject().put("type", type).put("color", color).put("referenceVersion", referenceVersion);
    }

    private void placeSingleBead(int idx, int color, List<BeadEdit> batch) {
        if (!canEdit() || idx < 0 || idx >= target.length || target[idx] == 0) return;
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
                JSONObject ev = beadEvent("bead", color).put("index", idx);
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

    private void floodFillBeads(int startIdx, int fillColor, List<BeadEdit> stroke) {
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
            for (int d = 0; d < NEIGHBOR_ROW.length; d++) {
                int nr = r + NEIGHBOR_ROW[d], nc = col + NEIGHBOR_COL[d];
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
                int seq = sendBeadFill(changed, fillColor);
                if (seq < 0) {
                    for (BeadEdit edit : batch) {
                        cells[edit.index] = edit.prevColor;
                        cellOwner[edit.index] = edit.prevOwner;
                        placedCount[mySeat]--;
                    }
                    recalcCorrect();
                    pushUndoBatch(stroke);
                    return;
                }
                for (int i : changed) {
                    pendingCellSeq[i] = seq;
                    pendingCellValue[i] = fillColor;
                }
            }
        }
        stroke.addAll(batch);
        pushUndoBatch(stroke);
    }

    private int sendBeadFill(List<Integer> indices, int color) {
        JSONArray entries = new JSONArray();
        for (int i : indices) entries.put(i);
        try { return network.sendEventTracked(beadEvent("beadFill", color).put("indices", entries)); }
        catch (org.json.JSONException e) { return -1; }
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
            List<List<BeadEdit>> groups = new ArrayList<>(palette.length);
            for (int i = 0; i < palette.length; i++) groups.add(new ArrayList<>());
            for (BeadEdit ed : batch) {
                if (ed.index >= 0 && ed.index < cells.length && cellOwner[ed.index] == mySeat && cells[ed.index] == ed.newColor) {
                    groups.get(ed.prevColor).add(ed);
                }
            }
            int reverted = 0;
            for (int color = 0; color < groups.size(); color++) {
                List<BeadEdit> edits = groups.get(color);
                if (edits.isEmpty()) continue;
                int seq = 0;
                if (online) {
                    List<Integer> indices = new ArrayList<>(edits.size());
                    for (BeadEdit ed : edits) indices.add(ed.index);
                    seq = sendBeadFill(indices, color);
                    if (seq < 0) continue;
                }
                for (BeadEdit ed : edits) {
                    cells[ed.index] = ed.prevColor;
                    cellOwner[ed.index] = ed.prevOwner;
                    pendingCellSeq[ed.index] = seq;
                    pendingCellValue[ed.index] = ed.prevColor;
                    reverted++;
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
        return Math.max(1f, side / gridSize);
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

    private void resetZoom() {
        zoom = 1f;
        panX = panY = 0f;
    }

    private void setZoom(float nextZoom, float x, float y) {
        nextZoom = clamp(nextZoom, 1f, workshop ? 10f : 4f);
        float factor = nextZoom / zoom;
        panX = (panX + boardViewport.centerX() - x) * factor - boardViewport.centerX() + x;
        panY = (panY + boardViewport.centerY() - y) * factor - boardViewport.centerY() + y;
        zoom = nextZoom;
        clampPan();
    }

    private void clampPan() {
        float side = getBaseCellSize() * gridSize * zoom;
        float h = Math.max(0f, (side - boardViewport.width()) / 2f);
        float v = Math.max(0f, (side - boardViewport.height()) / 2f);
        panX = clamp(panX, -h, h);
        panY = clamp(panY, -v, v);
    }

    private boolean needsPhoneFocus() {
        return portraitLayout && gridSize >= 32 && zoom < 10f && getBaseCellSize() * zoom < 18f * dp;
    }

    private void focusBoard(float x, float y) {
        float next = Math.max(zoom, Math.min(10f, 26f * dp / getBaseCellSize()));
        float factor = next / zoom;
        panX = (boardViewport.centerX() + panX - x) * factor;
        panY = (boardViewport.centerY() + panY - y) * factor;
        zoom = next;
        clampPan();
        haptics.tick();
    }

    private void focusMissingBead() {
        if (correctCount >= totalTarget) return;
        for (int step = 1; step <= target.length; step++) {
            int index = (highlightedCell + step) % target.length;
            if (target[index] == 0 || cells[index] == target[index]) continue;
            highlightedCell = index;
            selectTargetColor(index);
            zoom = workshop ? clamp(20f * dp / getBaseCellSize(), 1f, 10f) : 1f;
            float cell = getBaseCellSize() * zoom;
            panX = (gridSize / 2f - index % gridSize - .5f) * cell;
            panY = (gridSize / 2f - index / gridSize - .5f) * cell;
            clampPan();
            haptics.tick();
            return;
        }
    }

    @Override
    protected void renderGame(Canvas c, int width, int height) {
        c.drawRect(0, 0, width, height, bgPaint);
        drawPegboard(c);
        drawReferenceComparisonPanel(c);
        if (portraitLayout) drawPortraitHeader(c, width);
        else drawLandscapeHeader(c);
        drawTools(c);
        drawReactions(c);
        drawColorCardDock(c);
    }

    private void drawPegboard(Canvas c) {
        c.save();
        c.clipRect(boardViewport);
        solidPaint.setColor(Color.rgb(20, 27, 44));
        c.drawRoundRect(boardViewport, 14f * dp, 14f * dp, solidPaint);

        float cellSz = getBaseCellSize() * zoom;
        float boardPx = cellSz * gridSize;
        float left = boardViewport.centerX() - boardPx * 0.5f + panX;
        float top = boardViewport.centerY() - boardPx * 0.5f + panY;
        boardBounds.set(left, top, left + boardPx, top + boardPx);

        solidPaint.setColor(Color.rgb(75, 63, 92));
        c.drawRoundRect(left - 6f * dp, top - 6f * dp, left + boardPx + 6f * dp, top + boardPx + 6f * dp, 10f * dp, 10f * dp, solidPaint);
        solidPaint.setColor(Color.rgb(174, 162, 184));
        c.drawRect(left, top, left + boardPx, top + boardPx, solidPaint);

        if (showGhost) c.drawBitmap(referencePreview, null, boardBounds, ghostPaint);

        // Coarse guide lines stay legible at the overview zoom.
        strokePaint.setStrokeWidth(0.65f * dp);
        strokePaint.setColor(Color.argb(43, 47, 32, 58));
        int group = workshop ? (cellSz >= 8f * dp ? 4 : 8) : 4;
        for (int g = group; g < gridSize; g += group) {
            c.drawLine(left + g * cellSz, top, left + g * cellSz, top + boardPx, strokePaint);
            c.drawLine(left, top + g * cellSz, left + boardPx, top + g * cellSz, strokePaint);
        }
        float centerBoardX = left + boardPx * 0.5f;
        float centerBoardY = top + boardPx * 0.5f;
        strokePaint.setStrokeWidth(dp);
        strokePaint.setColor(Color.argb(120, 255, 245, 231));
        c.drawLine(centerBoardX - cellSz * 0.45f, centerBoardY, centerBoardX + cellSz * 0.45f, centerBoardY, strokePaint);
        c.drawLine(centerBoardX, centerBoardY - cellSz * 0.45f, centerBoardX, centerBoardY + cellSz * 0.45f, strokePaint);
        int firstRow = Math.max(0, (int) Math.floor((boardViewport.top - top) / cellSz));
        int lastRow = Math.min(gridSize, (int) Math.ceil((boardViewport.bottom - top) / cellSz));
        int firstCol = Math.max(0, (int) Math.floor((boardViewport.left - left) / cellSz));
        int lastCol = Math.min(gridSize, (int) Math.ceil((boardViewport.right - left) / cellSz));
        for (int r = firstRow; r < lastRow; r++) {
            for (int col = firstCol; col < lastCol; col++) {
                int idx = r * gridSize + col;
                if (target[idx] == 0) continue;
                float cx = left + (col + 0.5f) * cellSz;
                float cy = top + (r + 0.5f) * cellSz;
                int placed = cells[idx];
                if (placed == 0 && cellSz >= 4f * dp) {
                    solidPaint.setColor(Color.argb(125, 38, 27, 50));
                    c.drawCircle(cx, cy, cellSz * 0.13f, solidPaint);
                }

                if (placed > 0 && placed < palette.length) {
                    float pop = (idx == popAnimCell) ? (1f + popAnimTimer * 0.22f) : 1f;
                    float rad = cellSz * 0.44f * pop;
                    if (cellSz >= 7f * dp) {
                        solidPaint.setColor(Color.argb(96, 46, 34, 58));
                        c.drawCircle(cx, cy + rad * 0.18f, rad, solidPaint);
                    }
                    solidPaint.setColor(palette[placed]);
                    c.drawCircle(cx, cy, rad, solidPaint);
                    solidPaint.setColor(Color.rgb(57, 44, 68));
                    c.drawCircle(cx, cy, rad * 0.30f, solidPaint);
                    if (cellSz >= 7f * dp) {
                        solidPaint.setColor(Color.argb(118, 255, 247, 233));
                        c.drawCircle(cx - rad * 0.38f, cy - rad * 0.38f, rad * 0.17f, solidPaint);
                    }
                }

                int other = 1 - mySeat;
                if (online && partnerMark[other] == idx) {
                    strokePaint.setStrokeWidth(2.4f * dp);
                    strokePaint.setColor(Color.rgb(255, 198, 102));
                    c.drawRect(cx - cellSz * 0.48f, cy - cellSz * 0.48f, cx + cellSz * 0.48f, cy + cellSz * 0.48f, strokePaint);
                }
                if (highlightedCell == idx && placed != target[idx]) {
                    strokePaint.setStrokeWidth(2f * dp);
                    strokePaint.setColor(Color.rgb(215, 255, 164));
                    float radius = cellSz * .51f;
                    c.drawRect(cx - radius, cy - radius, cx + radius, cy + radius, strokePaint);
                }
            }
        }
        c.restore();
    }

    private void drawPortraitHeader(Canvas c, int width) {
        backBtnRect.set(12f * dp, 9f * dp, 86f * dp, 51f * dp);
        drawTopPill(c, backBtnRect, "‹ 返回", Color.rgb(28, 38, 63), Color.WHITE);
        textPaint.setTextSize(18f * dp);
        textPaint.setColor(Color.WHITE);
        c.drawText("拼豆工坊", width / 2f, 37f * dp, textPaint);

        float left = 12f * dp, right = refPanelRect.left - 10f * dp;
        solidPaint.setColor(Color.rgb(23, 32, 53));
        c.drawRoundRect(left, 58f * dp, right, 134f * dp, 13f * dp, 13f * dp, solidPaint);
        float inset = left + 12f * dp;
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(16f * dp);
        textPaint.setColor(Color.rgb(253, 225, 239));
        c.drawText(correctCount + " / " + totalTarget + " 颗", inset, 82f * dp, textPaint);
        if (correctCount < totalTarget && btnProgress.width() >= 160f * dp) {
            textPaint.setTextAlign(Paint.Align.RIGHT);
            textPaint.setTextSize(10.5f * dp);
            c.drawText("找漏豆", right - 12f * dp, 81f * dp, textPaint);
            textPaint.setTextAlign(Paint.Align.LEFT);
        }
        drawProgressTrack(c, inset, 91f * dp, right - 12f * dp, 4f * dp);
        if (!online) {
            textPaint.setTextSize(11.5f * dp);
            textPaint.setColor(Color.rgb(173, 191, 220));
            c.drawText(gridSize + " × " + gridSize + " 格", inset, 119f * dp, textPaint);
        }

        textPaint.setTextSize(11.5f * dp);
        textPaint.setColor(Color.rgb(180, 197, 222));
        String hint = needsPhoneFocus() ? "点图案定位放大"
            : workshop ? "双指移动 · 长按连填" : "双指移动或缩放";
        c.drawText(hint, left + 2f * dp, btnResetZoom.centerY() + 4f * dp, textPaint);
        textPaint.setTextAlign(Paint.Align.CENTER);
        drawWorkActions(c);
    }

    private void drawLandscapeHeader(Canvas c) {
        drawBackButton(c, 10f * dp, 8f * dp);
        solidPaint.setColor(Color.rgb(25, 33, 55));
        c.drawRoundRect(btnProgress, 10f * dp, 10f * dp, solidPaint);
        textPaint.setTextSize(11.5f * dp);
        textPaint.setColor(Color.rgb(247, 166, 209));
        c.drawText(correctCount + " / " + totalTarget, btnProgress.centerX(), btnProgress.top + 13f * dp, textPaint);
        textPaint.setTextSize(9.5f * dp);
        textPaint.setColor(Color.rgb(187, 201, 225));
        int missing = totalTarget - correctCount;
        String detail = missing > 0 ? "找漏豆 · " + missing : isComplete() ? "已完成" : "同步中";
        c.drawText(detail, btnProgress.centerX(), btnProgress.top + 25f * dp, textPaint);
        float halfTrack = Math.min(52f * dp, (btnProgress.width() - 16f * dp) * .5f);
        drawProgressTrack(c, btnProgress.centerX() - halfTrack, btnProgress.bottom - 3.5f * dp,
            btnProgress.centerX() + halfTrack, 1.5f * dp);
        drawWorkActions(c);
        textPaint.setTextSize(10.5f * dp);
        textPaint.setColor(Color.rgb(176, 187, 214));
        if (workshop) c.drawText("长按可连填同色", refPanelRect.centerX(), toolBtns[0].bottom + 16f * dp, textPaint);
    }

    private void drawProgressTrack(Canvas c, float left, float top, float right, float height) {
        solidPaint.setColor(Color.rgb(51, 61, 86));
        c.drawRoundRect(left, top, right, top + height, height / 2f, height / 2f, solidPaint);
        if (correctCount > 0 && totalTarget > 0) {
            solidPaint.setColor(Color.rgb(247, 166, 209));
            float end = left + (right - left) * correctCount / totalTarget;
            c.drawRoundRect(left, top, end, top + height, height / 2f, height / 2f, solidPaint);
        }
    }

    private void drawWorkActions(Canvas c) {
        boolean completed = isComplete();
        if (workshop || completed) {
            String change = completed ? (myReplayVote ? "等搭档" : "再拼一次")
                : referenceSequence > 0 ? "同步中" : "换参考图";
            drawTopPill(c, btnPhoto, change, Color.rgb(58, 60, 96), Color.WHITE);
        }
        if (!portraitLayout || !completed) {
            String zoomLabel = zoom > 1f ? portraitLayout ? "全图" : "复位" : "放大";
            drawTopPill(c, btnResetZoom, zoomLabel, Color.rgb(40, 52, 78), Color.WHITE);
        }
        if (completed) drawTopPill(c, btnWork, "烫豆成品", Color.rgb(247, 144, 198), Color.rgb(18, 22, 34));
        else drawTopPill(c, btnSnapshot, savingSnapshot ? "保存中" : "保存快照",
            Color.rgb(58, 60, 96), Color.WHITE);
    }

    private void drawTools(Canvas c) {
        for (int i = 0; i < toolBtns.length; i++) {
            boolean sel = activeTool == i;
            solidPaint.setColor(sel ? Color.rgb(207, 247, 148) : Color.rgb(26, 35, 56));
            float radius = (portraitLayout ? 13f : 9f) * dp;
            c.drawRoundRect(toolBtns[i], radius, radius, solidPaint);
            textPaint.setTextSize((portraitLayout ? 14f : 11.5f) * dp);
            textPaint.setColor(sel ? Color.rgb(16, 22, 34) : Color.rgb(200, 215, 238));
            c.drawText(TOOL_LABELS[i], toolBtns[i].centerX(), toolBtns[i].centerY() + 4f * dp, textPaint);
        }
        boolean canUndo = canEdit() && !undoStack.isEmpty();
        drawTopPill(c, btnUndo, "撤回", canUndo ? Color.rgb(66, 84, 122) : Color.rgb(32, 40, 58),
            canUndo ? Color.WHITE : Color.rgb(110, 125, 150));
    }

    private void drawReactions(Canvas c) {
        textPaint.setTextSize(22f * dp);
        for (FloatingEmoji fe : emojis) {
            textPaint.setColor(Color.argb((int) (Math.min(1f, fe.life) * 255), 255, 255, 255));
            c.drawText(fe.text, fe.x, fe.y, textPaint);
        }

        for (int i = 0; online && i < emojiBtns.length; i++) {
            solidPaint.setColor(Color.argb(170, 26, 35, 56));
            c.drawRoundRect(emojiBtns[i], 10f * dp, 10f * dp, solidPaint);
            textPaint.setTextSize(14f * dp);
            textPaint.setColor(Color.WHITE);
            c.drawText(EMOJIS[i], emojiBtns[i].centerX(), emojiBtns[i].centerY() + 5f * dp, textPaint);
        }

    }

    private void drawReferenceComparisonPanel(Canvas c) {
        solidPaint.setColor(Color.rgb(22, 30, 48));
        c.drawRoundRect(refPanelRect, 12f * dp, 12f * dp, solidPaint);
        strokePaint.setStrokeWidth(1.5f * dp);
        strokePaint.setColor(Color.rgb(62, 82, 118));
        c.drawRoundRect(refPanelRect, 12f * dp, 12f * dp, strokePaint);

        previewBounds.set(refPanelRect);
        previewBounds.inset(5f * dp, 5f * dp);
        solidPaint.setColor(Color.rgb(255, 246, 233));
        c.drawRoundRect(previewBounds, 7f * dp, 7f * dp, solidPaint);
        c.drawBitmap(referencePreview, null, previewBounds, previewPaint);
        if (!portraitLayout) {
            textPaint.setTextSize(10f * dp);
            textPaint.setColor(Color.rgb(175, 200, 232));
            c.drawText(gridSize + " × " + gridSize + " 参考图 · 显隐底图",
                refPanelRect.centerX(), refPanelRect.bottom + 13f * dp, textPaint);
        } else if (zoom > 1f) {
            float scale = previewBounds.width() / boardBounds.width();
            float left = previewBounds.left + Math.max(0f, boardViewport.left - boardBounds.left) * scale;
            float top = previewBounds.top + Math.max(0f, boardViewport.top - boardBounds.top) * scale;
            float right = previewBounds.right - Math.max(0f, boardBounds.right - boardViewport.right) * scale;
            float bottom = previewBounds.bottom - Math.max(0f, boardBounds.bottom - boardViewport.bottom) * scale;
            strokePaint.setStrokeWidth(1.5f * dp);
            strokePaint.setColor(Color.rgb(118, 73, 140));
            c.drawRect(left, top, right, bottom, strokePaint);
        }
    }

    private float paletteStep() { return (portraitLayout ? 66f : 44f) * dp; }

    private float maxPaletteScroll() {
        float span = portraitLayout ? paletteViewport.width() : paletteViewport.height();
        return Math.max(0f, activePaletteIndices.size() * paletteStep() - 6f * dp - span);
    }

    private void drawColorCardDock(Canvas c) {
        c.save();
        c.clipRect(paletteViewport);

        float step = paletteStep();
        for (int i = 0; i < activePaletteIndices.size(); i++) {
            int cIdx = activePaletteIndices.get(i);
            float offset = i * step - paletteScroll;
            RectF r = swatchRects.get(i);
            if (portraitLayout) {
                float left = paletteViewport.left + offset;
                r.set(left, paletteViewport.top + dp, left + step - 6f * dp, paletteViewport.bottom - dp);
            } else {
                float top = paletteViewport.top + offset;
                r.set(paletteViewport.left, top, paletteViewport.right - 2f * dp, top + step - 6f * dp);
            }
            if (!RectF.intersects(r, paletteViewport)) continue;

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

            int rem = remaining[cIdx];
            textPaint.setTextSize(10.5f * dp);
            textPaint.setColor(rem == 0 ? Color.rgb(110, 230, 150) : Color.WHITE);
            c.drawText(rem == 0 ? "✓" : Integer.toString(rem), r.left + (portraitLayout ? 42f : 46f) * dp,
                r.centerY() + 4f * dp, textPaint);
        }
        c.restore();
    }

    private void drawTopPill(Canvas c, RectF r, String label, int bg, int fg) {
        solidPaint.setColor(bg);
        c.drawRoundRect(r, 14f * dp, 14f * dp, solidPaint);
        textPaint.setTextSize(11.5f * dp);
        textPaint.setColor(fg);
        c.drawText(label, r.centerX(), r.centerY() + 4f * dp, textPaint);
    }

    private void finishStroke() {
        removeCallbacks(fillHeldColor);
        heldCell = -1;
        strokeCell = -1;
        if (activeStrokeEdits != null) {
            pushUndoBatch(activeStrokeEdits);
            activeStrokeEdits = null;
        }
    }

    private void cancelBoardPress() {
        removeCallbacks(fillPressedColor);
        pressedBoardCell = -1;
    }

    private void cancelReferencePress() {
        removeCallbacks(showStarterMenu);
        referencePress = false;
    }

    private void resetTouch() {
        cancelBoardPress();
        cancelReferencePress();
        isPanning = false;
        palettePress = false;
        paletteMoved = false;
    }

    private void chooseSwatch(float x, float y) {
        for (int i = 0; i < swatchRects.size(); i++) {
            if (!swatchRects.get(i).contains(x, y)) continue;
            selectedColor = activePaletteIndices.get(i);
            activeTool = TOOL_BRUSH;
            haptics.tick();
            break;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        scaleDetector.onTouchEvent(e);
        float x = e.getX(), y = e.getY();
        int action = e.getActionMasked();

        if (e.getPointerCount() >= 2) {
            finishStroke();
            cancelBoardPress();
            cancelReferencePress();
            palettePress = false;
            if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_MOVE) {
                float cx = (e.getX(0) + e.getX(1)) * 0.5f;
                float cy = (e.getY(0) + e.getY(1)) * 0.5f;
                if (isPanning && action == MotionEvent.ACTION_MOVE) {
                    panX += cx - lastPanX;
                    panY += cy - lastPanY;
                    clampPan();
                }
                isPanning = true;
                lastPanX = cx;
                lastPanY = cy;
            }
            return true;
        }

        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (action == MotionEvent.ACTION_UP) {
                if (referencePress && refPanelRect.contains(x, y)) {
                    showGhost = !showGhost;
                    haptics.tick();
                }
                if (palettePress && !paletteMoved && paletteViewport.contains(x, y)) chooseSwatch(x, y);
                if (pressedBoardCell >= 0 && boardViewport.contains(x, y)) {
                    if (needsPhoneFocus()) focusBoard(boardPressX, boardPressY);
                    else if (canEdit()) startStroke(pressedBoardCell);
                } else if (activeStrokeEdits != null && !isPanning) continueStroke(x, y);
            }
            finishStroke();
            resetTouch();
            return true;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            isPanning = false;
            if (hitBackButton(x, y)) return true;
            if (btnProgress.contains(x, y)) {
                if (canEdit()) focusMissingBead();
                return true;
            }
            if (btnUndo.contains(x, y)) {
                if (canEdit()) performMyUndo();
                return true;
            }
            if (btnPhoto.contains(x, y) && (workshop || isComplete())) {
                if (isComplete()) replayWork();
                else if (host != null && (canEdit() || hasRoomWorks() && serverRound > 0)) host.onChooseBeadReference();
                return true;
            }
            if (btnWork.contains(x, y) && isComplete()) {
                openCompletedWork();
                return true;
            }
            if (btnSnapshot.contains(x, y) && !isComplete()) {
                saveSnapshot();
                return true;
            }
            if (btnResetZoom.contains(x, y)) {
                if (zoom > 1f) {
                    resetZoom();
                    haptics.tick();
                } else if (portraitLayout && workshop) {
                    focusBoard(boardViewport.centerX(), boardViewport.centerY());
                } else {
                    setZoom(workshop ? 4f : 2f, boardViewport.centerX(), boardViewport.centerY());
                    haptics.tick();
                }
                return true;
            }
            if (refPanelRect.contains(x, y)) {
                referencePress = true;
                referencePressX = x;
                referencePressY = y;
                if (starterReference && canEdit()) postDelayed(showStarterMenu, ViewConfiguration.getLongPressTimeout());
                return true;
            }
            for (int i = 0; i < toolBtns.length; i++) {
                if (toolBtns[i].contains(x, y)) {
                    haptics.tick();
                    activeTool = i;
                    return true;
                }
            }
            for (int i = 0; online && i < emojiBtns.length; i++) {
                if (emojiBtns[i].contains(x, y)) {
                    haptics.tick();
                    sound.playBeadPop();
                    spawnFloatingEmoji(EMOJIS[i]);
                    try { network.sendEvent(new JSONObject().put("type", "beadReact").put("emoji", EMOJIS[i])); }
                    catch (org.json.JSONException ignored) { }
                    return true;
                }
            }
            if (paletteViewport.contains(x, y)) {
                palettePress = true;
                palettePressAxis = portraitLayout ? x : y;
                paletteStartScroll = paletteScroll;
                return true;
            }
            if (boardViewport.contains(x, y)) {
                int index = screenToCell(x, y);
                if (index < 0) return true;
                if (portraitLayout && (canEdit() || needsPhoneFocus())) {
                    pressedBoardCell = index;
                    boardPressX = x;
                    boardPressY = y;
                    if (canEdit() && !needsPhoneFocus() && workshop && activeTool == TOOL_BRUSH
                        && target[index] == selectedColor) {
                        postDelayed(fillPressedColor, 460L);
                    }
                } else if (canEdit()) startStroke(index);
                return true;
            }
        }

        if (action != MotionEvent.ACTION_MOVE) return true;
        if (referencePress) {
            if (!refPanelRect.contains(x, y) || Math.abs(x - referencePressX) > touchSlop
                    || Math.abs(y - referencePressY) > touchSlop) cancelReferencePress();
            return true;
        }
        if (palettePress) {
            float delta = (portraitLayout ? x : y) - palettePressAxis;
            if (paletteMoved || Math.abs(delta) > touchSlop) {
                paletteMoved = true;
                paletteScroll = clamp(paletteStartScroll - delta, 0f, maxPaletteScroll());
            }
            return true;
        }
        if (pressedBoardCell >= 0 && (Math.abs(x - boardPressX) > touchSlop || Math.abs(y - boardPressY) > touchSlop)) {
            int index = pressedBoardCell;
            cancelBoardPress();
            if (canEdit() && !needsPhoneFocus()) startStroke(index);
        }
        if (activeStrokeEdits != null && !isPanning) continueStroke(x, y);
        return true;
    }

    private void continueStroke(float x, float y) {
        int index = boardViewport.contains(x, y) ? screenToCell(x, y) : -1;
        if (index != heldCell) removeCallbacks(fillHeldColor);
        if (index >= 0) {
            int color = activeTool == TOOL_ERASE ? 0 : selectedColor;
            if (strokeCell < 0) placeSingleBead(index, color, activeStrokeEdits);
            else dragBeads(strokeCell, index, color);
        }
        strokeCell = index;
    }

    private void selectTargetColor(int index) {
        selectedColor = target[index];
        activeTool = TOOL_BRUSH;
        int swatch = activePaletteIndices.indexOf(selectedColor);
        if (swatch < 0) return;
        float start = swatch * paletteStep();
        float end = start + paletteStep() - 6f * dp;
        float visible = portraitLayout ? paletteViewport.width() : paletteViewport.height();
        paletteScroll = clamp(Math.min(start, Math.max(paletteScroll, end - visible)), 0f, maxPaletteScroll());
    }

    private void startStroke(int index) {
        if (index < 0) return;
        if (activeTool == TOOL_PICK) {
            if (target[index] > 0) {
                selectTargetColor(index);
                haptics.tick();
            }
            return;
        }
        activeStrokeEdits = new ArrayList<>();
        strokeCell = index;
        placeSingleBead(index, activeTool == TOOL_ERASE ? 0 : selectedColor, activeStrokeEdits);
        if (workshop && activeTool == TOOL_BRUSH && target[index] == selectedColor) {
            heldCell = index;
            postDelayed(fillHeldColor, 460L);
        }
    }

    private void dragBeads(int from, int to, int color) {
        int x = from % gridSize, y = from / gridSize, endX = to % gridSize, endY = to / gridSize;
        int dx = Math.abs(endX - x), dy = -Math.abs(endY - y);
        int stepX = x < endX ? 1 : -1, stepY = y < endY ? 1 : -1;
        int error = dx + dy;
        while (x != endX || y != endY) {
            int step = 2 * error;
            if (step >= dy) { error += dy; x += stepX; }
            if (step <= dx) { error += dx; y += stepY; }
            placeSingleBead(y * gridSize + x, color, activeStrokeEdits);
        }
    }

    private void replayWork() {
        if (!online) {
            referenceVersion++;
            resetReference(gridSize, palette, target);
        } else if (!myReplayVote) {
            network.sendReplay(referenceVersion);
        }
        haptics.tick();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        finishStroke();
        resetTouch();
        host = null;
        if (referencePreview != null) referencePreview.recycle();
    }

    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }
}
