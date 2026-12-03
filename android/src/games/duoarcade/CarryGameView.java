package games.duoarcade;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Random;

public final class CarryGameView extends GameView {
    private static final float TOP_SPEED = 5.4f;
    private static final float IDLE_HEIGHT = 0.46f;

    private static final class Obstacle {
        final float at;
        final String type; // boulder, beam, chandelier, steps, pit_bridge
        final String name;
        final float width;
        final float clearanceY; // meters above ground for overhead beams, or height of boulder
        final int liftRear, liftFront;
        final float maxSpeed;
        float hitShake = 0f;
        boolean cleared = false;

        Obstacle(float at, String type, String name, float width, float clearanceY, int lr, int lf, float maxSpeed) {
            this.at = at; this.type = type; this.name = name; this.width = width;
            this.clearanceY = clearanceY; this.liftRear = lr; this.liftFront = lf; this.maxSpeed = maxSpeed;
        }
    }

    private static final class Level {
        final String name;
        final float length;
        final float checkpoint;
        final Obstacle[] obstacles;
        final float[][] terrain; // {meter, elevationMeters}

        Level(String name, float length, float checkpoint, Obstacle[] obstacles, float[][] terrain) {
            this.name = name; this.length = length; this.checkpoint = checkpoint;
            this.obstacles = obstacles; this.terrain = terrain;
        }
    }

    // Dramatic multi-elevation physics terrains with steep hills, valleys, stone ledges, and low beams!
    private static final Level[] LEVELS = {
        new Level("乱石古道", 40f, 20f,
            new Obstacle[]{
                new Obstacle(9.5f, "boulder", "拦路巨石", 1.1f, 0.72f, 1, 1, TOP_SPEED),
                new Obstacle(17.5f, "beam", "低矮横梁", 1.4f, 1.35f, 0, 0, TOP_SPEED),
                new Obstacle(27.5f, "steps", "乱石陡坡", 2.0f, 0.55f, 1, 0, 2.7f),
                new Obstacle(34.5f, "chandelier", "悬吊铜灯", 1.3f, 1.32f, 0, 0, TOP_SPEED)
            },
            new float[][]{{0, 0}, {5, 0}, {9, 0.35f}, {13, -0.25f}, {18, 0}, {24, 0}, {29, 1.55f}, {33, 1.55f}, {37, 0.35f}, {40, 0.35f}}),
        new Level("断桥山谷", 46f, 23f,
            new Obstacle[]{
                new Obstacle(10.5f, "steps", "上桥陡坎", 1.8f, 0.6f, 1, 0, 3.0f),
                new Obstacle(19.5f, "chandelier", "古桥低檐", 1.5f, 1.30f, 0, 0, TOP_SPEED),
                new Obstacle(29.0f, "boulder", "塌方石块", 1.2f, 0.78f, 1, 1, TOP_SPEED),
                new Obstacle(37.5f, "steps", "下山碎石", 1.9f, 0.55f, 0, 1, 2.5f)
            },
            new float[][]{{0, 0}, {6, 0}, {12, 1.85f}, {22, 1.85f}, {27, 0.65f}, {32, 0.95f}, {39, -0.35f}, {46, 0}}),
        new Level("幽月钟台", 48f, 24f,
            new Obstacle[]{
                new Obstacle(10.0f, "beam", "钟楼矮门", 1.5f, 1.28f, 0, 0, TOP_SPEED),
                new Obstacle(18.5f, "boulder", "断碑石阶", 1.2f, 0.78f, 1, 1, 2.8f),
                new Obstacle(28.5f, "steps", "长阶陡坡", 2.0f, 0.60f, 1, 0, 2.6f),
                new Obstacle(38.0f, "chandelier", "低垂铁链", 1.4f, 1.30f, 0, 0, TOP_SPEED)
            },
            new float[][]{{0, 0}, {7, 0}, {13, -0.35f}, {19, 0.65f}, {25, 0.65f}, {31, 2.05f}, {36, 1.75f}, {42, 0.45f}, {48, 0.45f}})
    };

    private final NetworkClient network;
    private final boolean online;
    private final int mySeat;

    // Core state
    private int levelIdx = 0;
    private float checkpoint = 0f;
    private float distance = 0f;
    private int nextObs = 0;
    private int hearts = 3;
    private final float[] throttle = {0f, 0f};
    private final float[] lift = {IDLE_HEIGHT, IDLE_HEIGHT};
    private final float[] targetHeight = {IDLE_HEIGHT, IDLE_HEIGHT};
    private float speed = 0f;
    private float prevSpeed = 0f;
    private float stride = 0f;
    private float strain = 0f;
    private float recoverTimer = 0f;
    private int contactObs = -1;
    private String result = null;
    private String banner = "稳住地形坡度！别让棺材里的老兄七倒八歪滚下去！";
    private float bannerTimer = 3.0f;
    private float time = 0f;

    // Ragdoll "七倒八歪" Floppy Corpse + True Rigid-Body Seesaw & Fling-Out Physics!
    private float coffinBounceY = 0f, coffinBounceVy = 0f;
    private float coffinTiltRad = 0f, coffinTiltVel = 0f; // real rotational inertia seesaw!
    private float bodySlide = 0f, bodySlideV = 0f;
    private float bodyHopY = 0f, bodyHopVy = 0f;
    private float headAngle = 0.25f, headAngV = 0f;
    private float armLAngle = -0.6f, armLAngV = 0f;
    private float armRAngle = 0.8f, armRAngV = 0f;
    private float legAngle = 0.35f, legAngV = 0f;
    private float hatOffX = 0f, hatOffY = 0f, hatVx = 0f, hatVy = 0f, hatRot = 0f, hatRotV = 0f;
    private float screenShake = 0f;
    private float lastStepPhase = 0f;

    // Free-flight parabolic fling-out state (when passenger actually gets thrown out of the coffin!)
    private boolean flungOut = false;
    private float flungTimer = 0f;
    private float flungX = 0f, flungY = 0f; // offset in dp relative to crew center
    private float flungVx = 0f, flungVy = 0f;
    private float flungRot = 0f, flungRotV = 0f;

    // Particles
    private static final int MAX_PARTICLES = 70;
    private final float[] pX = new float[MAX_PARTICLES];
    private final float[] pY = new float[MAX_PARTICLES];
    private final float[] pVx = new float[MAX_PARTICLES];
    private final float[] pVy = new float[MAX_PARTICLES];
    private final float[] pLife = new float[MAX_PARTICLES];
    private final int[] pColor = new int[MAX_PARTICLES];
    private final float[] pSize = new float[MAX_PARTICLES];
    private int pHead = 0;
    private final Random rng = new Random();

    // Native Controls
    private final RectF drivePadRect = new RectF();
    private final RectF heightLeverRect = new RectF();
    private final RectF replayBtnRect = new RectF();
    private int drivePointerId = -1;
    private int heightPointerId = -1;
    private long lastNetSendMs = 0L;

    // Paints
    private final Paint solidPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path terrainPath = new Path();
    private LinearGradient skyGrad;

    public CarryGameView(Context context, Haptics haptics, SoundEngine sound, NetworkClient network, HostCallback host) {
        super(context, haptics, sound, host);
        this.network = network;
        this.online = network != null && network.isOnline();
        this.mySeat = (online && network.getTicket() != null) ? network.getTicket().seat : 0;

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);

        textPaint.setColor(Color.WHITE);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.CENTER);

        loadLevel(0, false);
    }

    private void loadLevel(int idx, boolean keepCheckpoint) {
        levelIdx = idx % LEVELS.length;
        Level lv = LEVELS[levelIdx];
        checkpoint = keepCheckpoint ? checkpoint : 0f;
        distance = checkpoint;
        nextObs = 0;
        for (Obstacle o : lv.obstacles) {
            o.cleared = o.at < checkpoint;
            o.hitShake = 0f;
            if (o.cleared) nextObs++;
        }
        hearts = 3;
        throttle[0] = throttle[1] = 0f;
        lift[0] = lift[1] = IDLE_HEIGHT;
        targetHeight[0] = targetHeight[1] = IDLE_HEIGHT;
        speed = 0f; prevSpeed = 0f; stride = 0f; strain = 0f;
        recoverTimer = 0f; contactObs = -1; result = null;
        resetRagdollPose();
        banner = "第 " + (levelIdx + 1) + " 关 · " + lv.name + "（保持水平，别把老兄颠飞！）";
        bannerTimer = 2.6f;
    }

    private void resetRagdollPose() {
        coffinTiltRad = 0f; coffinTiltVel = 0f;
        bodySlide = 0f; bodySlideV = 0f;
        bodyHopY = 0f; bodyHopVy = 0f;
        headAngle = 0.25f; headAngV = 0f;
        armLAngle = -0.55f; armLAngV = 0f;
        armRAngle = 0.75f; armRAngV = 0f;
        legAngle = 0.35f; legAngV = 0f;
        hatOffX = 0f; hatOffY = 0f; hatVx = 0f; hatVy = 0f; hatRot = 0f; hatRotV = 0f;
        flungOut = false;
        flungTimer = 0f;
    }

    private void launchRagdollOut(float dirX, float upImpulse) {
        if (flungOut) return;
        flungOut = true;
        flungTimer = 1.25f;
        flungX = bodySlide * 36f;
        flungY = -48f - bodyHopY * 0.25f;
        flungVx = dirX * (160f + Math.abs(speed) * 32f) + bodySlideV * 75f;
        flungVy = -upImpulse;
        flungRot = (float) Math.toDegrees(coffinTiltRad);
        flungRotV = (dirX >= 0 ? 1f : -1f) * (380f + rng.nextFloat() * 240f);
        hearts--;
        recoverTimer = 1.25f;
        speed = 0f;
        joltRagdoll(1.2f);
        if (hearts <= 0) {
            result = "failed";
            banner = "老兄被彻底甩飞了！点击从路灯处重试";
        } else {
            banner = "糟糕！上下失衡把老兄甩出去了！";
            bannerTimer = 2.0f;
        }
    }

    private float groundAt(float meter) {
        float[][] pts = LEVELS[levelIdx].terrain;
        for (int i = 0; i < pts.length; i++) {
            if (pts[i][0] > meter) {
                if (i == 0) return pts[0][1];
                float x0 = pts[i - 1][0], y0 = pts[i - 1][1];
                float x1 = pts[i][0], y1 = pts[i][1];
                float t = (meter - x0) / (x1 - x0);
                return y0 + (y1 - y0) * t * t * (3f - 2f * t);
            }
        }
        return pts[pts.length - 1][1];
    }

    @Override
    protected void onViewportChanged(int width, int height) {
        skyGrad = new LinearGradient(0, 0, 0, height,
            new int[]{Color.rgb(12, 16, 34), Color.rgb(32, 34, 62), Color.rgb(22, 24, 42)},
            new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP);

        float padW = 154f * dp;
        float padH = 56f * dp;
        drivePadRect.set(18f * dp, height - padH - 18f * dp, 18f * dp + padW, height - 18f * dp);

        float levW = 54f * dp;
        float levH = Math.min(height * 0.58f, 200f * dp);
        heightLeverRect.set(width - levW - 18f * dp, height - levH - 18f * dp, width - 18f * dp, height - 18f * dp);
    }

    @Override
    public void onServerSnapshot(JSONObject snapshot) {
        if (!online) return;
        try {
            JSONObject s = snapshot.optJSONObject("state");
            if (s == null) return;
            levelIdx = s.optInt("level", levelIdx) % LEVELS.length;
            distance = (float) s.optDouble("distance", distance);
            checkpoint = (float) s.optDouble("checkpoint", checkpoint);
            int nh = s.optInt("hearts", hearts);
            if (nh < hearts) joltRagdoll(1.0f);
            hearts = nh;
            speed = (float) s.optDouble("speed", speed);
            stride = (float) s.optDouble("stride", stride);
            strain = (float) s.optDouble("strain", strain);
            JSONArray lf = s.optJSONArray("lift");
            if (lf != null && lf.length() >= 2) {
                lift[0] = (float) lf.optDouble(0, lift[0]);
                lift[1] = (float) lf.optDouble(1, lift[1]);
            }
            result = s.isNull("result") ? null : s.optString("result", null);
        } catch (Throwable ignored) {}
    }

    private void joltRagdoll(float strength) {
        screenShake = Math.max(screenShake, 12f * strength);
        bodyHopVy = Math.max(bodyHopVy, 190f * strength);
        bodySlideV += (rng.nextBoolean() ? 1f : -1f) * 1.4f * strength;
        headAngV += (rng.nextFloat() - 0.5f) * 16f * strength;
        armLAngV -= (5f + rng.nextFloat() * 7f) * strength;
        armRAngV += (5f + rng.nextFloat() * 7f) * strength;
        legAngV += (rng.nextFloat() - 0.5f) * 12f * strength;
        // Hat pops off and spins!
        hatVy = 210f * strength;
        hatVx = (rng.nextFloat() - 0.5f) * 90f * strength;
        hatRotV = (rng.nextBoolean() ? 1f : -1f) * 420f * strength;
        coffinBounceVy = 110f * strength;
        sound.playBump();
        haptics.heavy();
        for (int i = 0; i < 16; i++) {
            spawnParticle(0f, -45f, (rng.nextFloat() - 0.5f) * 230f, -65f - rng.nextFloat() * 140f,
                Color.rgb(255, 198, 118), 4f + rng.nextFloat() * 3.5f);
        }
    }

    @Override
    protected void updateGame(float dt) {
        time += dt;
        if (bannerTimer > 0f) bannerTimer = Math.max(0f, bannerTimer - dt);
        screenShake = Math.max(0f, screenShake - dt * 34f);

        for (int i = 0; i < MAX_PARTICLES; i++) {
            if (pLife[i] <= 0f) continue;
            pLife[i] -= dt * 1.35f;
            pX[i] += pVx[i] * dt;
            pY[i] += pVy[i] * dt;
            pVy[i] += 210f * dt;
        }

        Level lv = LEVELS[levelIdx];
        for (Obstacle o : lv.obstacles) {
            if (o.hitShake > 0f) o.hitShake = Math.max(0f, o.hitShake - dt * 2.5f);
        }

        if (!online && result == null) {
            updateSoloPhysics(dt, lv);
        }

        // Compute real rigid-body seesaw tilt from terrain + bearer heights + asynchronous footstep wobble + passenger weight torque!
        float gRear = groundAt(distance - 1.4f);
        float gFront = groundAt(distance + 1.4f);
        float hRear = gRear + lift[0] * 1.32f;
        float hFront = gFront + lift[1] * 1.32f;
        float basePitch = (float) Math.atan2(hFront - hRear, 2.8f);
        float accel = (speed - prevSpeed) / Math.max(0.001f, dt);
        prevSpeed = speed;

        // Asynchronous rear/front stride seesaw kick ("走着走着上下不平衡") + passenger weight shift torque!
        float strideImbalance = (float) (Math.sin(stride * 4.5f) - Math.sin(stride * 4.5f + 1.15f))
            * Math.min(1f, Math.abs(speed) / 3.0f) * 0.14f;
        float weightTorque = flungOut ? 0f : (bodySlide * 0.24f);
        float targetTilt = basePitch + strideImbalance - weightTorque;
        coffinTiltVel += ((targetTilt - coffinTiltRad) * 34f - coffinTiltVel * 4.4f - accel * 0.045f) * dt;
        coffinTiltRad = clamp(coffinTiltRad + coffinTiltVel * dt, -0.78f, 0.78f);

        // 1. Elastic spring-suspended coffin bounce
        float targetBounce = (float) Math.sin(stride * 4.5f) * (Math.min(1f, Math.abs(speed) / 2.8f) * 14f)
            + (float) Math.sin(time * 2.6f) * 2.2f;
        coffinBounceVy += ((targetBounce - coffinBounceY) * 58f - coffinBounceVy * 7.2f) * dt;
        coffinBounceY += coffinBounceVy * dt;

        // Handle Free-Flight Parabolic Fling-Out Physics!
        if (flungOut) {
            flungTimer -= dt;
            flungVy += 740f * dt; // gravity
            flungX += flungVx * dt;
            flungY += flungVy * dt;
            flungRot += flungRotV * dt;
            // Bounce off the ground!
            if (flungY > -8f) {
                flungY = -8f;
                if (Math.abs(flungVy) > 90f) {
                    flungVy = -flungVy * 0.42f;
                    flungVx *= 0.68f;
                    flungRotV *= 0.65f;
                    sound.playBump();
                    haptics.hit(0.6f);
                    for (int k = 0; k < 8; k++) {
                        spawnParticle(flungX, 0f, (rng.nextFloat() - 0.5f) * 140f, -50f - rng.nextFloat() * 80f,
                            Color.rgb(210, 198, 175), 4f);
                    }
                } else {
                    flungVy = 0f;
                    flungVx *= 0.85f;
                    flungRotV *= 0.8f;
                }
            }
            if (flungTimer <= 0f && result == null) {
                resetRagdollPose();
            }
            return;
        }

        // 2. Ragdoll Corpse sliding, bouncing & centrifugal fling inertia!
        float gravitySlide = -(float) Math.sin(coffinTiltRad) * 8.2f - accel * 0.22f - coffinTiltVel * 0.35f;
        float lipRestore = (Math.abs(coffinTiltRad) > 0.24f) ? (-bodySlide * 0.9f) : (-bodySlide * 3.1f);
        bodySlideV += (gravitySlide + lipRestore - bodySlideV * 2.1f) * dt;
        bodySlide += bodySlideV * dt;

        // Sudden heavy acceleration/braking or steep seesaw whips the passenger upward!
        if (Math.abs(accel) > 9.5f || Math.abs(coffinTiltVel) > 1.8f) {
            bodyHopVy = Math.max(bodyHopVy, 120f + Math.abs(coffinTiltVel) * 55f);
        }

        // Actually FLING the passenger out of the coffin in a parabolic arc if imbalance/jerk exceeds limit!
        if (!online && result == null && recoverTimer <= 0f && Math.abs(bodySlide) > 0.94f) {
            launchRagdollOut(Math.signum(bodySlide), 240f + Math.abs(bodySlideV) * 40f);
            return;
        }
        bodySlide = clamp(bodySlide, -0.94f, 0.94f);

        // Ragdoll vertical hop
        if (bodyHopY > 0f || bodyHopVy > 0f) {
            bodyHopVy -= 720f * dt;
            bodyHopY += bodyHopVy * dt;
            if (bodyHopY <= 0f) {
                bodyHopY = 0f;
                if (Math.abs(bodyHopVy) > 90f) {
                    bodyHopVy = -bodyHopVy * 0.34f;
                    sound.playFootstep();
                } else {
                    bodyHopVy = 0f;
                }
            }
        }

        // Floppy Head, Flailing Arms & Crooked Dangling Leg angular spring physics
        float targetHead = 0.25f - coffinTiltRad * 1.9f - accel * 0.09f + (float) Math.sin(stride * 4.5f) * 0.22f;
        headAngV += ((targetHead - headAngle) * 26f - headAngV * 3.4f) * dt;
        headAngle = clamp(headAngle + headAngV * dt, -1.15f, 1.2f);

        float targetArmL = -0.55f - coffinTiltRad * 2.2f - bodySlide * 0.95f + (float) Math.cos(stride * 4.5f) * 0.32f;
        armLAngV += ((targetArmL - armLAngle) * 20f - armLAngV * 2.6f) * dt;
        armLAngle = clamp(armLAngle + armLAngV * dt, -1.95f, 1.45f);

        float targetArmR = 0.72f - coffinTiltRad * 2.0f + bodySlide * 0.9f + (float) Math.sin(stride * 4.5f + 1.1f) * 0.35f;
        armRAngV += ((targetArmR - armRAngle) * 19f - armRAngV * 2.5f) * dt;
        armRAngle = clamp(armRAngle + armRAngV * dt, -1.45f, 2.0f);

        float targetLeg = 0.38f + coffinTiltRad * 1.8f + bodySlide * 1.0f;
        legAngV += ((targetLeg - legAngle) * 24f - legAngV * 3.1f) * dt;
        legAngle = clamp(legAngle + legAngV * dt, -0.95f, 1.45f);

        // Loose Hat bounce physics
        if (hatOffY > 0f || hatVy != 0f || Math.abs(hatOffX) > 0.5f) {
            hatVy -= 680f * dt;
            hatOffY += hatVy * dt;
            hatOffX += hatVx * dt;
            hatRot += hatRotV * dt;
            if (hatOffY <= 0f) {
                hatOffY = 0f;
                hatVy = Math.abs(hatVy) > 70f ? -hatVy * 0.35f : 0f;
                hatVx *= 0.65f;
                hatRotV *= 0.55f;
                hatOffX *= 0.82f;
                hatRot *= 0.82f;
            }
        }

        // Footsteps & dust
        if (Math.abs(speed) > 0.35f) {
            float stepPhase = (float) Math.floor(stride * 1.5f);
            if (stepPhase != lastStepPhase) {
                lastStepPhase = stepPhase;
                sound.playFootstep();
                spawnParticle(-52f, 4f, -speed * 18f, -26f - rng.nextFloat() * 32f, Color.argb(150, 195, 185, 165), 3.6f);
                spawnParticle(52f, 4f, -speed * 18f, -26f - rng.nextFloat() * 32f, Color.argb(150, 195, 185, 165), 3.6f);
            }
        }
    }

    private void updateSoloPhysics(float dt, Level lv) {
        Obstacle upcoming = (nextObs < lv.obstacles.length) ? lv.obstacles[nextObs] : null;
        // AI front bearer adapts height to terrain slope + upcoming obstacle
        float slopeAhead = groundAt(distance + 1.4f) - groundAt(distance - 1.4f);
        if (upcoming != null && upcoming.at - distance < 5.2f && upcoming.at - distance > -1.4f) {
            targetHeight[1] = upcoming.liftFront == 1 ? 0.86f : 0.14f;
            float maxPace = upcoming.maxSpeed < TOP_SPEED ? 0.44f : 1f;
            throttle[1] = clamp(throttle[0], -1f, maxPace);
        } else {
            // Auto-counter slope so player can focus on balancing rear pole!
            targetHeight[1] = clamp(IDLE_HEIGHT - slopeAhead * 0.32f, 0.14f, 0.86f);
            throttle[1] = throttle[0];
        }

        for (int i = 0; i < 2; i++) {
            lift[i] = approach(lift[i], targetHeight[i], dt * 4.0f);
        }

        float rear = throttle[0], front = throttle[1];
        float pace = (Math.signum(rear) == Math.signum(front))
            ? Math.signum(rear) * Math.min(Math.abs(rear), Math.abs(front)) : 0f;
        // Uphill slows you down slightly, downhill speeds you up (real terrain feel!)
        float slopeEffect = -slopeAhead * 0.35f;
        float desired = pace * (pace < 0f ? 2.8f : TOP_SPEED) + (Math.abs(pace) > 0.05f ? slopeEffect : 0f);
        strain = approach(strain, Math.min(1f, Math.abs(rear - front) + Math.max(0f, slopeAhead * 0.45f)), dt * 3.8f);

        if (recoverTimer > 0f) {
            recoverTimer = Math.max(0f, recoverTimer - dt);
            return;
        }

        boolean accel = (Math.signum(desired) == Math.signum(speed) && Math.abs(desired) > Math.abs(speed)) || speed == 0f;
        speed = approach(speed, desired, dt * (accel ? 9.5f : 17f));
        float nextDist = clamp(distance + speed * dt, 0f, lv.length);

        // Real physical obstacle blocking & collision!
        if (upcoming != null) {
            float entrance = upcoming.at - 0.72f;
            if (nextDist < entrance - 0.45f) contactObs = -1;
            if (speed > 0f && nextDist >= entrance) {
                boolean safeSpd = Math.abs(speed) <= upcoming.maxSpeed + 0.15f;
                boolean rearOk = upcoming.liftRear == 1 ? lift[0] >= 0.62f : lift[0] <= 0.38f;
                boolean frontOk = upcoming.liftFront == 1 ? lift[1] >= 0.62f : lift[1] <= 0.38f;
                if (!safeSpd || !rearOk || !frontOk) {
                    upcoming.hitShake = 1f;
                    if (contactObs != nextObs) {
                        contactObs = nextObs;
                        if (speed > 1.55f) {
                            hearts--;
                            recoverTimer = 0.6f;
                            joltRagdoll(1.0f);
                            if (hearts <= 0) {
                                result = "failed";
                                banner = "三盏灯熄灭！点击从路灯重试";
                            } else {
                                banner = "哐当！撞上" + upcoming.name + "，把老兄颠飞了！";
                                bannerTimer = 2.0f;
                            }
                        } else {
                            haptics.error();
                            joltRagdoll(0.35f);
                            banner = !safeSpd ? "碎石陡坡慢点推！" : (upcoming.liftRear == 1 ? "把后杠抬高跨过！" : "把后杠压低钻过去！");
                            bannerTimer = 1.8f;
                        }
                    }
                    speed = -0.75f; // Physical bounce-back recoil off the obstacle!
                    nextDist = Math.max(0f, entrance - 0.12f);
                } else {
                    if (Math.abs(nextDist - upcoming.at) < 0.85f) {
                        upcoming.hitShake = Math.max(upcoming.hitShake, 0.45f);
                        if ("steps".equals(upcoming.type) && bodyHopY <= 0.1f && rng.nextFloat() < 0.22f) {
                            bodyHopVy = 85f;
                        }
                    }
                    if (nextDist >= upcoming.at + 1.35f) {
                        upcoming.cleared = true;
                        nextObs++;
                        contactObs = -1;
                        bodyHopVy = 110f;
                        sound.playChime();
                        haptics.hit(0.45f);
                        banner = "漂亮！稳稳越过 " + upcoming.name;
                        bannerTimer = 1.5f;
                    }
                }
            }
        }

        float moved = nextDist - distance;
        distance = nextDist;
        stride += moved;

        if (checkpoint < lv.checkpoint && distance >= lv.checkpoint) {
            checkpoint = lv.checkpoint;
            sound.playChime();
            haptics.goal();
            banner = "中途路灯已点亮！";
            bannerTimer = 2.0f;
        }
        if (distance >= lv.length) {
            speed = 0f;
            result = "team";
            sound.playGoal();
            haptics.goal();
            banner = "老兄完好送达！点击进入下一关";
        }
    }

    private void spawnParticle(float relX, float relY, float vx, float vy, int color, float size) {
        int i = pHead;
        pHead = (pHead + 1) % MAX_PARTICLES;
        pX[i] = relX; pY[i] = relY; pVx[i] = vx; pVy[i] = vy;
        pLife[i] = 1f; pColor[i] = color; pSize[i] = size;
    }

    @Override
    protected void renderGame(Canvas c, int width, int height) {
        if (skyGrad != null) {
            solidPaint.setShader(skyGrad);
            c.drawRect(0, 0, width, height, solidPaint);
            solidPaint.setShader(null);
        }

        // Moon
        solidPaint.setColor(Color.argb(215, 252, 240, 200));
        c.drawCircle(width * 0.82f, height * 0.20f, 24f * dp, solidPaint);
        solidPaint.setColor(Color.argb(38, 252, 240, 200));
        c.drawCircle(width * 0.82f, height * 0.20f, 42f * dp, solidPaint);

        c.save();
        if (screenShake > 0.2f) {
            c.translate((rng.nextFloat() * 2f - 1f) * screenShake * dp * 0.42f,
                (rng.nextFloat() * 2f - 1f) * screenShake * dp * 0.42f);
        }

        float meterPx = 44f * dp;
        float camX = distance;
        float camY = groundAt(distance) * meterPx * 0.55f; // Smooth vertical camera follow on hills!
        float baseGroundY = height * 0.74f + camY;
        float centerX = width * 0.46f;
        Level lv = LEVELS[levelIdx];

        // Draw Rich Layered Terrain Polygon
        terrainPath.reset();
        terrainPath.moveTo(0, height);
        for (int sx = 0; sx <= width + 14; sx += (int) (12 * dp)) {
            float m = camX + (sx - centerX) / meterPx;
            float gy = baseGroundY - groundAt(clamp(m, 0f, lv.length)) * meterPx;
            terrainPath.lineTo(sx, gy);
        }
        terrainPath.lineTo(width, height);
        terrainPath.close();
        solidPaint.setColor(Color.rgb(30, 38, 56));
        c.drawPath(terrainPath, solidPaint);

        // Rocky top crust & grass/stone markers
        strokePaint.setStrokeWidth(4.5f * dp);
        strokePaint.setColor(Color.rgb(96, 122, 156));
        float prevX = 0, prevY = baseGroundY - groundAt(clamp(camX - centerX / meterPx, 0f, lv.length)) * meterPx;
        for (int sx = (int) (12 * dp); sx <= width + 14; sx += (int) (12 * dp)) {
            float m = camX + (sx - centerX) / meterPx;
            float gy = baseGroundY - groundAt(clamp(m, 0f, lv.length)) * meterPx;
            c.drawLine(prevX, prevY, sx, gy, strokePaint);
            prevX = sx; prevY = gy;
        }

        // Checkpoint & Goal
        drawCheckpointLantern(c, centerX + (lv.checkpoint - camX) * meterPx,
            baseGroundY - groundAt(lv.checkpoint) * meterPx, checkpoint >= lv.checkpoint);
        drawGoalGate(c, centerX + (lv.length - camX) * meterPx,
            baseGroundY - groundAt(lv.length) * meterPx);

        // Physical Obstacles
        for (int i = 0; i < lv.obstacles.length; i++) {
            Obstacle o = lv.obstacles[i];
            float ox = centerX + (o.at - camX) * meterPx;
            float oy = baseGroundY - groundAt(o.at) * meterPx;
            drawPhysicalObstacle(c, o, ox, oy, i == nextObs);
        }

        // Bearers & Open Coffin with Floppy Ragdoll Corpse!
        float rearX = centerX - 1.4f * meterPx;
        float frontX = centerX + 1.4f * meterPx;
        float rearGy = baseGroundY - groundAt(distance - 1.4f) * meterPx;
        float frontGy = baseGroundY - groundAt(distance + 1.4f) * meterPx;

        float rearHandY = rearGy - (22f + lift[0] * 50f) * dp + coffinBounceY * 0.35f;
        float frontHandY = frontGy - (22f + lift[1] * 50f) * dp + coffinBounceY * 0.35f;

        drawBearer(c, rearX, rearGy, lift[0], stride, Color.rgb(92, 206, 255), "P1", recoverTimer > 0f);
        drawBearer(c, frontX, frontGy, lift[1], stride + 0.65f, Color.rgb(255, 148, 186), online ? "P2" : "AI", recoverTimer > 0f);
        drawOpenCoffinWithRagdoll(c, rearX, rearHandY, frontX, frontHandY);

        // If the passenger was FLUNG OUT, draw him flying & bouncing through the air in world space!
        float crewCy = (rearGy + frontGy) * 0.5f;
        if (flungOut) {
            c.save();
            c.translate(centerX + flungX * dp, crewCy + flungY * dp);
            c.rotate(flungRot);
            drawRagdollFigure(c);
            c.restore();
        }

        // Particles
        for (int i = 0; i < MAX_PARTICLES; i++) {
            if (pLife[i] <= 0f) continue;
            solidPaint.setColor(Color.argb((int) (Math.min(1f, pLife[i]) * 235),
                Color.red(pColor[i]), Color.green(pColor[i]), Color.blue(pColor[i])));
            c.drawCircle(centerX + pX[i] * dp * 0.5f, crewCy + pY[i] * dp * 0.5f, pSize[i] * dp * pLife[i], solidPaint);
        }
        c.restore();

        // Controls & HUD
        drawDrivePad(c);
        drawHeightLever(c, nextObs < lv.obstacles.length ? lv.obstacles[nextObs] : null);
        drawBackButton(c, 14f * dp, 10f * dp);
        drawTopHud(c, width, lv);

        if (bannerTimer > 0f && !banner.isEmpty()) {
            textPaint.setTextSize(13.5f * dp);
            textPaint.setColor(Color.rgb(255, 240, 195));
            c.drawText(banner, width * 0.5f, 64f * dp, textPaint);
        }

        if (result != null) {
            solidPaint.setColor(Color.argb(175, 10, 14, 26));
            c.drawRect(0, 0, width, height, solidPaint);
            boolean win = "team".equals(result);
            textPaint.setTextSize(28f * dp);
            textPaint.setColor(win ? Color.rgb(160, 255, 185) : Color.rgb(255, 140, 130));
            c.drawText(win ? "老兄完好送达！" : "灯火熄灭，再来一次", width * 0.5f, height * 0.42f, textPaint);

            replayBtnRect.set(width * 0.5f - 90f * dp, height * 0.52f, width * 0.5f + 90f * dp, height * 0.52f + 44f * dp);
            solidPaint.setColor(Color.rgb(207, 247, 148));
            c.drawRoundRect(replayBtnRect, 22f * dp, 22f * dp, solidPaint);
            textPaint.setTextSize(16f * dp);
            textPaint.setColor(Color.rgb(14, 20, 30));
            c.drawText(win ? "下一关" : "路灯处重试", replayBtnRect.centerX(), replayBtnRect.centerY() + 6f * dp, textPaint);
        }
    }

    private void drawOpenCoffinWithRagdoll(Canvas c, float x1, float y1, float x2, float y2) {
        float cx = (x1 + x2) * 0.5f;
        float cy = (y1 + y2) * 0.5f + coffinBounceY * dp * 0.45f;
        float angleDeg = (float) Math.toDegrees(-coffinTiltRad);

        c.save();
        c.translate(cx, cy);
        c.rotate(angleDeg);

        float poleHalf = (x2 - x1) * 0.58f;
        float cw = 88f * dp;

        // Carrying Pole
        strokePaint.setStrokeWidth(6f * dp);
        strokePaint.setColor(Color.rgb(176, 134, 86));
        c.drawLine(-poleHalf, 4f * dp, poleHalf, 4f * dp, strokePaint);

        // Open Coffin Back Wall
        solidPaint.setColor(Color.rgb(66, 26, 36));
        c.drawRoundRect(-cw * 0.5f, -15f * dp, cw * 0.5f, 3f * dp, 5f * dp, 5f * dp, solidPaint);

        // Draw Ragdoll inside coffin if not currently flung through the air!
        if (!flungOut) {
            float bx = bodySlide * (cw * 0.34f);
            float by = -10f * dp - bodyHopY * dp * 0.25f;
            c.save();
            c.translate(bx, by);
            c.rotate(bodySlide * 24f);
            drawRagdollFigure(c);
            c.restore();
        }

        // Open Coffin Front Lip (frames the ragdoll sitting inside!)
        solidPaint.setColor(Color.rgb(104, 42, 54));
        c.drawRoundRect(-cw * 0.5f, -7f * dp, cw * 0.5f, 4f * dp, 5f * dp, 5f * dp, solidPaint);
        strokePaint.setStrokeWidth(2f * dp);
        strokePaint.setColor(Color.rgb(238, 196, 102));
        c.drawRoundRect(-cw * 0.5f, -7f * dp, cw * 0.5f, 4f * dp, 5f * dp, 5f * dp, strokePaint);

        // Danger tilt warning when ragdoll is about to be flung out!
        if (!flungOut && Math.abs(bodySlide) > 0.60f) {
            textPaint.setTextSize(14f * dp);
            textPaint.setColor(Color.rgb(255, 95, 90));
            c.drawText("⚠ 要甩出去了！快扶平！", 0, -46f * dp, textPaint);
        }

        // Spirit-Level Gauge
        float gaugeY = -36f * dp;
        solidPaint.setColor(Color.argb(150, 14, 20, 34));
        c.drawRoundRect(-24f * dp, gaugeY - 3.5f * dp, 24f * dp, gaugeY + 3.5f * dp, 4f * dp, 4f * dp, solidPaint);
        float bubbleX = clamp(angleDeg / 24f, -1f, 1f) * 18f * dp;
        solidPaint.setColor(Math.abs(angleDeg) < 9f ? Color.rgb(110, 255, 170) : Color.rgb(255, 150, 85));
        c.drawCircle(bubbleX, gaugeY, 3.2f * dp, solidPaint);

        c.restore();
    }

    private void drawRagdollFigure(Canvas c) {
        // 1. Crooked Dangling Legs
        c.save();
        c.translate(16f * dp, -2f * dp);
        c.rotate((float) Math.toDegrees(legAngle));
        strokePaint.setStrokeWidth(6.5f * dp);
        strokePaint.setColor(Color.rgb(44, 52, 78));
        c.drawLine(0, 0, 18f * dp, -6f * dp, strokePaint);
        c.drawLine(18f * dp, -6f * dp, 26f * dp, 10f * dp, strokePaint);
        solidPaint.setColor(Color.rgb(28, 22, 20));
        c.drawCircle(27f * dp, 11f * dp, 4.2f * dp, solidPaint);
        c.restore();

        // 2. Torso
        solidPaint.setColor(Color.rgb(108, 66, 132));
        c.drawRoundRect(-18f * dp, -11f * dp, 18f * dp, 3f * dp, 6f * dp, 6f * dp, solidPaint);
        solidPaint.setColor(Color.rgb(245, 206, 98));
        c.drawCircle(-4f * dp, -5f * dp, 2f * dp, solidPaint);
        c.drawCircle(4f * dp, -5f * dp, 2f * dp, solidPaint);

        // 3. Flailing Left Arm
        c.save();
        c.translate(-8f * dp, -6f * dp);
        c.rotate((float) Math.toDegrees(armLAngle));
        strokePaint.setStrokeWidth(5f * dp);
        strokePaint.setColor(Color.rgb(124, 78, 148));
        c.drawLine(0, 0, -4f * dp, -17f * dp, strokePaint);
        solidPaint.setColor(Color.rgb(246, 226, 206));
        c.drawCircle(-4f * dp, -19f * dp, 3.6f * dp, solidPaint);
        c.restore();

        // 4. Dangling Right Arm
        c.save();
        c.translate(4f * dp, -2f * dp);
        c.rotate((float) Math.toDegrees(armRAngle));
        strokePaint.setStrokeWidth(5f * dp);
        strokePaint.setColor(Color.rgb(124, 78, 148));
        c.drawLine(0, 0, 5f * dp, 16f * dp, strokePaint);
        solidPaint.setColor(Color.rgb(246, 226, 206));
        c.drawCircle(5f * dp, 18f * dp, 3.6f * dp, solidPaint);
        c.restore();

        // 5. Floppy Bobbing Head + Loose Top Hat
        c.save();
        c.translate(-22f * dp, -6f * dp);
        c.rotate((float) Math.toDegrees(headAngle));
        solidPaint.setColor(Color.rgb(248, 224, 202));
        c.drawCircle(0, -6f * dp, 9.5f * dp, solidPaint);
        strokePaint.setStrokeWidth(1.6f * dp);
        strokePaint.setColor(Color.rgb(28, 30, 42));
        c.drawLine(-4f * dp, -9f * dp, -1f * dp, -6f * dp, strokePaint);
        c.drawLine(-1f * dp, -9f * dp, -4f * dp, -6f * dp, strokePaint);
        c.drawLine(2f * dp, -9f * dp, 5f * dp, -6f * dp, strokePaint);
        c.drawLine(5f * dp, -9f * dp, 2f * dp, -6f * dp, strokePaint);
        c.save();
        c.translate(-5f * dp + hatOffX * dp * 0.25f, -15f * dp - hatOffY * dp * 0.25f);
        c.rotate(-22f + hatRot);
        solidPaint.setColor(Color.rgb(26, 28, 38));
        c.drawRect(-7f * dp, -11f * dp, 7f * dp, 0f, solidPaint);
        c.drawRect(-10f * dp, -2f * dp, 10f * dp, 1.5f * dp, solidPaint);
        solidPaint.setColor(Color.rgb(235, 76, 92));
        c.drawRect(-7f * dp, -4f * dp, 7f * dp, -1.5f * dp, solidPaint);
        c.restore();
        c.restore();
    }

    private void drawBearer(Canvas c, float x, float gy, float h, float phase, int accent, String label, boolean dizzy) {
        float crouch = 1f - h;
        float hipY = gy - (21f + h * 18f) * dp;
        float shoulderY = hipY - (18f + h * 8f) * dp;
        float leanX = speed * 2.4f * dp;
        float headY = shoulderY - 12f * dp + (float) Math.sin(phase * 4.2f) * 2.5f * dp;

        float swing = (float) Math.sin(phase * 4.2f) * Math.min(1f, Math.abs(speed) / 2.2f) * 14f * dp;
        float kneeBend = crouch * 12f * dp;
        strokePaint.setStrokeWidth(5.5f * dp);
        strokePaint.setColor(Color.rgb(36, 44, 70));
        c.drawLine(x, hipY, x - swing * 0.5f + kneeBend, (hipY + gy) * 0.5f, strokePaint);
        c.drawLine(x - swing * 0.5f + kneeBend, (hipY + gy) * 0.5f, x - swing, gy, strokePaint);
        strokePaint.setColor(Color.rgb(54, 66, 98));
        c.drawLine(x, hipY, x + swing * 0.5f + kneeBend, (hipY + gy) * 0.5f, strokePaint);
        c.drawLine(x + swing * 0.5f + kneeBend, (hipY + gy) * 0.5f, x + swing, gy, strokePaint);

        strokePaint.setStrokeWidth(8.5f * dp);
        strokePaint.setColor(accent);
        c.drawLine(x, hipY, x + leanX, shoulderY, strokePaint);

        solidPaint.setColor(Color.rgb(252, 224, 198));
        c.drawCircle(x + leanX, headY, 9.5f * dp, solidPaint);
        solidPaint.setColor(Color.rgb(30, 36, 56));
        c.drawArc(x + leanX - 10.5f * dp, headY - 12f * dp, x + leanX + 10.5f * dp, headY + 2f * dp, 180, 180, true, solidPaint);
        solidPaint.setColor(Color.rgb(22, 26, 38));
        c.drawCircle(x + leanX + 4f * dp, headY - 1f * dp, 1.8f * dp, solidPaint);

        if (dizzy) {
            solidPaint.setColor(Color.rgb(255, 230, 90));
            float a = time * 8f;
            c.drawCircle(x + leanX + (float) Math.cos(a) * 12f * dp, headY - 14f * dp, 2.5f * dp, solidPaint);
            c.drawCircle(x + leanX - (float) Math.cos(a) * 12f * dp, headY - 14f * dp, 2.5f * dp, solidPaint);
        } else if (strain > 0.35f) {
            solidPaint.setColor(Color.rgb(120, 220, 255));
            c.drawCircle(x + leanX - 8f * dp, headY - 4f * dp + (time * 18f % 8f) * dp, 2.2f * dp, solidPaint);
        }

        strokePaint.setStrokeWidth(4.5f * dp);
        strokePaint.setColor(Color.rgb(248, 218, 192));
        float handY = gy - (22f + h * 50f) * dp;
        c.drawLine(x + leanX, shoulderY + 3f * dp, x + leanX * 0.5f, handY, strokePaint);

        textPaint.setTextSize(10f * dp);
        textPaint.setColor(accent);
        c.drawText(label, x, gy + 14f * dp, textPaint);
    }

    private void drawPhysicalObstacle(Canvas c, Obstacle o, float x, float gy, boolean active) {
        float shakeX = o.hitShake > 0f ? (float) Math.sin(time * 48f) * o.hitShake * 5f * dp : 0f;
        if ("beam".equals(o.type) || "chandelier".equals(o.type)) {
            float bottomY = gy - 54f * dp;
            solidPaint.setColor("beam".equals(o.type) ? Color.rgb(92, 62, 44) : Color.rgb(74, 82, 110));
            c.drawRoundRect(x - 22f * dp + shakeX, gy - 155f * dp, x + 22f * dp + shakeX, bottomY, 6f * dp, 6f * dp, solidPaint);
            strokePaint.setStrokeWidth(2.2f * dp);
            strokePaint.setColor(active ? Color.rgb(255, 206, 102) : Color.rgb(120, 134, 165));
            c.drawRoundRect(x - 22f * dp + shakeX, gy - 155f * dp, x + 22f * dp + shakeX, bottomY, 6f * dp, 6f * dp, strokePaint);
            // Swaying chains/lanterns hanging underneath
            float swayDeg = (float) Math.sin(time * 7f) * (4f + o.hitShake * 28f);
            for (int k = -1; k <= 1; k++) {
                c.save();
                c.translate(x + k * 12f * dp + shakeX, bottomY);
                c.rotate(swayDeg);
                strokePaint.setStrokeWidth(2.2f * dp);
                strokePaint.setColor(Color.rgb(235, 192, 92));
                c.drawLine(0, 0, 0, 14f * dp, strokePaint);
                solidPaint.setColor(Color.rgb(255, 224, 120));
                c.drawCircle(0, 15f * dp, 3.2f * dp, solidPaint);
                c.restore();
            }
        } else {
            // Solid rock boulder / cobblestone ledge
            solidPaint.setColor("boulder".equals(o.type) ? Color.rgb(98, 108, 128) : Color.rgb(124, 108, 94));
            c.drawRoundRect(x - 22f * dp + shakeX, gy - 30f * dp, x + 22f * dp + shakeX, gy + 5f * dp, 10f * dp, 10f * dp, solidPaint);
            solidPaint.setColor(Color.rgb(88, 174, 118));
            c.drawRoundRect(x - 18f * dp + shakeX, gy - 32f * dp, x + 18f * dp + shakeX, gy - 22f * dp, 5f * dp, 5f * dp, solidPaint);
        }

        if (active && !o.cleared) {
            String cue = ("beam".equals(o.type) || "chandelier".equals(o.type)) ? "↓ 压低钻过"
                : ("steps".equals(o.type) ? "慢推调平" : "↑ 抬高跨过");
            float badgeY = ("beam".equals(o.type) || "chandelier".equals(o.type)) ? gy - 164f * dp : gy - 44f * dp;
            textPaint.setTextSize(11.5f * dp);
            textPaint.setColor(Color.rgb(255, 224, 120));
            c.drawText(o.name + " · " + cue, x, badgeY, textPaint);
        }
    }

    private void drawCheckpointLantern(Canvas c, float x, float gy, boolean lit) {
        strokePaint.setStrokeWidth(3.5f * dp);
        strokePaint.setColor(Color.rgb(112, 96, 82));
        c.drawLine(x, gy, x, gy - 62f * dp, strokePaint);
        c.drawLine(x, gy - 62f * dp, x + 14f * dp, gy - 62f * dp, strokePaint);
        if (lit) {
            solidPaint.setColor(Color.argb(70, 255, 210, 105));
            c.drawCircle(x + 14f * dp, gy - 50f * dp, 24f * dp, solidPaint);
        }
        solidPaint.setColor(lit ? Color.rgb(255, 220, 120) : Color.rgb(75, 84, 105));
        c.drawRoundRect(x + 8f * dp, gy - 58f * dp, x + 20f * dp, gy - 42f * dp, 5f * dp, 5f * dp, solidPaint);
    }

    private void drawGoalGate(Canvas c, float x, float gy) {
        solidPaint.setColor(Color.rgb(116, 74, 58));
        c.drawRect(x - 6f * dp, gy - 96f * dp, x + 6f * dp, gy, solidPaint);
        solidPaint.setColor(Color.rgb(245, 200, 95));
        c.drawCircle(x, gy - 82f * dp, 12f * dp, solidPaint);
        textPaint.setTextSize(11f * dp);
        textPaint.setColor(Color.rgb(255, 224, 130));
        c.drawText("终点钟台", x, gy - 102f * dp, textPaint);
    }

    private void drawDrivePad(Canvas c) {
        solidPaint.setColor(Color.argb(190, 16, 23, 38));
        c.drawRoundRect(drivePadRect, 28f * dp, 28f * dp, solidPaint);
        strokePaint.setStrokeWidth(1.5f * dp);
        strokePaint.setColor(Color.argb(135, 135, 195, 255));
        c.drawRoundRect(drivePadRect, 28f * dp, 28f * dp, strokePaint);
        float thumbX = drivePadRect.centerX() + throttle[mySeat] * (drivePadRect.width() * 0.36f);
        solidPaint.setColor(Color.rgb(92, 206, 255));
        c.drawCircle(thumbX, drivePadRect.centerY(), 20f * dp, solidPaint);
        textPaint.setTextSize(10.5f * dp);
        textPaint.setColor(Color.rgb(185, 210, 240));
        c.drawText("← 倒退   步速推杆   前进 →", drivePadRect.centerX(), drivePadRect.top - 6f * dp, textPaint);
    }

    private void drawHeightLever(Canvas c, Obstacle upcoming) {
        solidPaint.setColor(Color.argb(190, 16, 23, 38));
        c.drawRoundRect(heightLeverRect, 22f * dp, 22f * dp, solidPaint);
        strokePaint.setStrokeWidth(1.5f * dp);
        strokePaint.setColor(Color.argb(135, 184, 166, 255));
        c.drawRoundRect(heightLeverRect, 22f * dp, 22f * dp, strokePaint);
        if (upcoming != null && !upcoming.cleared) {
            int req = (mySeat == 0) ? upcoming.liftRear : upcoming.liftFront;
            solidPaint.setColor(Color.argb(55, 110, 255, 175));
            if (req == 1) {
                c.drawRoundRect(heightLeverRect.left + 4f * dp, heightLeverRect.top + 4f * dp,
                    heightLeverRect.right - 4f * dp, heightLeverRect.top + heightLeverRect.height() * 0.36f, 16f * dp, 16f * dp, solidPaint);
            } else {
                c.drawRoundRect(heightLeverRect.left + 4f * dp, heightLeverRect.bottom - heightLeverRect.height() * 0.36f,
                    heightLeverRect.right - 4f * dp, heightLeverRect.bottom - 4f * dp, 16f * dp, 16f * dp, solidPaint);
            }
        }
        float thumbY = heightLeverRect.bottom - 18f * dp - targetHeight[mySeat] * (heightLeverRect.height() - 36f * dp);
        solidPaint.setColor(Color.rgb(184, 166, 255));
        c.drawCircle(heightLeverRect.centerX(), thumbY, 17f * dp, solidPaint);
        textPaint.setTextSize(10.5f * dp);
        textPaint.setColor(Color.rgb(205, 195, 255));
        c.drawText("杠高", heightLeverRect.centerX(), heightLeverRect.top - 6f * dp, textPaint);
    }

    private void drawTopHud(Canvas c, int width, Level lv) {
        for (int i = 0; i < 3; i++) {
            float hx = width - 98f * dp + i * 26f * dp;
            solidPaint.setColor(i < hearts ? Color.rgb(255, 212, 102) : Color.rgb(55, 65, 85));
            c.drawCircle(hx, 26f * dp, 8.5f * dp, solidPaint);
        }
        float barW = Math.min(width * 0.42f, 260f * dp);
        float left = (width - barW) * 0.5f;
        float top = 21f * dp;
        solidPaint.setColor(Color.argb(165, 24, 32, 52));
        c.drawRoundRect(left, top, left + barW, top + 10f * dp, 5f * dp, 5f * dp, solidPaint);
        solidPaint.setColor(Color.rgb(184, 166, 255));
        c.drawRoundRect(left, top, left + barW * clamp(distance / lv.length, 0f, 1f), top + 10f * dp, 5f * dp, 5f * dp, solidPaint);
        textPaint.setTextSize(11.5f * dp);
        textPaint.setColor(Color.WHITE);
        c.drawText("第 " + (levelIdx + 1) + "/3 关 · " + lv.name, width * 0.5f, 46f * dp, textPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        int idx = e.getActionIndex();
        int pid = e.getPointerId(idx);

        if (action == MotionEvent.ACTION_DOWN) {
            if (hitBackButton(e.getX(), e.getY())) return true;
            if (result != null && replayBtnRect.contains(e.getX(), e.getY())) {
                haptics.tick();
                if (online && network != null) network.sendReplay();
                else {
                    boolean win = "team".equals(result);
                    loadLevel(win ? (levelIdx + 1) % LEVELS.length : levelIdx, !win);
                }
                return true;
            }
        }

        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                float x = e.getX(idx), y = e.getY(idx);
                if (x < getWidth() * 0.55f && drivePointerId == -1) {
                    drivePointerId = pid;
                    updateDriveFromX(x);
                } else if (x >= getWidth() * 0.55f && heightPointerId == -1) {
                    heightPointerId = pid;
                    updateHeightFromY(y);
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                for (int p = 0; p < e.getPointerCount(); p++) {
                    int id = e.getPointerId(p);
                    if (id == drivePointerId) updateDriveFromX(e.getX(p));
                    else if (id == heightPointerId) updateHeightFromY(e.getY(p));
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (pid == drivePointerId) {
                    drivePointerId = -1;
                    throttle[mySeat] = 0f;
                    sendCarryNet("drive", 0f);
                }
                if (pid == heightPointerId) heightPointerId = -1;
                return true;
            }
        }
        return true;
    }

    private void updateDriveFromX(float x) {
        float val = clamp((x - drivePadRect.centerX()) / (drivePadRect.width() * 0.42f), -1f, 1f);
        if (Math.abs(val) < 0.08f) val = 0f;
        throttle[mySeat] = val;
        sendCarryNet("drive", val);
    }

    private void updateHeightFromY(float y) {
        float val = clamp((heightLeverRect.bottom - y) / heightLeverRect.height(), 0f, 1f);
        targetHeight[mySeat] = val;
        sendCarryNet("height", val);
    }

    private void sendCarryNet(String type, float value) {
        if (!online || network == null) return;
        long now = System.currentTimeMillis();
        if (now - lastNetSendMs < 35 && value != 0f) return;
        lastNetSendMs = now;
        try {
            JSONObject ev = new JSONObject();
            ev.put("type", type);
            ev.put("value", value);
            network.sendEvent(ev);
        } catch (Throwable ignored) {}
    }

    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }
    private static float approach(float v, float t, float step) { return v + clamp(t - v, -step, step); }
}
