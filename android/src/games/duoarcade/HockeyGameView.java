package games.duoarcade;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Random;

public final class HockeyGameView extends GameView {
    private static final float WORLD_W = 800f;
    private static final float WORLD_H = 440f;
    private static final float PUCK_R = 16f;
    private static final float PAD_R = 24f;
    private static final float GOAL_TOP = 152f;
    private static final float GOAL_BOT = 288f;
    private static final int WIN_SCORE = 7;

    private final NetworkClient network;
    private final boolean online;
    private final int mySeat;

    // World state
    private final float[] padX = {180f, 620f};
    private final float[] padY = {220f, 220f};
    private final float[] padVx = {0f, 0f};
    private final float[] padVy = {0f, 0f};
    private final float[] targetX = {180f, 620f};
    private final float[] targetY = {220f, 220f};
    private final float[] padPulse = {0f, 0f};

    private float puckX = 400f, puckY = 220f, puckVx = 0f, puckVy = 0f;
    private float serveTimer = 0.8f;
    private int serveSide = -1;
    private final int[] score = {0, 0};
    private int winner = -1;
    private String banner = "";
    private float bannerTimer = 0f;

    // Juice: hit-stop, screen shake, wall flash, comet trail, sparks, shockwaves
    private float hitStop = 0f;
    private float shakeAmt = 0f;
    private float wallFlashTop = 0f, wallFlashBot = 0f, wallFlashLeft = 0f, wallFlashRight = 0f;
    private float goalFlash = 0f;
    private int goalFlashSide = 0;

    private static final int TRAIL_LEN = 18;
    private final float[] trailX = new float[TRAIL_LEN];
    private final float[] trailY = new float[TRAIL_LEN];
    private int trailHead = 0;

    private static final int MAX_SPARKS = 64;
    private final float[] spX = new float[MAX_SPARKS];
    private final float[] spY = new float[MAX_SPARKS];
    private final float[] spVx = new float[MAX_SPARKS];
    private final float[] spVy = new float[MAX_SPARKS];
    private final float[] spLife = new float[MAX_SPARKS];
    private final int[] spColor = new int[MAX_SPARKS];
    private int sparkIdx = 0;

    private static final int MAX_RINGS = 10;
    private final float[] rgX = new float[MAX_RINGS];
    private final float[] rgY = new float[MAX_RINGS];
    private final float[] rgR = new float[MAX_RINGS];
    private final float[] rgLife = new float[MAX_RINGS];
    private final int[] rgColor = new int[MAX_RINGS];
    private int ringIdx = 0;

    private final Random rng = new Random();

    // Multi-touch Floating Free-Slide Joystick (thumb never blocks the mallet!)
    private int leftPointerId = -1;
    private int rightPointerId = -1;
    private boolean localTwoPlayer = false;
    private long lastNetSendMs = 0L;
    private final float[] joyAnchorX = {0f, 0f};
    private final float[] joyAnchorY = {0f, 0f};
    private final float[] joyCurX = {0f, 0f};
    private final float[] joyCurY = {0f, 0f};
    private final float[] joyLastX = {0f, 0f};
    private final float[] joyLastY = {0f, 0f};
    private final boolean[] joyActive = {false, false};
    private float sensitivity = 1.65f;
    private final RectF sensBtnRect = new RectF();

    // Layout transform
    private float scale = 1f, offX = 0f, offY = 0f;
    private final RectF tableRect = new RectF();
    private final RectF replayBtnRect = new RectF();

    // Pre-allocated Paints (zero GC per frame)
    private final Paint bgPaint = new Paint();
    private final Paint tableFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint solidPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public HockeyGameView(Context context, Haptics haptics, SoundEngine sound, NetworkClient network, HostCallback host) {
        super(context, haptics, sound, host);
        this.network = network;
        this.online = network != null && network.isOnline();
        this.mySeat = (online && network.getTicket() != null) ? network.getTicket().seat : 0;

        bgPaint.setColor(Color.rgb(9, 13, 24));
        tableFill.setColor(Color.rgb(16, 24, 41));
        borderPaint.setStyle(Paint.Style.STROKE);
        linePaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStyle(Paint.Style.STROKE);

        textPaint.setColor(Color.WHITE);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.CENTER);

        subTextPaint.setColor(Color.rgb(175, 198, 228));
        subTextPaint.setTextAlign(Paint.Align.CENTER);

        resetRound(-1);
    }

    private void resetRound(int side) {
        padX[0] = 175f; padY[0] = 220f; targetX[0] = 175f; targetY[0] = 220f;
        padX[1] = 625f; padY[1] = 220f; targetX[1] = 625f; targetY[1] = 220f;
        padVx[0] = padVy[0] = padVx[1] = padVy[1] = 0f;
        puckX = 400f; puckY = 220f; puckVx = 0f; puckVy = 0f;
        serveTimer = 0.7f;
        serveSide = side;
        for (int i = 0; i < TRAIL_LEN; i++) {
            trailX[i] = puckX;
            trailY[i] = puckY;
        }
    }

    private void restartMatch() {
        score[0] = 0;
        score[1] = 0;
        winner = -1;
        banner = "";
        bannerTimer = 0f;
        resetRound(-1);
        if (online && network != null) network.sendReplay();
    }

    @Override
    protected void onViewportChanged(int width, int height) {
        float marginX = 20f * dp;
        float marginTop = 52f * dp;
        float marginBot = 16f * dp;
        float availW = Math.max(100f, width - marginX * 2f);
        float availH = Math.max(100f, height - marginTop - marginBot);
        scale = Math.min(availW / WORLD_W, availH / WORLD_H);
        offX = (width - WORLD_W * scale) * 0.5f;
        offY = marginTop + (availH - WORLD_H * scale) * 0.5f;
        tableRect.set(offX + 34f * scale, offY + 27f * scale, offX + 766f * scale, offY + 413f * scale);
        sensBtnRect.set(width - 108f * dp, 10f * dp, width - 14f * dp, 44f * dp);
    }

    @Override
    public void onServerSnapshot(JSONObject snapshot) {
        if (!online) return;
        try {
            JSONObject s = snapshot.optJSONObject("state");
            if (s == null) return;
            JSONArray sc = s.optJSONArray("score");
            if (sc != null && sc.length() >= 2) {
                int s0 = sc.optInt(0), s1 = sc.optInt(1);
                if (s0 != score[0] || s1 != score[1]) {
                    sound.playGoal();
                    haptics.goal();
                    goalFlash = 1f;
                    goalFlashSide = (s0 > score[0]) ? 1 : 0;
                }
                score[0] = s0;
                score[1] = s1;
            }
            JSONArray pads = s.optJSONArray("pads");
            if (pads != null && pads.length() >= 2) {
                for (int i = 0; i < 2; i++) {
                    JSONObject p = pads.getJSONObject(i);
                    padX[i] = (float) p.optDouble("x", padX[i]);
                    padY[i] = (float) p.optDouble("y", padY[i]);
                }
            }
            JSONObject pk = s.optJSONObject("puck");
            if (pk != null) {
                float nx = (float) pk.optDouble("x", puckX);
                float ny = (float) pk.optDouble("y", puckY);
                float nvx = (float) pk.optDouble("vx", puckVx);
                float nvy = (float) pk.optDouble("vy", puckVy);
                float dv = (float) Math.hypot(nvx - puckVx, nvy - puckVy);
                if (dv > 190f) {
                    float intensity = Math.min(1f, dv / 900f);
                    sound.playHockeyHit(intensity);
                    haptics.hit(intensity);
                    spawnSparks(nx, ny, 12, Color.rgb(120, 232, 255));
                    spawnRing(nx, ny, Color.rgb(120, 232, 255));
                    shakeAmt = Math.max(shakeAmt, intensity * 9f);
                }
                puckX = nx; puckY = ny; puckVx = nvx; puckVy = nvy;
            }
            if (!s.isNull("result")) {
                winner = s.optInt("result", -1);
            } else {
                winner = -1;
            }
        } catch (Throwable ignored) {}
    }

    @Override
    protected void updateGame(float dt) {
        // Update visual effects even during hit-stop
        shakeAmt = Math.max(0f, shakeAmt - dt * 36f);
        wallFlashTop = Math.max(0f, wallFlashTop - dt * 3.5f);
        wallFlashBot = Math.max(0f, wallFlashBot - dt * 3.5f);
        wallFlashLeft = Math.max(0f, wallFlashLeft - dt * 3.5f);
        wallFlashRight = Math.max(0f, wallFlashRight - dt * 3.5f);
        goalFlash = Math.max(0f, goalFlash - dt * 2.2f);
        padPulse[0] = Math.max(0f, padPulse[0] - dt * 4.5f);
        padPulse[1] = Math.max(0f, padPulse[1] - dt * 4.5f);
        if (bannerTimer > 0f) bannerTimer = Math.max(0f, bannerTimer - dt);

        // Update particles
        for (int i = 0; i < MAX_SPARKS; i++) {
            if (spLife[i] <= 0f) continue;
            spLife[i] -= dt * 2.4f;
            spX[i] += spVx[i] * dt;
            spY[i] += spVy[i] * dt;
            spVx[i] *= (1f - dt * 3.2f);
            spVy[i] *= (1f - dt * 3.2f);
        }
        for (int i = 0; i < MAX_RINGS; i++) {
            if (rgLife[i] <= 0f) continue;
            rgLife[i] -= dt * 3.2f;
            rgR[i] += dt * 190f;
        }

        // Trail ring buffer
        trailX[trailHead] = puckX;
        trailY[trailHead] = puckY;
        trailHead = (trailHead + 1) % TRAIL_LEN;

        if (online || winner != -1) return;

        if (hitStop > 0f) {
            hitStop -= dt;
            return;
        }

        // Solo AI controls right mallet if no second finger is controlling it
        if (!localTwoPlayer && rightPointerId == -1) {
            updateAi(dt);
        }

        // Move mallets smoothly with high responsiveness (1:1 tracking)
        for (int i = 0; i < 2; i++) {
            float lo = i == 0 ? 64f : 426f;
            float hi = i == 0 ? 374f : 736f;
            float ox = padX[i], oy = padY[i];
            float tx = clamp(targetX[i], lo, hi);
            float ty = clamp(targetY[i], 54f, 386f);
            float dx = tx - padX[i], dy = ty - padY[i];
            float dist = (float) Math.hypot(dx, dy);
            float maxStep = (i == 1 && !localTwoPlayer) ? (540f * dt) : (1650f * dt);
            if (dist > 0.01f) {
                float step = Math.min(1f, maxStep / dist);
                padX[i] += dx * step;
                padY[i] += dy * step;
            }
            padX[i] = clamp(padX[i], lo, hi);
            padY[i] = clamp(padY[i], 54f, 386f);
            padVx[i] = (padX[i] - ox) / dt;
            padVy[i] = (padY[i] - oy) / dt;
        }

        if (serveTimer > 0f) {
            serveTimer -= dt;
            if (serveTimer <= 0f) {
                puckVx = 280f * serveSide;
                puckVy = ((score[0] + score[1]) % 2 == 0) ? 72f : -72f;
                sound.playWallBounce(0.5f);
            }
            return;
        }

        // Sub-step puck physics for rock-solid high-speed collisions
        int subSteps = 3;
        float subDt = dt / subSteps;
        for (int s = 0; s < subSteps; s++) {
            puckX += puckVx * subDt;
            puckY += puckVy * subDt;
            float drag = (float) Math.exp(-0.14f * subDt);
            puckVx *= drag;
            puckVy *= drag;

            // Top / bottom walls
            if (puckY < 43f) {
                puckY = 43f;
                puckVy = Math.abs(puckVy) * 0.96f;
                onWallHit(puckX, 34f, 0);
            } else if (puckY > 397f) {
                puckY = 397f;
                puckVy = -Math.abs(puckVy) * 0.96f;
                onWallHit(puckX, 406f, 1);
            }

            // Left / right walls outside goal mouths
            if (puckY < GOAL_TOP || puckY > GOAL_BOT) {
                if (puckX < 50f) {
                    puckX = 50f;
                    puckVx = Math.abs(puckVx) * 0.96f;
                    onWallHit(38f, puckY, 2);
                } else if (puckX > 750f) {
                    puckX = 750f;
                    puckVx = -Math.abs(puckVx) * 0.96f;
                    onWallHit(762f, puckY, 3);
                }
            }

            // Mallet collisions
            for (int i = 0; i < 2; i++) {
                float dx = puckX - padX[i];
                float dy = puckY - padY[i];
                float d = (float) Math.hypot(dx, dy);
                float minDist = PUCK_R + PAD_R;
                if (d < minDist) {
                    float nx = d > 0.001f ? dx / d : (i == 0 ? 1f : -1f);
                    float ny = d > 0.001f ? dy / d : 0f;
                    puckX = padX[i] + nx * minDist;
                    puckY = padY[i] + ny * minDist;
                    float relInward = (padVx[i] - puckVx) * nx + (padVy[i] - puckVy) * ny;
                    if (relInward > 0f) {
                        float impulse = Math.max(120f, 1.78f * relInward);
                        puckVx += nx * impulse;
                        puckVy += ny * impulse;
                        float spd = (float) Math.hypot(puckVx, puckVy);
                        if (spd > 1080f) {
                            puckVx = puckVx * 1080f / spd;
                            puckVy = puckVy * 1080f / spd;
                        }
                        float intensity = clamp(relInward / 760f, 0.15f, 1f);
                        padPulse[i] = 1f;
                        int col = (i == 0) ? Color.rgb(86, 220, 255) : Color.rgb(255, 118, 174);
                        spawnSparks(puckX - nx * PUCK_R, puckY - ny * PUCK_R, (int) (8 + intensity * 16), col);
                        spawnRing(puckX - nx * PUCK_R, puckY - ny * PUCK_R, col);
                        sound.playHockeyHit(intensity);
                        haptics.hit(intensity);
                        shakeAmt = Math.max(shakeAmt, intensity * 10f);
                        if (intensity > 0.72f) hitStop = 0.022f;
                    }
                }
            }

            // Goals
            if (puckX < 24f || puckX > 776f) {
                int scorer = puckX < 24f ? 1 : 0;
                score[scorer]++;
                goalFlash = 1f;
                goalFlashSide = puckX < 24f ? 0 : 1;
                shakeAmt = 14f;
                spawnSparks(puckX < 24f ? 38f : 762f, puckY, 28, scorer == 0 ? Color.rgb(86, 220, 255) : Color.rgb(255, 118, 174));
                spawnRing(puckX < 24f ? 38f : 762f, puckY, Color.WHITE);
                sound.playGoal();
                haptics.goal();
                if (score[scorer] >= WIN_SCORE) {
                    winner = scorer;
                    banner = (scorer == 0 ? "P1 获胜！" : (localTwoPlayer ? "P2 获胜！" : "AI 获胜！"));
                } else {
                    banner = (scorer == 0 ? "P1 破门得分！" : (localTwoPlayer ? "P2 破门得分！" : "对手进球！"));
                    bannerTimer = 1.25f;
                    resetRound(scorer == 0 ? 1 : -1);
                }
                break;
            }
        }
    }

    private void updateAi(float dt) {
        if (puckX > 390f) {
            // Attack puck in AI half
            float leadX = clamp(puckX + puckVx * 0.06f, 440f, 720f);
            float leadY = clamp(puckY + puckVy * 0.06f, 65f, 375f);
            if (puckX < padX[1] - 12f) {
                // Strike toward left goal
                targetX[1] = leadX - 18f;
                targetY[1] = leadY;
            } else {
                // Circle around behind puck so AI doesn't own-goal
                targetX[1] = Math.min(725f, puckX + 38f);
                targetY[1] = puckY < 220f ? puckY + 46f : puckY - 46f;
            }
        } else {
            // Defend goal mouth
            targetX[1] = 665f;
            float predictY = puckY + puckVy * 0.16f;
            targetY[1] = clamp(predictY, 130f, 310f);
        }
    }

    private void onWallHit(float x, float y, int wall) {
        float spd = (float) Math.hypot(puckVx, puckVy);
        float intensity = clamp(spd / 850f, 0.12f, 1f);
        if (wall == 0) wallFlashTop = Math.max(wallFlashTop, intensity);
        else if (wall == 1) wallFlashBot = Math.max(wallFlashBot, intensity);
        else if (wall == 2) wallFlashLeft = Math.max(wallFlashLeft, intensity);
        else wallFlashRight = Math.max(wallFlashRight, intensity);
        spawnSparks(x, y, 6, Color.rgb(190, 225, 255));
        sound.playWallBounce(intensity);
        if (intensity > 0.45f) haptics.tick();
    }

    private void spawnSparks(float x, float y, int count, int color) {
        for (int i = 0; i < count; i++) {
            int idx = sparkIdx;
            sparkIdx = (sparkIdx + 1) % MAX_SPARKS;
            float a = rng.nextFloat() * 6.28318f;
            float s = 90f + rng.nextFloat() * 340f;
            spX[idx] = x;
            spY[idx] = y;
            spVx[idx] = (float) Math.cos(a) * s;
            spVy[idx] = (float) Math.sin(a) * s;
            spLife[idx] = 0.65f + rng.nextFloat() * 0.35f;
            spColor[idx] = color;
        }
    }

    private void spawnRing(float x, float y, int color) {
        int idx = ringIdx;
        ringIdx = (ringIdx + 1) % MAX_RINGS;
        rgX[idx] = x;
        rgY[idx] = y;
        rgR[idx] = 14f;
        rgLife[idx] = 1f;
        rgColor[idx] = color;
    }

    @Override
    protected void renderGame(Canvas c, int width, int height) {
        c.drawRect(0, 0, width, height, bgPaint);

        // Apply screen shake
        c.save();
        if (shakeAmt > 0.2f) {
            float sx = (rng.nextFloat() * 2f - 1f) * shakeAmt * dp * 0.55f;
            float sy = (rng.nextFloat() * 2f - 1f) * shakeAmt * dp * 0.55f;
            c.translate(sx, sy);
        }

        // Table outer glow & surface
        float r = 22f * scale;
        c.drawRoundRect(tableRect, r, r, tableFill);

        // Subtle rink markings
        linePaint.setStrokeWidth(2.4f * scale);
        linePaint.setColor(Color.argb(65, 110, 175, 255));
        float cx = wx(400f), cy = wy(220f);
        c.drawLine(cx, tableRect.top, cx, tableRect.bottom, linePaint);
        c.drawCircle(cx, cy, 66f * scale, linePaint);

        // Goal creases
        linePaint.setColor(Color.argb(95, 86, 220, 255));
        c.drawArc(tableRect.left - 58f * scale, wy(GOAL_TOP), tableRect.left + 58f * scale, wy(GOAL_BOT), -90, 180, false, linePaint);
        linePaint.setColor(Color.argb(95, 255, 118, 174));
        c.drawArc(tableRect.right - 58f * scale, wy(GOAL_TOP), tableRect.right + 58f * scale, wy(GOAL_BOT), 90, 180, false, linePaint);

        // Neon rails
        borderPaint.setStrokeWidth(4.5f * scale);
        borderPaint.setColor(Color.rgb(66, 112, 184));
        c.drawRoundRect(tableRect, r, r, borderPaint);

        // Wall impact flashes
        if (wallFlashTop > 0f) {
            glowPaint.setStrokeWidth(7f * scale);
            glowPaint.setColor(Color.argb((int) (wallFlashTop * 220), 140, 230, 255));
            c.drawLine(tableRect.left + r, tableRect.top, tableRect.right - r, tableRect.top, glowPaint);
        }
        if (wallFlashBot > 0f) {
            glowPaint.setStrokeWidth(7f * scale);
            glowPaint.setColor(Color.argb((int) (wallFlashBot * 220), 140, 230, 255));
            c.drawLine(tableRect.left + r, tableRect.bottom, tableRect.right - r, tableRect.bottom, glowPaint);
        }

        // Goal slots (open glowing mouths)
        solidPaint.setColor(Color.rgb(8, 12, 22));
        c.drawRect(tableRect.left - 6f * scale, wy(GOAL_TOP), tableRect.left + 6f * scale, wy(GOAL_BOT), solidPaint);
        c.drawRect(tableRect.right - 6f * scale, wy(GOAL_TOP), tableRect.right + 6f * scale, wy(GOAL_BOT), solidPaint);

        glowPaint.setStrokeWidth(5f * scale);
        glowPaint.setColor(Color.rgb(86, 220, 255));
        c.drawLine(tableRect.left, wy(GOAL_TOP), tableRect.left, wy(GOAL_BOT), glowPaint);
        glowPaint.setColor(Color.rgb(255, 118, 174));
        c.drawLine(tableRect.right, wy(GOAL_TOP), tableRect.right, wy(GOAL_BOT), glowPaint);

        // Goal flash overlay
        if (goalFlash > 0f) {
            solidPaint.setColor(Color.argb((int) (goalFlash * 95), goalFlashSide == 0 ? 255 : 86, goalFlashSide == 0 ? 118 : 220, goalFlashSide == 0 ? 174 : 255));
            c.drawRoundRect(tableRect, r, r, solidPaint);
        }

        // Shockwave rings
        for (int i = 0; i < MAX_RINGS; i++) {
            if (rgLife[i] <= 0f) continue;
            glowPaint.setStrokeWidth(3.2f * scale * rgLife[i]);
            glowPaint.setColor(Color.argb((int) (rgLife[i] * 210), Color.red(rgColor[i]), Color.green(rgColor[i]), Color.blue(rgColor[i])));
            c.drawCircle(wx(rgX[i]), wy(rgY[i]), rgR[i] * scale, glowPaint);
        }

        // Puck comet trail
        float puckSpeed = (float) Math.hypot(puckVx, puckVy);
        if (puckSpeed > 90f) {
            for (int k = 0; k < TRAIL_LEN; k++) {
                int idx = (trailHead + k) % TRAIL_LEN;
                float frac = (float) (k + 1) / TRAIL_LEN;
                int alpha = (int) (frac * frac * Math.min(1f, puckSpeed / 650f) * 140);
                solidPaint.setColor(Color.argb(alpha, 168, 240, 255));
                c.drawCircle(wx(trailX[idx]), wy(trailY[idx]), PUCK_R * scale * (0.35f + 0.60f * frac), solidPaint);
            }
        }

        // Puck
        float px = wx(puckX), py = wy(puckY), pr = PUCK_R * scale;
        solidPaint.setColor(Color.argb(75, 130, 240, 255));
        c.drawCircle(px, py, pr * 1.45f, solidPaint);
        solidPaint.setColor(Color.rgb(240, 250, 255));
        c.drawCircle(px, py, pr, solidPaint);
        borderPaint.setStrokeWidth(2.6f * scale);
        borderPaint.setColor(Color.rgb(92, 215, 255));
        c.drawCircle(px, py, pr * 0.72f, borderPaint);

        // Mallets
        drawMallet(c, 0, Color.rgb(72, 214, 255), Color.rgb(18, 72, 108));
        drawMallet(c, 1, Color.rgb(255, 108, 168), Color.rgb(112, 24, 62));

        // Sparks
        for (int i = 0; i < MAX_SPARKS; i++) {
            if (spLife[i] <= 0f) continue;
            solidPaint.setColor(Color.argb((int) (Math.min(1f, spLife[i]) * 255), Color.red(spColor[i]), Color.green(spColor[i]), Color.blue(spColor[i])));
            c.drawCircle(wx(spX[i]), wy(spY[i]), (2.5f + 3.0f * spLife[i]) * scale, solidPaint);
        }

        c.restore();

        // Top HUD
        drawBackButton(c, 14f * dp, 10f * dp);

        // Sensitivity toggle pill
        solidPaint.setColor(Color.argb(185, 22, 32, 52));
        c.drawRoundRect(sensBtnRect, 17f * dp, 17f * dp, solidPaint);
        borderPaint.setStrokeWidth(1.3f * dp);
        borderPaint.setColor(Color.argb(130, 100, 210, 255));
        c.drawRoundRect(sensBtnRect, 17f * dp, 17f * dp, borderPaint);
        textPaint.setTextSize(12f * dp);
        textPaint.setColor(Color.rgb(190, 232, 255));
        c.drawText(String.format("灵敏 %.1fx", sensitivity), sensBtnRect.centerX(), sensBtnRect.centerY() + 4.5f * dp, textPaint);

        // Floating free-slide joystick visual (only visible while touching, zero visual clutter)
        for (int i = 0; i < 2; i++) {
            if (!joyActive[i]) continue;
            int col = (i == 0) ? Color.rgb(86, 220, 255) : Color.rgb(255, 118, 174);
            solidPaint.setColor(Color.argb(38, Color.red(col), Color.green(col), Color.blue(col)));
            c.drawCircle(joyAnchorX[i], joyAnchorY[i], 42f * dp, solidPaint);
            borderPaint.setStrokeWidth(2f * dp);
            borderPaint.setColor(Color.argb(125, Color.red(col), Color.green(col), Color.blue(col)));
            c.drawCircle(joyAnchorX[i], joyAnchorY[i], 42f * dp, borderPaint);
            solidPaint.setColor(Color.argb(165, Color.red(col), Color.green(col), Color.blue(col)));
            c.drawCircle(joyCurX[i], joyCurY[i], 16f * dp, solidPaint);
        }

        textPaint.setTextSize(22f * dp);
        textPaint.setColor(Color.rgb(86, 220, 255));
        c.drawText(String.valueOf(score[0]), width * 0.5f - 46f * dp, 34f * dp, textPaint);
        textPaint.setColor(Color.argb(140, 255, 255, 255));
        c.drawText(":", width * 0.5f, 33f * dp, textPaint);
        textPaint.setColor(Color.rgb(255, 118, 174));
        c.drawText(String.valueOf(score[1]), width * 0.5f + 46f * dp, 34f * dp, textPaint);

        subTextPaint.setTextSize(11f * dp);
        String hint = online ? ("联机对战 · 任意位置自由滑杆操控（不挡球槌）") : "任意位置按住自由滑杆操控（不挡球槌）· 右上角可调灵敏度";
        c.drawText(hint, width * 0.5f, height - 4f * dp, subTextPaint);

        if (bannerTimer > 0f && !banner.isEmpty()) {
            textPaint.setTextSize(26f * dp);
            textPaint.setColor(Color.WHITE);
            c.drawText(banner, width * 0.5f, height * 0.5f, textPaint);
        }

        if (winner != -1) {
            solidPaint.setColor(Color.argb(175, 10, 15, 28));
            c.drawRect(0, 0, width, height, solidPaint);
            textPaint.setTextSize(32f * dp);
            textPaint.setColor(winner == 0 ? Color.rgb(86, 220, 255) : Color.rgb(255, 118, 174));
            c.drawText(banner.isEmpty() ? ("P" + (winner + 1) + " 获胜！") : banner, width * 0.5f, height * 0.44f, textPaint);

            replayBtnRect.set(width * 0.5f - 86f * dp, height * 0.52f, width * 0.5f + 86f * dp, height * 0.52f + 44f * dp);
            solidPaint.setColor(Color.rgb(207, 247, 148));
            c.drawRoundRect(replayBtnRect, 22f * dp, 22f * dp, solidPaint);
            textPaint.setTextSize(16f * dp);
            textPaint.setColor(Color.rgb(12, 18, 28));
            c.drawText("再来一局", replayBtnRect.centerX(), replayBtnRect.centerY() + 6f * dp, textPaint);
        }
    }

    private void drawMallet(Canvas c, int i, int neon, int core) {
        float x = wx(padX[i]), y = wy(padY[i]);
        float r = PAD_R * scale * (1f + padPulse[i] * 0.14f);
        // Outer glow
        solidPaint.setColor(Color.argb(55 + (int) (padPulse[i] * 90), Color.red(neon), Color.green(neon), Color.blue(neon)));
        c.drawCircle(x, y, r * 1.42f, solidPaint);
        // Body
        solidPaint.setColor(core);
        c.drawCircle(x, y, r, solidPaint);
        borderPaint.setStrokeWidth(4f * scale);
        borderPaint.setColor(neon);
        c.drawCircle(x, y, r - 2f * scale, borderPaint);
        // Inner grip knob
        solidPaint.setColor(neon);
        c.drawCircle(x, y, r * 0.42f, solidPaint);
        solidPaint.setColor(Color.argb(120, 255, 255, 255));
        c.drawCircle(x - r * 0.12f, y - r * 0.12f, r * 0.16f, solidPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        int idx = e.getActionIndex();
        int pid = e.getPointerId(idx);

        if (action == MotionEvent.ACTION_DOWN) {
            if (hitBackButton(e.getX(), e.getY())) return true;
            if (sensBtnRect.contains(e.getX(), e.getY())) {
                haptics.tick();
                if (sensitivity < 1.5f) sensitivity = 1.65f;
                else if (sensitivity < 2.0f) sensitivity = 2.2f;
                else sensitivity = 1.25f;
                return true;
            }
            if (winner != -1 && replayBtnRect.contains(e.getX(), e.getY())) {
                haptics.tick();
                restartMatch();
                return true;
            }
        }

        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                float sx = e.getX(idx), sy = e.getY(idx);
                if (online) {
                    int s = mySeat;
                    if (s == 0) leftPointerId = pid;
                    else rightPointerId = pid;
                    beginFreeJoy(s, sx, sy);
                } else {
                    if (sx < getWidth() * 0.5f && leftPointerId == -1) {
                        leftPointerId = pid;
                        beginFreeJoy(0, sx, sy);
                    } else if (sx >= getWidth() * 0.5f && rightPointerId == -1) {
                        rightPointerId = pid;
                        localTwoPlayer = true;
                        beginFreeJoy(1, sx, sy);
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                for (int p = 0; p < e.getPointerCount(); p++) {
                    int id = e.getPointerId(p);
                    if (id == leftPointerId) moveFreeJoy(0, e.getX(p), e.getY(p));
                    else if (id == rightPointerId) moveFreeJoy(1, e.getX(p), e.getY(p));
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (pid == leftPointerId) { leftPointerId = -1; joyActive[0] = false; }
                if (pid == rightPointerId) { rightPointerId = -1; joyActive[1] = false; }
                return true;
            }
        }
        return true;
    }

    private void beginFreeJoy(int seat, float sx, float sy) {
        joyActive[seat] = true;
        joyAnchorX[seat] = sx;
        joyAnchorY[seat] = sy;
        joyCurX[seat] = sx;
        joyCurY[seat] = sy;
        joyLastX[seat] = sx;
        joyLastY[seat] = sy;
        targetX[seat] = padX[seat];
        targetY[seat] = padY[seat];
    }

    private void moveFreeJoy(int seat, float sx, float sy) {
        float dx = sx - joyLastX[seat];
        float dy = sy - joyLastY[seat];
        joyLastX[seat] = sx;
        joyLastY[seat] = sy;
        joyCurX[seat] = sx;
        joyCurY[seat] = sy;
        // Floating joystick ring smoothly follows wide swipes
        float adx = sx - joyAnchorX[seat], ady = sy - joyAnchorY[seat];
        float ad = (float) Math.hypot(adx, ady);
        float maxR = 42f * dp;
        if (ad > maxR && ad > 0.01f) {
            joyAnchorX[seat] = sx - (adx / ad) * maxR;
            joyAnchorY[seat] = sy - (ady / ad) * maxR;
        }
        float lo = seat == 0 ? 64f : 426f;
        float hi = seat == 0 ? 374f : 736f;
        float ntx = clamp(targetX[seat] + (dx / scale) * sensitivity, lo, hi);
        float nty = clamp(targetY[seat] + (dy / scale) * sensitivity, 54f, 386f);
        setPadTarget(seat, ntx, nty);
    }

    private void setPadTarget(int seat, float wxVal, float wyVal) {
        targetX[seat] = wxVal;
        targetY[seat] = wyVal;
        if (online && network != null && seat == mySeat) {
            long now = System.currentTimeMillis();
            if (now - lastNetSendMs >= 28) {
                lastNetSendMs = now;
                try {
                    JSONObject ev = new JSONObject();
                    ev.put("type", "target");
                    ev.put("x", wxVal);
                    ev.put("y", wyVal);
                    network.sendEvent(ev);
                } catch (Throwable ignored) {}
            }
        }
    }

    private float wx(float x) { return offX + x * scale; }
    private float wy(float y) { return offY + y * scale; }
    private float sxToWorld(float sx) { return (sx - offX) / scale; }
    private float syToWorld(float sy) { return (sy - offY) / scale; }
    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }
}
