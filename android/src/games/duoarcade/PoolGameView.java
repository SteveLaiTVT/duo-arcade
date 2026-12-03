package games.duoarcade;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import org.json.JSONArray;
import org.json.JSONObject;

public final class PoolGameView extends GameView {
    private static final float WORLD_W = 800f;
    private static final float WORLD_H = 440f;
    private static final float BALL_R = 11.5f;

    // Inner felt cushion boundaries
    private static final float FELT_L = 56f;
    private static final float FELT_R = 744f;
    private static final float FELT_T = 56f;
    private static final float FELT_B = 384f;

    // Outward-extended pockets (recessed into the wooden rails, NOT intruding into felt!)
    private static final float[][] POCKETS = {
        {42f, 42f}, {400f, 34f}, {758f, 42f},
        {42f, 398f}, {400f, 406f}, {758f, 398f}
    };
    private static final float POCKET_DROP_R = 21.5f;

    // 12 rounded cushion jaw knuckles flanking the 6 outward pocket mouths (creates real 卡口 & 大力回弹!)
    private static final float JAW_R = 8.5f;
    private static final float[][] JAWS = {
        // Top-left corner jaws
        {85f, 47.5f}, {47.5f, 85f},
        // Top-middle side jaws
        {373f, 47.5f}, {427f, 47.5f},
        // Top-right corner jaws
        {715f, 47.5f}, {752.5f, 85f},
        // Bottom-left corner jaws
        {85f, 392.5f}, {47.5f, 355f},
        // Bottom-middle side jaws
        {373f, 392.5f}, {427f, 392.5f},
        // Bottom-right corner jaws
        {715f, 392.5f}, {752.5f, 355f}
    };

    // Standard 8-Ball colors (1-7 solid, 8 black, 9-15 stripe)
    private static final int[] BASE_COLORS = {
        Color.rgb(248, 250, 252), // 0 Cue
        Color.rgb(250, 204, 21),  // 1/9 Yellow
        Color.rgb(46, 118, 240),  // 2/10 Blue
        Color.rgb(232, 58, 58),   // 3/11 Red
        Color.rgb(148, 72, 232),  // 4/12 Purple
        Color.rgb(246, 116, 32),  // 5/13 Orange
        Color.rgb(30, 178, 92),   // 6/14 Green
        Color.rgb(168, 34, 62),   // 7/15 Maroon
        Color.rgb(24, 26, 32)     // 8 Black 8-Ball
    };

    private static final class Ball {
        int id; // 0 cue, 1-7 solid, 8 black, 9-15 stripe
        float x, y, vx, vy;
        float rollX = 0f, rollY = 0f; // 3D surface roll offset (-1..1) for rotating number/stripe!
        boolean down;
        float dropAnim = 0f;
        float dropPx, dropPy;
    }

    private static final class SceneTheme {
        final String name;
        final int floorBg, floorLine, railDark, railMid, railHi, feltCenter, feltEdge, trimMetal, pocketGlow;
        SceneTheme(String name, int floorBg, int floorLine, int railDark, int railMid, int railHi,
                   int feltCenter, int feltEdge, int trimMetal, int pocketGlow) {
            this.name = name; this.floorBg = floorBg; this.floorLine = floorLine;
            this.railDark = railDark; this.railMid = railMid; this.railHi = railHi;
            this.feltCenter = feltCenter; this.feltEdge = feltEdge;
            this.trimMetal = trimMetal; this.pocketGlow = pocketGlow;
        }
    }

    private static final SceneTheme[] SCENES = {
        new SceneTheme("皇家俱乐部", Color.rgb(24, 16, 12), Color.rgb(42, 27, 19),
            Color.rgb(54, 26, 14), Color.rgb(98, 52, 28), Color.rgb(148, 88, 52),
            Color.rgb(26, 138, 92), Color.rgb(11, 74, 48), Color.rgb(212, 170, 92), Color.rgb(212, 170, 92)),
        new SceneTheme("霓虹夜场", Color.rgb(10, 13, 26), Color.rgb(22, 36, 68),
            Color.rgb(22, 26, 40), Color.rgb(38, 46, 68), Color.rgb(80, 196, 255),
            Color.rgb(24, 96, 158), Color.rgb(10, 44, 84), Color.rgb(86, 224, 255), Color.rgb(86, 224, 255)),
        new SceneTheme("金色殿堂", Color.rgb(30, 12, 18), Color.rgb(54, 20, 30),
            Color.rgb(58, 34, 18), Color.rgb(112, 68, 32), Color.rgb(232, 186, 92),
            Color.rgb(142, 30, 46), Color.rgb(78, 14, 24), Color.rgb(242, 200, 102), Color.rgb(242, 200, 102)),
        new SceneTheme("午夜海湾", Color.rgb(10, 20, 32), Color.rgb(18, 38, 58),
            Color.rgb(30, 38, 52), Color.rgb(58, 72, 92), Color.rgb(138, 164, 192),
            Color.rgb(22, 122, 138), Color.rgb(10, 62, 76), Color.rgb(186, 210, 232), Color.rgb(130, 226, 242))
    };
    private int sceneIdx = 0;
    private RadialGradient feltLightGrad;
    private LinearGradient railGrad;
    private final RectF sceneBtnRect = new RectF();

    private static final class BounceFlash {
        float x, y, life, maxR;
    }

    private final NetworkClient network;
    private final boolean online;
    private final int mySeat;

    private final Ball[] balls;
    private final int ballCount;
    private final int[] playerGroup = {0, 0}; // 0=open, 1=solids(1-7), 2=stripes(9-15)
    private final int[] score = {0, 0};
    private int turn = 0;
    private boolean moving = false;
    private int winner = -1;
    private String banner = "经典黑八 · 拖动台面瞄准，右侧下拉蓄力出杆";
    private float bannerTimer = 2.6f;

    // Turn tracking for 8-Ball rules
    private final boolean[] pocketedThisTurn = new boolean[16];
    private boolean anyPocketedThisTurn = false;

    // Aiming & Cue Pull-back
    private float aimAngle = 0f;
    private float pullPower = 0f;
    private boolean pullingCue = false;
    private boolean fineTuning = false;
    private boolean aimingTable = false;
    private float lastTouchY = 0f;
    private int lastPowerTick = 0;
    private float cueSnapAnim = 0f;
    private float aiThinkTimer = 0f;
    private long lastAimNetMs = 0L;

    // Cushion / Jaw rebound feedback flashes
    private final BounceFlash[] flashes = new BounceFlash[8];
    private int flashHead = 0;
    private float tableShake = 0f;

    // Layout
    private float scale = 1f, offX = 0f, offY = 0f;
    private final RectF outerRail = new RectF();
    private final RectF feltRect = new RectF();
    private final RectF pullBarRect = new RectF();
    private final RectF fineBarRect = new RectF();
    private final RectF replayBtnRect = new RectF();

    // Paints
    private final Paint bgPaint = new Paint();
    private final Paint solidPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint targetLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint numPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public PoolGameView(Context context, Haptics haptics, SoundEngine sound, NetworkClient network, HostCallback host) {
        super(context, haptics, sound, host);
        this.network = network;
        this.online = network != null && network.isOnline();
        this.mySeat = (online && network.getTicket() != null) ? network.getTicket().seat : 0;

        this.ballCount = online ? 8 : 16; // Classic 16-ball 8-Ball in native solo/local; 8-ball compatible in legacy online
        this.balls = new Ball[ballCount];
        for (int i = 0; i < ballCount; i++) balls[i] = new Ball();
        for (int i = 0; i < flashes.length; i++) flashes[i] = new BounceFlash();

        bgPaint.setColor(Color.rgb(11, 16, 26));
        strokePaint.setStyle(Paint.Style.STROKE);
        dashPaint.setStyle(Paint.Style.STROKE);
        dashPaint.setPathEffect(new DashPathEffect(new float[]{12f, 8f}, 0f));
        targetLinePaint.setStyle(Paint.Style.STROKE);

        textPaint.setColor(Color.WHITE);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.CENTER);

        numPaint.setColor(Color.rgb(18, 22, 30));
        numPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        numPaint.setTextAlign(Paint.Align.CENTER);

        resetMatch();
    }

    private void resetMatch() {
        playerGroup[0] = 0;
        playerGroup[1] = 0;
        score[0] = 0;
        score[1] = 0;
        turn = 0;
        moving = false;
        winner = -1;
        aimAngle = 0f;
        pullPower = 0f;
        pullingCue = false;
        clearTurnPocketed();

        // Cue ball
        balls[0].id = 0; balls[0].x = 215f; balls[0].y = 220f;
        balls[0].vx = 0f; balls[0].vy = 0f; balls[0].down = false; balls[0].dropAnim = 0f;

        if (ballCount == 16) {
            // Classic 15-ball 8-Ball Triangle Rack (8-ball in center, alternating solids & stripes on back corners)
            int[] rackOrder = {
                1,
                9, 2,
                3, 8, 10,
                11, 4, 12, 5,
                6, 13, 7, 14, 15
            };
            float dx = BALL_R * 1.75f;
            float dy = BALL_R * 2.04f;
            int idx = 0;
            for (int col = 0; col < 5; col++) {
                for (int row = 0; row <= col; row++) {
                    int ballId = rackOrder[idx++];
                    Ball b = balls[ballId];
                    b.id = ballId;
                    b.x = 535f + col * dx;
                    b.y = 220f + (row - col * 0.5f) * dy;
                    b.vx = 0f; b.vy = 0f; b.down = false; b.dropAnim = 0f;
                }
            }
            banner = "经典黑八开球！自由台面，先进全色或花色定花";
            bannerTimer = 2.8f;
        } else {
            float[][] rack = {{0,0},{1,-0.52f},{1,0.52f},{2,-1.04f},{2,0},{2,1.04f},{3,-0.52f}};
            for (int i = 0; i < 7; i++) {
                Ball b = balls[i + 1];
                b.id = i + 1;
                b.x = 521f + rack[i][0] * 23.6f;
                b.y = 220f + rack[i][1] * 26f;
                b.vx = 0f; b.vy = 0f; b.down = false; b.dropAnim = 0f;
            }
        }
        if (online && network != null) network.sendReplay();
    }

    private void clearTurnPocketed() {
        anyPocketedThisTurn = false;
        for (int i = 0; i < pocketedThisTurn.length; i++) pocketedThisTurn[i] = false;
    }

    private void spawnBounceFlash(float x, float y, float intensity) {
        BounceFlash f = flashes[flashHead];
        flashHead = (flashHead + 1) % flashes.length;
        f.x = x; f.y = y; f.life = 1f; f.maxR = 14f + intensity * 22f;
        if (intensity > 0.5f) tableShake = Math.max(tableShake, intensity * 5.5f);
    }

    @Override
    protected void onViewportChanged(int width, int height) {
        float sidePad = 76f * dp;
        float topPad = 48f * dp;
        float botPad = 14f * dp;
        float availW = Math.max(120f, width - sidePad * 2f);
        float availH = Math.max(100f, height - topPad - botPad);
        scale = Math.min(availW / WORLD_W, availH / WORLD_H);
        offX = (width - WORLD_W * scale) * 0.5f;
        offY = topPad + (availH - WORLD_H * scale) * 0.5f;

        outerRail.set(wx(20f), wy(16f), wx(780f), wy(424f));
        feltRect.set(wx(FELT_L), wy(FELT_T), wx(FELT_R), wy(FELT_B));
        sceneBtnRect.set(width - 118f * dp, 10f * dp, width - 14f * dp, 42f * dp);
        rebuildSceneShaders();

        float barW = 46f * dp;
        float barH = Math.min(height * 0.68f, 230f * dp);
        float barTop = (height - barH) * 0.5f + 12f * dp;
        pullBarRect.set(width - barW - 14f * dp, barTop, width - 14f * dp, barTop + barH);
        fineBarRect.set(14f * dp, barTop + 18f * dp, 14f * dp + 42f * dp, barTop + barH - 18f * dp);
    }

    private void rebuildSceneShaders() {
        if (feltRect.width() <= 1f) return;
        SceneTheme th = SCENES[sceneIdx];
        feltLightGrad = new RadialGradient(
            feltRect.centerX(), feltRect.centerY() - feltRect.height() * 0.08f,
            feltRect.width() * 0.62f,
            new int[]{th.feltCenter, th.feltEdge},
            new float[]{0.15f, 1f}, Shader.TileMode.CLAMP);
        railGrad = new LinearGradient(
            outerRail.left, outerRail.top, outerRail.left, outerRail.bottom,
            new int[]{th.railHi, th.railMid, th.railDark},
            new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP);
    }

    @Override
    public void onServerSnapshot(JSONObject snapshot) {
        if (!online) return;
        try {
            JSONObject s = snapshot.optJSONObject("state");
            if (s == null) return;
            JSONArray sc = s.optJSONArray("score");
            if (sc != null && sc.length() >= 2) { score[0] = sc.optInt(0); score[1] = sc.optInt(1); }
            turn = s.optInt("turn", turn);
            moving = s.optBoolean("moving", moving);
            if (!aimingTable && !fineTuning) aimAngle = (float) s.optDouble("aim", aimAngle);
            JSONArray arr = s.optJSONArray("balls");
            if (arr != null) {
                for (int i = 0; i < Math.min(arr.length(), balls.length); i++) {
                    JSONObject jb = arr.getJSONObject(i);
                    Ball b = balls[i];
                    boolean wasDown = b.down;
                    b.x = (float) jb.optDouble("x", b.x);
                    b.y = (float) jb.optDouble("y", b.y);
                    b.vx = (float) jb.optDouble("vx", b.vx);
                    b.vy = (float) jb.optDouble("vy", b.vy);
                    b.down = jb.optBoolean("down", b.down);
                    if (!wasDown && b.down) { sound.playPoolPocket(); haptics.hit(0.6f); }
                }
            }
            winner = s.isNull("result") ? -1 : s.optInt("result", -1);
        } catch (Throwable ignored) {}
    }

    @Override
    protected void updateGame(float dt) {
        if (bannerTimer > 0f) bannerTimer = Math.max(0f, bannerTimer - dt);
        if (cueSnapAnim > 0f) cueSnapAnim = Math.max(0f, cueSnapAnim - dt * 6.5f);
        if (tableShake > 0f) tableShake = Math.max(0f, tableShake - dt * 28f);
        for (BounceFlash f : flashes) if (f.life > 0f) f.life = Math.max(0f, f.life - dt * 4.2f);
        for (Ball b : balls) if (b.dropAnim > 0f && b.dropAnim < 1f) b.dropAnim = Math.min(1f, b.dropAnim + dt * 4.5f);

        if (online || winner != -1) return;

        if (!moving && turn == 1) {
            aiThinkTimer += dt;
            if (aiThinkTimer > 1.0f) {
                aiThinkTimer = 0f;
                executeAiShot();
            }
            return;
        }

        if (!moving) return;

        int subSteps = 4;
        float subDt = dt / subSteps;
        for (int s = 0; s < subSteps; s++) {
            for (Ball b : balls) {
                if (b.down) continue;
                b.x += b.vx * subDt;
                b.y += b.vy * subDt;
                // Update 3D rolling orientation for realistic spinning number & stripe!
                b.rollX = wrapRoll(b.rollX + (b.vx * subDt) / (BALL_R * 2.2f));
                b.rollY = wrapRoll(b.rollY + (b.vy * subDt) / (BALL_R * 2.2f));

                // 1. Outward Pocket Drop Check (ball must actually enter the recessed outward pocket!)
                boolean dropped = false;
                for (float[] p : POCKETS) {
                    if (Math.hypot(b.x - p[0], b.y - p[1]) < POCKET_DROP_R) {
                        b.down = true;
                        b.vx = 0f; b.vy = 0f;
                        b.dropAnim = 0.01f;
                        b.dropPx = p[0]; b.dropPy = p[1];
                        pocketedThisTurn[b.id] = true;
                        anyPocketedThisTurn = true;
                        sound.playPoolPocket();
                        haptics.hit(0.65f);
                        dropped = true;
                        break;
                    }
                }
                if (dropped) continue;

                // 2. Rounded Pocket Jaw Knuckle Collisions (卡口 + 大力回弹!)
                for (float[] j : JAWS) {
                    float dx = b.x - j[0], dy = b.y - j[1];
                    float d = (float) Math.hypot(dx, dy);
                    float minD = BALL_R + JAW_R;
                    if (d < minD && d > 0.0001f) {
                        float nx = dx / d, ny = dy / d;
                        b.x = j[0] + nx * minD;
                        b.y = j[1] + ny * minD;
                        float vn = b.vx * nx + b.vy * ny;
                        if (vn < 0f) {
                            // High-power shot hitting jaw rebounds snappily (大力卡口回弹!)
                            float spd = (float) Math.hypot(b.vx, b.vy);
                            float restitution = spd > 520f ? 0.90f : 0.78f;
                            b.vx -= (1f + restitution) * vn * nx;
                            b.vy -= (1f + restitution) * vn * ny;
                            float intensity = clamp(Math.abs(vn) / 560f, 0.15f, 1f);
                            spawnBounceFlash(j[0] + nx * JAW_R, j[1] + ny * JAW_R, intensity);
                            sound.playWallBounce(intensity);
                            if (intensity > 0.25f) haptics.hit(intensity * 0.65f);
                        }
                    }
                }

                // 3. Flat Cushion Rail Segments (outside pocket mouth openings!)
                boolean inTopBotMouth = (b.x < 85f || b.x > 715f || (b.x > 373f && b.x < 427f));
                boolean inLeftRightMouth = (b.y < 85f || b.y > 355f);

                if (!inLeftRightMouth) {
                    if (b.x - BALL_R < FELT_L) {
                        b.x = FELT_L + BALL_R;
                        float impact = Math.abs(b.vx);
                        b.vx = impact * 0.86f;
                        onRailRebound(FELT_L, b.y, impact);
                    } else if (b.x + BALL_R > FELT_R) {
                        b.x = FELT_R - BALL_R;
                        float impact = Math.abs(b.vx);
                        b.vx = -impact * 0.86f;
                        onRailRebound(FELT_R, b.y, impact);
                    }
                }
                if (!inTopBotMouth) {
                    if (b.y - BALL_R < FELT_T) {
                        b.y = FELT_T + BALL_R;
                        float impact = Math.abs(b.vy);
                        b.vy = impact * 0.86f;
                        onRailRebound(b.x, FELT_T, impact);
                    } else if (b.y + BALL_R > FELT_B) {
                        b.y = FELT_B - BALL_R;
                        float impact = Math.abs(b.vy);
                        b.vy = -impact * 0.86f;
                        onRailRebound(b.x, FELT_B, impact);
                    }
                }

                // Cloth friction
                float speed = (float) Math.hypot(b.vx, b.vy);
                if (speed > 0.001f) {
                    float drag = Math.max(0f, 1f - (88f + speed * 0.24f) * subDt / speed);
                    b.vx *= drag;
                    b.vy *= drag;
                }
            }

            // 4. Ball-Ball Elastic Collisions
            for (int i = 0; i < balls.length; i++) {
                if (balls[i].down) continue;
                for (int j = i + 1; j < balls.length; j++) {
                    if (balls[j].down) continue;
                    collideBalls(balls[i], balls[j]);
                }
            }
        }

        boolean allStopped = true;
        for (Ball b : balls) {
            if (!b.down && Math.hypot(b.vx, b.vy) >= 2.2f) { allStopped = false; break; }
        }
        if (allStopped) {
            for (Ball b : balls) { b.vx = 0f; b.vy = 0f; }
            settleClassic8BallTurn();
        }
    }

    private void onRailRebound(float rx, float ry, float impactSpd) {
        float intensity = clamp(impactSpd / 640f, 0.1f, 1f);
        if (intensity > 0.16f) {
            spawnBounceFlash(rx, ry, intensity);
            sound.playWallBounce(intensity);
            if (intensity > 0.38f) haptics.hit(intensity * 0.55f);
        }
    }

    private void collideBalls(Ball a, Ball b) {
        float dx = b.x - a.x, dy = b.y - a.y;
        float d = (float) Math.hypot(dx, dy);
        float minD = BALL_R * 2f;
        if (d >= minD || d < 0.0001f) return;
        float nx = dx / d, ny = dy / d;
        float shift = (minD - d) * 0.5f;
        a.x -= nx * shift; a.y -= ny * shift;
        b.x += nx * shift; b.y += ny * shift;
        float closing = (a.vx - b.vx) * nx + (a.vy - b.vy) * ny;
        if (closing <= 0f) return;
        float impulse = closing * 1.96f * 0.5f;
        a.vx -= nx * impulse; a.vy -= ny * impulse;
        b.vx += nx * impulse; b.vy += ny * impulse;
        float intensity = clamp(closing / 620f, 0.12f, 1f);
        sound.playPoolBall(intensity);
        if (intensity > 0.25f) haptics.hit(intensity * 0.72f);
    }

    private int remainingInGroup(int group) {
        int lo = (group == 1) ? 1 : 9;
        int hi = (group == 1) ? 7 : 15;
        int rem = 0;
        for (int id = lo; id <= hi; id++) {
            if (id < balls.length && !balls[id].down) rem++;
        }
        return rem;
    }

    private void settleClassic8BallTurn() {
        moving = false;
        boolean scratched = pocketedThisTurn[0];
        boolean eightDown = (ballCount == 16) && pocketedThisTurn[8];

        int solidsDown = 0, stripesDown = 0;
        for (int i = 1; i <= 7 && i < ballCount; i++) if (pocketedThisTurn[i]) solidsDown++;
        for (int i = 9; i <= 15 && i < ballCount; i++) if (pocketedThisTurn[i]) stripesDown++;

        if (eightDown) {
            int myGroup = playerGroup[turn];
            boolean clearedOwn = (myGroup != 0 && remainingInGroup(myGroup) == 0);
            if (clearedOwn && !scratched) {
                winner = turn;
                banner = (turn == 0 ? "黑八进袋！P1 获胜！" : "黑八进袋！对手获胜！");
                sound.playGoal();
                haptics.goal();
            } else {
                winner = 1 - turn;
                banner = (turn == 0 ? "提前打进黑八/犯规，对手获胜" : "对手黑八犯规，你获胜！");
                sound.playBump();
                haptics.error();
            }
            clearTurnPocketed();
            return;
        }

        if (scratched) {
            respotCueBall();
            turn = 1 - turn;
            banner = "白球洗袋犯规！交换球权";
            bannerTimer = 2.0f;
            haptics.error();
            clearTurnPocketed();
            return;
        }

        // Open table group assignment
        boolean keepTurn = false;
        if (playerGroup[0] == 0 && (solidsDown > 0 || stripesDown > 0)) {
            int chosen = (solidsDown >= stripesDown) ? 1 : 2;
            playerGroup[turn] = chosen;
            playerGroup[1 - turn] = (chosen == 1) ? 2 : 1;
            keepTurn = true;
            banner = (turn == 0 ? "你定花为 " : "对手定花为 ") + (chosen == 1 ? "全色球 (1-7)" : "花色球 (9-15)") + "！继续出杆";
            bannerTimer = 2.4f;
        } else if (playerGroup[turn] != 0) {
            int ownDown = (playerGroup[turn] == 1) ? solidsDown : stripesDown;
            if (ownDown > 0) {
                keepTurn = true;
                int rem = remainingInGroup(playerGroup[turn]);
                banner = rem == 0 ? "清台！接下来打进黑八即胜！" : "漂亮进袋！继续出杆";
                bannerTimer = 1.8f;
            }
        }

        if (!keepTurn) {
            turn = 1 - turn;
            banner = (turn == 0 ? "轮到你出杆" : "对手思考中…");
            bannerTimer = 1.5f;
        }
        clearTurnPocketed();
    }

    private void respotCueBall() {
        Ball cue = balls[0];
        cue.down = false; cue.vx = 0f; cue.vy = 0f; cue.dropAnim = 0f;
        for (float y = 220f; y < 350f; y += 26f) {
            for (float x = 215f; x < 680f; x += 26f) {
                boolean clear = true;
                for (int i = 1; i < balls.length; i++) {
                    if (!balls[i].down && Math.hypot(balls[i].x - x, balls[i].y - y) <= BALL_R * 2.2f) {
                        clear = false; break;
                    }
                }
                if (clear) { cue.x = x; cue.y = y; return; }
            }
        }
        cue.x = 215f; cue.y = 220f;
    }

    private void executeAiShot() {
        Ball cue = balls[0];
        int aiGroup = playerGroup[1];
        boolean targetEight = (aiGroup != 0 && remainingInGroup(aiGroup) == 0);
        float bestAngle = 0f;
        float bestScore = -1e9f;

        for (int i = 1; i < balls.length; i++) {
            Ball t = balls[i];
            if (t.down) continue;
            if (targetEight) { if (t.id != 8) continue; }
            else if (aiGroup == 1 && (t.id < 1 || t.id > 7)) continue;
            else if (aiGroup == 2 && (t.id < 9 || t.id > 15)) continue;
            else if (aiGroup == 0 && t.id == 8) continue;

            for (float[] p : POCKETS) {
                float pdx = p[0] - t.x, pdy = p[1] - t.y;
                float pd = (float) Math.hypot(pdx, pdy);
                if (pd < 1f) continue;
                float ghostX = t.x - (pdx / pd) * (BALL_R * 2f);
                float ghostY = t.y - (pdy / pd) * (BALL_R * 2f);
                float cdx = ghostX - cue.x, cdy = ghostY - cue.y;
                float cd = (float) Math.hypot(cdx, cdy);
                if (cd < 1f) continue;
                float align = (cdx * pdx + cdy * pdy) / (cd * pd);
                float sc = align * 220f - pd * 0.25f - cd * 0.14f;
                if (sc > bestScore) {
                    bestScore = sc;
                    bestAngle = (float) Math.atan2(cdy, cdx);
                }
            }
        }
        aimAngle = bestAngle + (float) ((Math.random() - 0.5) * 0.055);
        fireShot(0.56f);
    }

    private void fireShot(float power) {
        if (power < 0.04f) return;
        cueSnapAnim = 1f;
        clearTurnPocketed();
        sound.playPoolCue(power);
        haptics.hit(0.35f + power * 0.65f);
        if (online && network != null) {
            try {
                JSONObject ev = new JSONObject();
                ev.put("type", "shoot");
                ev.put("angle", aimAngle);
                ev.put("power", power);
                network.sendEvent(ev);
            } catch (Throwable ignored) {}
            return;
        }
        float speed = 200f + clamp(power, 0f, 1f) * 900f;
        balls[0].vx = (float) Math.cos(aimAngle) * speed;
        balls[0].vy = (float) Math.sin(aimAngle) * speed;
        moving = true;
    }

    private boolean isMyTurn() {
        if (winner != -1 || moving) return false;
        return online ? (turn == mySeat) : (turn == 0);
    }

    private void drawFullAimingGuide(Canvas c) {
        Ball cue = balls[0];
        if (cue.down) return;
        float dx = (float) Math.cos(aimAngle);
        float dy = (float) Math.sin(aimAngle);

        float bestT = 1e6f;
        int hitWall = 0;
        if (dx < -1e-5f) { float t = (FELT_L + BALL_R - cue.x) / dx; if (t > 0 && t < bestT) { bestT = t; hitWall = 1; } }
        if (dx > 1e-5f)  { float t = (FELT_R - BALL_R - cue.x) / dx; if (t > 0 && t < bestT) { bestT = t; hitWall = 1; } }
        if (dy < -1e-5f) { float t = (FELT_T + BALL_R - cue.y) / dy; if (t > 0 && t < bestT) { bestT = t; hitWall = 2; } }
        if (dy > 1e-5f)  { float t = (FELT_B - BALL_R - cue.y) / dy; if (t > 0 && t < bestT) { bestT = t; hitWall = 2; } }

        Ball hitBall = null;
        float hitRadius = BALL_R * 2f;
        for (int i = 1; i < balls.length; i++) {
            Ball b = balls[i];
            if (b.down) continue;
            float ox = b.x - cue.x, oy = b.y - cue.y;
            float proj = ox * dx + oy * dy;
            if (proj <= 0f) continue;
            float perpSq = (ox * ox + oy * oy) - proj * proj;
            float rSq = hitRadius * hitRadius;
            if (perpSq < rSq) {
                float t = proj - (float) Math.sqrt(rSq - perpSq);
                if (t > 0f && t < bestT) { bestT = t; hitBall = b; hitWall = 0; }
            }
        }

        float gx = cue.x + dx * bestT;
        float gy = cue.y + dy * bestT;

        dashPaint.setStrokeWidth(2.2f * scale);
        dashPaint.setColor(Color.argb(215, 255, 255, 255));
        c.drawLine(wx(cue.x), wy(cue.y), wx(gx), wy(gy), dashPaint);

        solidPaint.setColor(Color.argb(55, 255, 255, 255));
        c.drawCircle(wx(gx), wy(gy), BALL_R * scale, solidPaint);
        strokePaint.setStrokeWidth(1.8f * scale);
        strokePaint.setColor(Color.argb(215, 255, 255, 255));
        c.drawCircle(wx(gx), wy(gy), BALL_R * scale, strokePaint);

        if (hitBall != null) {
            float tx = hitBall.x - gx, ty = hitBall.y - gy;
            float td = (float) Math.hypot(tx, ty);
            if (td > 0.001f) {
                tx /= td; ty /= td;
                boolean pocketAligned = false;
                for (float[] p : POCKETS) {
                    float px = p[0] - hitBall.x, py = p[1] - hitBall.y;
                    float pd = (float) Math.hypot(px, py);
                    if (pd > 1f && (px * tx + py * ty) / pd > 0.985f) { pocketAligned = true; break; }
                }
                targetLinePaint.setStrokeWidth(2.8f * scale);
                targetLinePaint.setColor(pocketAligned ? Color.rgb(110, 255, 160) : Color.rgb(255, 232, 120));
                c.drawLine(wx(hitBall.x), wy(hitBall.y), wx(hitBall.x + tx * 210f), wy(hitBall.y + ty * 210f), targetLinePaint);

                float dot = dx * tx + dy * ty;
                float defX = dx - dot * tx, defY = dy - dot * ty;
                float defD = (float) Math.hypot(defX, defY);
                if (defD > 0.05f) {
                    defX /= defD; defY /= defD;
                    dashPaint.setStrokeWidth(1.6f * scale);
                    dashPaint.setColor(Color.argb(145, 160, 220, 255));
                    c.drawLine(wx(gx), wy(gy), wx(gx + defX * 80f * defD), wy(gy + defY * 80f * defD), dashPaint);
                }
            }
        } else if (hitWall != 0) {
            float rx = hitWall == 1 ? -dx : dx;
            float ry = hitWall == 2 ? -dy : dy;
            dashPaint.setStrokeWidth(1.7f * scale);
            dashPaint.setColor(Color.argb(150, 175, 235, 255));
            c.drawLine(wx(gx), wy(gy), wx(gx + rx * 115f), wy(gy + ry * 115f), dashPaint);
        }

        // Wooden/Carbon Cue Stick
        float pullOffset = pullingCue ? (pullPower * 68f) : (cueSnapAnim > 0f ? -cueSnapAnim * 8f : 0f);
        float tipDist = BALL_R + 10f + pullOffset;
        float buttDist = tipDist + 185f;
        float sx1 = wx(cue.x - dx * tipDist), sy1 = wy(cue.y - dy * tipDist);
        float sx2 = wx(cue.x - dx * buttDist), sy2 = wy(cue.y - dy * buttDist);

        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeWidth(7f * scale);
        strokePaint.setColor(Color.argb(95, 0, 0, 0));
        c.drawLine(sx1 + 3f * scale, sy1 + 5f * scale, sx2 + 3f * scale, sy2 + 5f * scale, strokePaint);
        strokePaint.setStrokeWidth(5.8f * scale);
        strokePaint.setColor(Color.rgb(92, 46, 26));
        c.drawLine(sx1, sy1, sx2, sy2, strokePaint);
        float mx = wx(cue.x - dx * (tipDist + 95f)), my = wy(cue.y - dy * (tipDist + 95f));
        strokePaint.setStrokeWidth(4.2f * scale);
        strokePaint.setColor(Color.rgb(235, 206, 158));
        c.drawLine(sx1, sy1, mx, my, strokePaint);
        strokePaint.setStrokeWidth(4.5f * scale);
        strokePaint.setColor(Color.rgb(74, 185, 255));
        c.drawLine(sx1, sy1, wx(cue.x - dx * (tipDist + 6f)), wy(cue.y - dy * (tipDist + 6f)), strokePaint);
        strokePaint.setStrokeCap(Paint.Cap.BUTT);
    }

    @Override
    protected void renderGame(Canvas c, int width, int height) {
        SceneTheme th = SCENES[sceneIdx];
        // 1. Atmospheric Club Floor Background (parquet wood planks / cyber grid / carpet)
        bgPaint.setColor(th.floorBg);
        c.drawRect(0, 0, width, height, bgPaint);
        strokePaint.setStrokeWidth(1.2f * dp);
        strokePaint.setColor(th.floorLine);
        if (sceneIdx == 1) {
            // Neon Lounge perspective grid
            for (float gx = 0; gx < width; gx += 44f * dp) c.drawLine(gx, 0, gx, height, strokePaint);
            for (float gy = 0; gy < height; gy += 44f * dp) c.drawLine(0, gy, width, gy, strokePaint);
        } else {
            // Club hardwood planks / velvet stripes
            for (float gy = 0; gy < height; gy += 28f * dp) c.drawLine(0, gy, width, gy, strokePaint);
            for (float gx = 0; gx < width; gx += 120f * dp) {
                for (float gy = 0; gy < height; gy += 56f * dp) {
                    c.drawLine(gx, gy, gx, gy + 28f * dp, strokePaint);
                    c.drawLine(gx + 60f * dp, gy + 28f * dp, gx + 60f * dp, gy + 56f * dp, strokePaint);
                }
            }
        }

        c.save();
        if (tableShake > 0.2f) {
            c.translate((float) ((Math.random() - 0.5) * tableShake * dp * 0.4),
                (float) ((Math.random() - 0.5) * tableShake * dp * 0.4));
        }

        // 2. Deep 3D Table Drop Shadow on Club Floor
        solidPaint.setColor(Color.argb(135, 0, 0, 0));
        c.drawRoundRect(outerRail.left + 8f * dp, outerRail.top + 14f * dp,
            outerRail.right + 12f * dp, outerRail.bottom + 18f * dp, 24f * scale, 24f * scale, solidPaint);

        // 3. 3D Beveled Wooden/Carbon Outer Rail Frame
        if (railGrad != null) solidPaint.setShader(railGrad);
        else solidPaint.setColor(th.railMid);
        c.drawRoundRect(outerRail, 20f * scale, 20f * scale, solidPaint);
        solidPaint.setShader(null);
        // Top highlight bevel & outer dark edge
        strokePaint.setStrokeWidth(2.6f * scale);
        strokePaint.setColor(th.railHi);
        c.drawRoundRect(outerRail.left + 1.5f * scale, outerRail.top + 1.5f * scale,
            outerRail.right - 1.5f * scale, outerRail.bottom - 1.5f * scale, 19f * scale, 19f * scale, strokePaint);

        // Inlaid Pearl / Gold Diamond Sights along the 4 rails (authentic 3D pool table craftsmanship!)
        solidPaint.setColor(th.trimMetal);
        float[] diamondXs = {148f, 232f, 316f, 484f, 568f, 652f};
        for (float dx : diamondXs) {
            c.drawCircle(wx(dx), wy(34f), 2.8f * scale, solidPaint);
            c.drawCircle(wx(dx), wy(406f), 2.8f * scale, solidPaint);
        }
        float[] diamondYs = {138f, 220f, 302f};
        for (float dy : diamondYs) {
            c.drawCircle(wx(38f), wy(dy), 2.8f * scale, solidPaint);
            c.drawCircle(wx(762f), wy(dy), 2.8f * scale, solidPaint);
        }

        // 4. 3D Overhead Spotlight Illuminated Tournament Felt
        if (feltLightGrad != null) solidPaint.setShader(feltLightGrad);
        else solidPaint.setColor(th.feltCenter);
        c.drawRoundRect(feltRect, 6f * scale, 6f * scale, solidPaint);
        solidPaint.setShader(null);

        // 3D Recessed Inner Cushion Shadow (cast by raised rails onto the felt!)
        for (int k = 0; k < 4; k++) {
            strokePaint.setStrokeWidth((5f - k) * scale);
            strokePaint.setColor(Color.argb(46 - k * 10, 0, 0, 0));
            float inset = k * 2.5f * scale;
            c.drawRoundRect(feltRect.left + inset, feltRect.top + inset,
                feltRect.right - inset, feltRect.bottom - inset, 5f * scale, 5f * scale, strokePaint);
        }

        // Felt baulk line & foot spot
        strokePaint.setStrokeWidth(1.8f * scale);
        strokePaint.setColor(Color.argb(55, 255, 255, 255));
        c.drawLine(wx(215f), feltRect.top, wx(215f), feltRect.bottom, strokePaint);
        c.drawCircle(wx(535f), wy(220f), 3.5f * scale, strokePaint);

        // 5. Outward-extended 3D Pockets with Metallic Castings & Deep Leather Liners
        for (float[] p : POCKETS) {
            solidPaint.setColor(th.pocketGlow);
            c.drawCircle(wx(p[0]), wy(p[1]), 25.5f * scale, solidPaint);
            solidPaint.setColor(Color.rgb(28, 22, 18));
            c.drawCircle(wx(p[0]), wy(p[1]), 22.5f * scale, solidPaint);
            solidPaint.setColor(Color.rgb(5, 7, 10));
            c.drawCircle(wx(p[0]), wy(p[1]), 19.5f * scale, solidPaint);
        }

        // Visible 3D cushion jaw knuckles
        solidPaint.setColor(th.feltEdge);
        for (float[] j : JAWS) {
            c.drawCircle(wx(j[0]), wy(j[1]), JAW_R * scale, solidPaint);
        }

        // Cushion / Jaw rebound feedback ripples
        for (BounceFlash f : flashes) {
            if (f.life <= 0f) continue;
            strokePaint.setStrokeWidth(2.6f * scale * f.life);
            strokePaint.setColor(Color.argb((int) (f.life * 220), 170, 255, 210));
            c.drawCircle(wx(f.x), wy(f.y), f.maxR * (1.15f - f.life * 0.7f) * scale, strokePaint);
        }

        if (isMyTurn()) drawFullAimingGuide(c);

        // 6. True 3D Spherical Balls with Overhead Directional Shadows & Rolling Rotation!
        for (Ball b : balls) {
            if (b.down) {
                if (b.dropAnim > 0f && b.dropAnim < 1f) {
                    float f = 1f - b.dropAnim;
                    float bx = wx(b.x + (b.dropPx - b.x) * b.dropAnim);
                    float by = wy(b.y + (b.dropPy - b.y) * b.dropAnim);
                    solidPaint.setColor(ballColor(b.id));
                    c.drawCircle(bx, by, BALL_R * scale * f, solidPaint);
                }
                continue;
            }
            drawPoolBall(c, b);
        }

        c.restore();

        drawPullPowerBar(c);
        drawFineTuneDial(c);
        drawBackButton(c, 14f * dp, 10f * dp);
        // Scene switcher button in top-right
        solidPaint.setColor(Color.argb(190, 20, 28, 44));
        c.drawRoundRect(sceneBtnRect, 16f * dp, 16f * dp, solidPaint);
        strokePaint.setStrokeWidth(1.2f * dp);
        strokePaint.setColor(th.trimMetal);
        c.drawRoundRect(sceneBtnRect, 16f * dp, 16f * dp, strokePaint);
        textPaint.setTextSize(11f * dp);
        textPaint.setColor(Color.WHITE);
        c.drawText("🎨 " + th.name, sceneBtnRect.centerX(), sceneBtnRect.centerY() + 4f * dp, textPaint);

        draw8BallHud(c, width);

        if (bannerTimer > 0f && !banner.isEmpty()) {
            textPaint.setTextSize(13f * dp);
            textPaint.setColor(Color.rgb(230, 245, 255));
            c.drawText(banner, width * 0.5f, height - 6f * dp, textPaint);
        }

        if (winner != -1) {
            solidPaint.setColor(Color.argb(175, 10, 15, 28));
            c.drawRect(0, 0, width, height, solidPaint);
            textPaint.setTextSize(28f * dp);
            textPaint.setColor(Color.rgb(110, 255, 180));
            c.drawText(banner, width * 0.5f, height * 0.44f, textPaint);

            replayBtnRect.set(width * 0.5f - 86f * dp, height * 0.52f, width * 0.5f + 86f * dp, height * 0.52f + 44f * dp);
            solidPaint.setColor(Color.rgb(207, 247, 148));
            c.drawRoundRect(replayBtnRect, 22f * dp, 22f * dp, solidPaint);
            textPaint.setTextSize(16f * dp);
            textPaint.setColor(Color.rgb(12, 18, 28));
            c.drawText("再来一局", replayBtnRect.centerX(), replayBtnRect.centerY() + 6f * dp, textPaint);
        }
    }

    private int ballColor(int id) {
        if (id == 0) return BASE_COLORS[0];
        if (id == 8) return BASE_COLORS[8];
        return BASE_COLORS[id > 8 ? (id - 8) : id];
    }

    private void drawPoolBall(Canvas c, Ball b) {
        float bx = wx(b.x), by = wy(b.y), br = BALL_R * scale;
        // Directional 3D shadow cast away from overhead center table lamp!
        float shDx = (b.x - 400f) * 0.012f * scale + 1.5f * scale;
        float shDy = (b.y - 220f) * 0.012f * scale + 3.2f * scale;
        solidPaint.setColor(Color.argb(115, 0, 0, 0));
        c.drawCircle(bx + shDx, by + shDy, br * 1.03f, solidPaint);

        boolean isStripe = (b.id >= 9 && b.id <= 15);
        int col = ballColor(b.id);
        float rx = b.rollX * br * 0.42f;
        float ry = b.rollY * br * 0.42f;

        if (isStripe) {
            solidPaint.setColor(Color.rgb(245, 246, 248));
            c.drawCircle(bx, by, br, solidPaint);
            // Rolling stripe band clipped cleanly inside ball
            solidPaint.setColor(col);
            float bandTop = Math.max(by - br * 0.85f, by - br * 0.50f + ry * 0.45f);
            float bandBot = Math.min(by + br * 0.85f, by + br * 0.50f + ry * 0.45f);
            c.drawRoundRect(bx - br * 0.94f, bandTop, bx + br * 0.94f, bandBot, br * 0.38f, br * 0.38f, solidPaint);
        } else {
            solidPaint.setColor(col);
            c.drawCircle(bx, by, br, solidPaint);
        }

        // Rolling Number Circle (shifts across the 3D sphere as ball rolls!)
        if (b.id > 0) {
            float nx = bx + rx;
            float ny = by + ry;
            solidPaint.setColor(Color.argb(235, 255, 255, 255));
            c.drawCircle(nx, ny, br * 0.44f, solidPaint);
            numPaint.setTextSize(8.0f * scale);
            c.drawText(String.valueOf(b.id), nx, ny + 2.9f * scale, numPaint);
        }

        // 3D Spherical Lighting Overlay (bottom-right ambient occlusion + bright overhead specular!)
        solidPaint.setColor(Color.argb(65, 0, 0, 0));
        c.drawArc(bx - br, by - br, bx + br, by + br, 15, 165, false, solidPaint);
        solidPaint.setColor(Color.argb(145, 255, 255, 255));
        c.drawCircle(bx - br * 0.32f, by - br * 0.35f, br * 0.27f, solidPaint);
        solidPaint.setColor(Color.argb(210, 255, 255, 255));
        c.drawCircle(bx - br * 0.36f, by - br * 0.39f, br * 0.11f, solidPaint);
    }

    private void draw8BallHud(Canvas c, int width) {
        textPaint.setTextSize(14f * dp);
        String p1Txt = playerGroup[0] == 0 ? "P1 (未定花)"
            : (playerGroup[0] == 1 ? ("P1 全色 剩" + remainingInGroup(1)) : ("P1 花色 剩" + remainingInGroup(2)));
        String p2Name = online ? "P2" : "AI";
        String p2Txt = playerGroup[1] == 0 ? (p2Name + " (未定花)")
            : (playerGroup[1] == 1 ? (p2Name + " 全色 剩" + remainingInGroup(1)) : (p2Name + " 花色 剩" + remainingInGroup(2)));

        textPaint.setColor(turn == 0 ? Color.rgb(110, 255, 180) : Color.rgb(145, 165, 190));
        c.drawText((turn == 0 ? "▶ " : "") + p1Txt, width * 0.5f - 105f * dp, 28f * dp, textPaint);
        textPaint.setColor(turn == 1 ? Color.rgb(255, 178, 120) : Color.rgb(145, 165, 190));
        c.drawText((turn == 1 ? "▶ " : "") + p2Txt, width * 0.5f + 105f * dp, 28f * dp, textPaint);
    }

    private void drawPullPowerBar(Canvas c) {
        boolean active = isMyTurn();
        solidPaint.setColor(Color.argb(active ? 210 : 100, 18, 26, 40));
        c.drawRoundRect(pullBarRect, 14f * dp, 14f * dp, solidPaint);
        strokePaint.setStrokeWidth(1.5f * dp);
        strokePaint.setColor(active ? Color.rgb(110, 224, 175) : Color.rgb(65, 80, 105));
        c.drawRoundRect(pullBarRect, 14f * dp, 14f * dp, strokePaint);

        if (pullPower > 0.01f) {
            int col = pullPower < 0.45f ? Color.rgb(80, 230, 140)
                : (pullPower < 0.78f ? Color.rgb(250, 200, 60) : Color.rgb(255, 90, 90));
            solidPaint.setColor(Color.argb(190, Color.red(col), Color.green(col), Color.blue(col)));
            float fillTop = pullBarRect.top + 8f * dp;
            float fillH = (pullBarRect.height() - 16f * dp) * pullPower;
            c.drawRoundRect(pullBarRect.left + 6f * dp, fillTop, pullBarRect.right - 6f * dp, fillTop + fillH, 8f * dp, 8f * dp, solidPaint);
        }

        float cueY = pullBarRect.top + 16f * dp + pullPower * (pullBarRect.height() - 50f * dp);
        solidPaint.setColor(Color.rgb(235, 206, 158));
        c.drawRoundRect(pullBarRect.centerX() - 5f * dp, cueY, pullBarRect.centerX() + 5f * dp, pullBarRect.bottom - 10f * dp, 4f * dp, 4f * dp, solidPaint);
        solidPaint.setColor(Color.rgb(74, 185, 255));
        c.drawRect(pullBarRect.centerX() - 5f * dp, cueY, pullBarRect.centerX() + 5f * dp, cueY + 6f * dp, solidPaint);

        textPaint.setTextSize(10.5f * dp);
        textPaint.setColor(Color.rgb(200, 220, 240));
        c.drawText(pullingCue ? (Math.round(pullPower * 100) + "%") : "下拉出杆", pullBarRect.centerX(), pullBarRect.top - 6f * dp, textPaint);
    }

    private void drawFineTuneDial(Canvas c) {
        boolean active = isMyTurn();
        solidPaint.setColor(Color.argb(active ? 195 : 90, 18, 26, 40));
        c.drawRoundRect(fineBarRect, 12f * dp, 12f * dp, solidPaint);
        strokePaint.setStrokeWidth(1.2f * dp);
        strokePaint.setColor(Color.argb(120, 160, 200, 255));
        c.drawRoundRect(fineBarRect, 12f * dp, 12f * dp, strokePaint);
        strokePaint.setStrokeWidth(1.5f * dp);
        strokePaint.setColor(Color.argb(135, 200, 225, 255));
        for (int i = 1; i < 9; i++) {
            float y = fineBarRect.top + (fineBarRect.height() * i / 9f);
            c.drawLine(fineBarRect.left + 8f * dp, y, fineBarRect.right - 8f * dp, y, strokePaint);
        }
        textPaint.setTextSize(10f * dp);
        textPaint.setColor(Color.rgb(175, 205, 235));
        c.drawText("微调", fineBarRect.centerX(), fineBarRect.top - 6f * dp, textPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        int action = e.getActionMasked();

        if (action == MotionEvent.ACTION_DOWN) {
            if (hitBackButton(x, y)) return true;
            if (sceneBtnRect.contains(x, y)) {
                haptics.tick();
                sceneIdx = (sceneIdx + 1) % SCENES.length;
                rebuildSceneShaders();
                banner = "已切换场景：" + SCENES[sceneIdx].name;
                bannerTimer = 1.4f;
                return true;
            }
            if (winner != -1 && replayBtnRect.contains(x, y)) {
                haptics.tick();
                resetMatch();
                return true;
            }
            if (!isMyTurn()) return true;

            if (pullBarRect.contains(x, y) || x > pullBarRect.left - 18f * dp) {
                pullingCue = true;
                pullPower = 0f;
                lastTouchY = y;
                lastPowerTick = 0;
                haptics.tick();
                return true;
            }
            if (fineBarRect.contains(x, y) || x < fineBarRect.right + 12f * dp) {
                fineTuning = true;
                lastTouchY = y;
                return true;
            }
            aimingTable = true;
            updateAimFromPoint(x, y);
            return true;
        }

        if (action == MotionEvent.ACTION_MOVE) {
            if (pullingCue) {
                float dy = y - lastTouchY;
                pullPower = clamp(dy / (pullBarRect.height() * 0.78f), 0f, 1f);
                int step = (int) (pullPower * 7f);
                if (step != lastPowerTick) { lastPowerTick = step; haptics.tick(); }
                return true;
            }
            if (fineTuning) {
                float dy = y - lastTouchY;
                lastTouchY = y;
                aimAngle = normalizeAngle(aimAngle + dy * 0.0022f);
                sendAimToNet();
                return true;
            }
            if (aimingTable) {
                updateAimFromPoint(x, y);
                return true;
            }
        }

        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (pullingCue) {
                float p = pullPower;
                pullingCue = false;
                pullPower = 0f;
                if (p >= 0.05f && isMyTurn()) fireShot(p);
                else { banner = "已取消出杆"; bannerTimer = 1.0f; }
            }
            fineTuning = false;
            aimingTable = false;
            return true;
        }
        return true;
    }

    private void updateAimFromPoint(float sx, float sy) {
        aimAngle = (float) Math.atan2((sy - offY) / scale - balls[0].y, (sx - offX) / scale - balls[0].x);
        sendAimToNet();
    }

    private void sendAimToNet() {
        if (!online || network == null) return;
        long now = System.currentTimeMillis();
        if (now - lastAimNetMs < 40) return;
        lastAimNetMs = now;
        try {
            JSONObject ev = new JSONObject();
            ev.put("type", "aim");
            ev.put("angle", aimAngle);
            network.sendEvent(ev);
        } catch (Throwable ignored) {}
    }

    private float wx(float x) { return offX + x * scale; }
    private float wy(float y) { return offY + y * scale; }
    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }
    private static float wrapRoll(float v) {
        if (v > 1f) return v - 2f;
        if (v < -1f) return v + 2f;
        return v;
    }
    private static float normalizeAngle(float a) {
        while (a > Math.PI) a -= (float) (2.0 * Math.PI);
        while (a < -Math.PI) a += (float) (2.0 * Math.PI);
        return a;
    }
}
