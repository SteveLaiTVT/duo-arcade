package games.duoarcade;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class SoundEngine {
    private static final int SAMPLE_RATE = 22050;
    private final ExecutorService executor = Executors.newFixedThreadPool(3);
    private boolean muted = false;

    private final short[] hockeyHitSoft;
    private final short[] hockeyHitHard;
    private final short[] wallPing;
    private final short[] goalFanfare;
    private final short[] poolCue;
    private final short[] poolBall;
    private final short[] poolPocket;
    private final short[] beadPop;
    private final short[] beadFill;
    private final short[] footstep;
    private final short[] bumpThud;
    private final short[] templeChime;

    public SoundEngine() {
        hockeyHitSoft = synthImpact(0.065, 520, 160, 0.35, 0.55);
        hockeyHitHard = synthImpact(0.095, 760, 140, 0.55, 0.90);
        wallPing = synthTone(0.055, 920, 680, 0.42);
        goalFanfare = synthChord(new double[]{523.25, 659.25, 783.99, 1046.5}, 0.085, 0.55);
        poolCue = synthImpact(0.070, 340, 110, 0.45, 0.72);
        poolBall = synthImpact(0.048, 2250, 980, 0.22, 0.78);
        poolPocket = synthImpact(0.14, 190, 62, 0.50, 0.65);
        beadPop = synthTone(0.042, 620, 1180, 0.40);
        beadFill = synthChord(new double[]{587.33, 739.99, 880.0}, 0.055, 0.40);
        footstep = synthImpact(0.050, 140, 58, 0.60, 0.30);
        bumpThud = synthImpact(0.18, 175, 48, 0.75, 0.92);
        templeChime = synthBell(0.45, 660.0, 0.55);
    }

    public void setMuted(boolean muted) {
        this.muted = muted;
    }

    public void playHockeyHit(float intensity) {
        play(intensity > 0.55f ? hockeyHitHard : hockeyHitSoft, 0.45f + 0.55f * Math.min(1f, intensity));
    }

    public void playWallBounce(float intensity) {
        play(wallPing, 0.30f + 0.60f * Math.min(1f, intensity));
    }

    public void playGoal() {
        play(goalFanfare, 0.85f);
    }

    public void playPoolCue(float power) {
        play(poolCue, 0.40f + 0.60f * Math.min(1f, power));
    }

    public void playPoolBall(float intensity) {
        play(poolBall, 0.28f + 0.72f * Math.min(1f, intensity));
    }

    public void playPoolPocket() {
        play(poolPocket, 0.85f);
    }

    public void playBeadPop() {
        play(beadPop, 0.65f);
    }

    public void playBeadFill() {
        play(beadFill, 0.65f);
    }

    public void playFootstep() {
        play(footstep, 0.42f);
    }

    public void playBump() {
        play(bumpThud, 0.90f);
    }

    public void playChime() {
        play(templeChime, 0.75f);
    }

    public void release() {
        executor.shutdownNow();
    }

    private void play(final short[] pcm, final float gain) {
        if (muted || pcm == null || pcm.length == 0) return;
        try {
            executor.execute(() -> {
                AudioTrack track = null;
                try {
                    int byteLen = pcm.length * 2;
                    track = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build())
                        .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build())
                        .setBufferSizeInBytes(Math.max(byteLen, 1024))
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .build();
                    track.setVolume(Math.max(0.05f, Math.min(1f, gain)));
                    track.write(pcm, 0, pcm.length);
                    track.play();
                    Thread.sleep((long) (pcm.length * 1000L / SAMPLE_RATE) + 35L);
                } catch (Throwable ignored) {
                } finally {
                    if (track != null) {
                        try { track.stop(); } catch (Throwable ignored) {}
                        try { track.release(); } catch (Throwable ignored) {}
                    }
                }
            });
        } catch (Throwable ignored) {}
    }

    private static short[] synthImpact(double sec, double fStart, double fEnd, double noiseMix, double amp) {
        int n = (int) (SAMPLE_RATE * sec);
        short[] out = new short[n];
        Random rng = new Random(42);
        double phase = 0;
        for (int i = 0; i < n; i++) {
            double t = (double) i / n;
            double freq = fStart + (fEnd - fStart) * Math.sqrt(t);
            phase += 2.0 * Math.PI * freq / SAMPLE_RATE;
            double env = Math.exp(-t * 7.5) * (1.0 - Math.exp(-i * 0.25));
            double tone = Math.sin(phase) * (1.0 - noiseMix);
            double noise = (rng.nextDouble() * 2.0 - 1.0) * noiseMix * Math.exp(-t * 11.0);
            double v = (tone + noise) * env * amp;
            out[i] = (short) Math.max(-32767, Math.min(32767, v * 32767));
        }
        return out;
    }

    private static short[] synthTone(double sec, double fStart, double fEnd, double amp) {
        int n = (int) (SAMPLE_RATE * sec);
        short[] out = new short[n];
        double phase = 0;
        for (int i = 0; i < n; i++) {
            double t = (double) i / n;
            double freq = fStart + (fEnd - fStart) * t;
            phase += 2.0 * Math.PI * freq / SAMPLE_RATE;
            double env = Math.sin(Math.PI * Math.min(1.0, t * 4.0)) * Math.exp(-t * 4.2);
            double v = Math.sin(phase) * env * amp;
            out[i] = (short) Math.max(-32767, Math.min(32767, v * 32767));
        }
        return out;
    }

    private static short[] synthChord(double[] freqs, double stepSec, double amp) {
        int step = (int) (SAMPLE_RATE * stepSec);
        int total = step * freqs.length + (int) (SAMPLE_RATE * 0.14);
        short[] out = new short[total];
        for (int k = 0; k < freqs.length; k++) {
            int offset = k * step;
            int len = Math.min(total - offset, (int) (SAMPLE_RATE * 0.20));
            double f = freqs[k];
            for (int i = 0; i < len; i++) {
                double t = (double) i / len;
                double env = Math.exp(-t * 4.5) * Math.min(1.0, i / 80.0);
                double s = (Math.sin(2.0 * Math.PI * f * i / SAMPLE_RATE) * 0.75
                    + Math.sin(4.0 * Math.PI * f * i / SAMPLE_RATE) * 0.25) * env * amp * 0.65;
                int sum = out[offset + i] + (int) (s * 32767);
                out[offset + i] = (short) Math.max(-32767, Math.min(32767, sum));
            }
        }
        return out;
    }

    private static short[] synthBell(double sec, double f0, double amp) {
        int n = (int) (SAMPLE_RATE * sec);
        short[] out = new short[n];
        for (int i = 0; i < n; i++) {
            double t = (double) i / n;
            double env = Math.exp(-t * 4.8) * Math.min(1.0, i / 45.0);
            double v = (Math.sin(2.0 * Math.PI * f0 * i / SAMPLE_RATE) * 0.65
                + Math.sin(2.0 * Math.PI * f0 * 2.02 * i / SAMPLE_RATE) * 0.25
                + Math.sin(2.0 * Math.PI * f0 * 3.01 * i / SAMPLE_RATE) * 0.10) * env * amp;
            out[i] = (short) Math.max(-32767, Math.min(32767, v * 32767));
        }
        return out;
    }
}
