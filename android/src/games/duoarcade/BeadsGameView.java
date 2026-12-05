package games.duoarcade;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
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
    private int referenceVersion;
    private boolean workshop;
    private int referenceSequence;
    private int submittedVersion;
    private int[] submittedTarget;
    private boolean completionShown;
    private JSONArray signatures = new JSONArray().put("").put("");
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
    private final RectF ghostBounds = new RectF();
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
    private final RectF btnUndo = new RectF();
    private final RectF btnPhoto = new RectF();
    private final RectF btnResetZoom = new RectF();
    private final RectF btnWork = new RectF();
    private final RectF[] toolBtns = new RectF[3];
    private final RectF[] emojiBtns = new RectF[4];
    private final List<Integer> activePaletteIndices = new ArrayList<>();
    private final List<RectF> swatchRects = new ArrayList<>();
    private float paletteScrollY = 0f;
    private boolean scrollingPalette = false;
    private float lastPalTouchY = 0f;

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
        workshop = !online || network.getTicket().beadWorkshop;
        ghostPaint.setAlpha(94);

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
        lastReaction = -1;
        signatures = new JSONArray().put("").put("");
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
        paletteScrollY = 0f;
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
        btnWork.set(width - 90f * dp, btnY, width - 10f * dp, btnY + btnH);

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
            if (referenceSequence > 0 && (myAck >= referenceSequence || !playing || roundChanged)) {
                boolean applied = !roundChanged && version > submittedVersion && Arrays.equals(target, submittedTarget);
                if (host != null) host.onToast(applied ? "已为双方更换 96 × 96 参考图" : "新参考图未同步，请重试。");
                referenceSequence = 0;
                submittedTarget = null;
            }
            if (!playing) clearPendingCells();

            JSONArray arr = state.optJSONArray("cells");
            if (arr != null && arr.length() == cells.length) {
                for (int i = 0; i < arr.length(); i++) {
                    int nv = arr.getInt(i);
                    if (nv < 0 || nv >= palette.length) continue;
                    int pendingSeq = pendingCellSeq[i];
                    boolean waitingForLocal = playing && pendingSeq > myAck;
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
        return !isComplete() && referenceSequence == 0 && (!online || "playing".equals(serverPhase));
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
            JSONArray colors = new JSONArray(), picture = new JSONArray();
            for (int color : palette) colors.put(String.format(Locale.US, "#%06x", color & 0xffffff));
            for (int color : cells) picture.put(color);
            host.onOpenBeadStudio(new JSONObject().put("size", gridSize).put("palette", colors)
                .put("cells", picture).put("seat", online ? mySeat : -1)
                .put("round", online ? serverRound : -1).put("signatures", signatures));
        } catch (org.json.JSONException ignored) { }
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

    @Override
    protected void renderGame(Canvas c, int width, int height) {
        c.drawRect(0, 0, width, height, bgPaint);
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

        if (showGhost) {
            ghostBounds.set(left, top, left + boardPx, top + boardPx);
            c.drawBitmap(referencePreview, null, ghostBounds, ghostPaint);
        }

        // Coarse guide lines stay legible at the overview zoom.
        strokePaint.setStrokeWidth(dp);
        strokePaint.setColor(Color.argb(42, 160, 190, 235));
        int group = workshop ? (cellSz >= 8f * dp ? 4 : 8) : 4;
        for (int g = group; g < gridSize; g += group) {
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
                    solidPaint.setColor(Color.argb(128, 12, 15, 25));
                    c.drawCircle(cx, cy, cellSz * 0.13f, solidPaint);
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
                if (online && partnerMark[other] == idx) {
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

        boolean editable = canEdit();
        boolean completed = isComplete();
        boolean canUndo = editable && !undoStack.isEmpty();
        drawTopPill(c, btnUndo, "撤回", canUndo ? Color.rgb(66, 84, 122) : Color.rgb(32, 40, 58),
            canUndo ? Color.WHITE : Color.rgb(110, 125, 150));
        if (workshop || completed) {
            String change = completed ? (myReplayVote ? "等搭档" : "再拼一次")
                : referenceSequence > 0 ? "同步中" : "换参考图";
            drawTopPill(c, btnPhoto, change, Color.rgb(58, 60, 96), Color.WHITE);
        }
        drawTopPill(c, btnResetZoom, zoom > 1f ? "复位" : "放大", Color.rgb(40, 52, 78), Color.WHITE);
        if (completed) drawTopPill(c, btnWork, "保存作品", Color.rgb(247, 144, 198), Color.rgb(18, 22, 34));

        String[] toolLabels = {"放豆", "取色", "橡皮"};
        for (int i = 0; i < 3; i++) {
            boolean sel = activeTool == i;
            solidPaint.setColor(sel ? Color.rgb(207, 247, 148) : Color.rgb(26, 35, 56));
            c.drawRoundRect(toolBtns[i], 9f * dp, 9f * dp, solidPaint);
            textPaint.setTextSize(11.5f * dp);
            textPaint.setColor(sel ? Color.rgb(16, 22, 34) : Color.rgb(200, 215, 238));
            c.drawText(toolLabels[i], toolBtns[i].centerX(), toolBtns[i].centerY() + 4f * dp, textPaint);
        }

        textPaint.setTextSize(10.5f * dp);
        textPaint.setColor(Color.rgb(176, 187, 214));
        if (workshop) c.drawText("长按可连填同色", refPanelRect.centerX(), toolBtns[0].bottom + 16f * dp, textPaint);

        // Quick reactions are available in shared rooms.
        for (int i = 0; online && i < 4; i++) {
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

        previewBounds.set(refPanelRect);
        previewBounds.inset(5f * dp, 5f * dp);
        solidPaint.setColor(Color.rgb(255, 246, 233));
        c.drawRoundRect(previewBounds, 7f * dp, 7f * dp, solidPaint);
        c.drawBitmap(referencePreview, null, previewBounds, previewPaint);
        textPaint.setTextSize(10f * dp);
        textPaint.setColor(Color.rgb(175, 200, 232));
        c.drawText(gridSize + " × " + gridSize + " 参考图 · 显隐底图",
            refPanelRect.centerX(), refPanelRect.bottom + 13f * dp, textPaint);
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

            int rem = remaining[cIdx];
            textPaint.setTextSize(10.5f * dp);
            textPaint.setColor(rem == 0 ? Color.rgb(110, 230, 150) : Color.WHITE);
            c.drawText(rem == 0 ? "✓" : Integer.toString(rem), r.left + 46f * dp, r.centerY() + 4f * dp, textPaint);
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

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        scaleDetector.onTouchEvent(e);
        float x = e.getX(), y = e.getY();
        int action = e.getActionMasked();

        if (e.getPointerCount() >= 2) {
            finishStroke();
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
            finishStroke();
            isPanning = false;
            scrollingPalette = false;
            return true;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            isPanning = false;
            if (hitBackButton(x, y)) return true;
            if (btnUndo.contains(x, y)) {
                if (canEdit()) performMyUndo();
                return true;
            }
            if (btnPhoto.contains(x, y) && (workshop || isComplete())) {
                if (isComplete()) replayWork();
                else if (canEdit() && host != null) host.onChooseBeadReference();
                return true;
            }
            if (btnResetZoom.contains(x, y)) {
                if (zoom > 1f) resetZoom();
                else setZoom(workshop ? 4f : 2f, boardViewport.centerX(), boardViewport.centerY());
                haptics.tick();
                return true;
            }
            if (btnWork.contains(x, y) && isComplete()) {
                openCompletedWork();
                return true;
            }
            if (refPanelRect.contains(x, y)) {
                showGhost = !showGhost;
                haptics.tick();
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
            if (x >= getWidth() - 84f * dp && y >= 50f * dp) {
                scrollingPalette = true;
                lastPalTouchY = y;
                for (int i = 0; i < swatchRects.size(); i++) {
                    if (swatchRects.get(i).contains(x, y)) {
                        selectedColor = activePaletteIndices.get(i);
                        activeTool = TOOL_BRUSH;
                        haptics.tick();
                        return true;
                    }
                }
                return true;
            }
            if (canEdit() && boardViewport.contains(x, y)) {
                startStroke(screenToCell(x, y));
                return true;
            }
        }

        if (action == MotionEvent.ACTION_MOVE && scrollingPalette) {
            float dy = y - lastPalTouchY;
            lastPalTouchY = y;
            float maxScroll = Math.max(0f, activePaletteIndices.size() * 44f * dp - (getHeight() - 70f * dp));
            paletteScrollY = clamp(paletteScrollY - dy, 0f, maxScroll);
        } else if (action == MotionEvent.ACTION_MOVE && activeStrokeEdits != null && !isPanning) {
            int index = boardViewport.contains(x, y) ? screenToCell(x, y) : -1;
            if (index != heldCell) removeCallbacks(fillHeldColor);
            if (index >= 0) {
                int color = activeTool == TOOL_ERASE ? 0 : selectedColor;
                if (strokeCell < 0) placeSingleBead(index, color, activeStrokeEdits);
                else dragBeads(strokeCell, index, color);
            }
            strokeCell = index;
        }
        return true;
    }

    private void startStroke(int index) {
        if (index < 0) return;
        if (activeTool == TOOL_PICK) {
            if (target[index] > 0) {
                selectedColor = target[index];
                activeTool = TOOL_BRUSH;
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
            network.sendReplay();
        }
        haptics.tick();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        finishStroke();
        host = null;
        if (referencePreview != null) referencePreview.recycle();
    }

    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }
}
