package games.duoarcade;

import android.content.Context;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

public final class Haptics {
    private final Vibrator vibrator;
    private boolean enabled = true;
    private long lastPulseMs = 0;

    public Haptics(Context context) {
        Vibrator v = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager vm = (VibratorManager) context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            if (vm != null) v = vm.getDefaultVibrator();
        } else {
            v = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
        }
        this.vibrator = (v != null && v.hasVibrator()) ? v : null;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public void tick() {
        pulse(10, 55);
    }

    public void hit(float intensity) {
        float clamped = Math.max(0.08f, Math.min(1f, intensity));
        int ms = Math.round(12 + clamped * 26);
        int amp = Math.round(75 + clamped * 180);
        pulse(ms, amp);
    }

    public void heavy() {
        pulse(46, 255);
    }

    public void goal() {
        if (!enabled || vibrator == null) return;
        try {
            long[] timings = {0, 38, 55, 65};
            int[] amps = {0, 210, 0, 255};
            vibrator.vibrate(VibrationEffect.createWaveform(timings, amps, -1));
        } catch (Throwable ignored) {}
    }

    public void error() {
        if (!enabled || vibrator == null) return;
        try {
            long[] timings = {0, 28, 35, 38};
            int[] amps = {0, 180, 0, 220};
            vibrator.vibrate(VibrationEffect.createWaveform(timings, amps, -1));
        } catch (Throwable ignored) {}
    }

    private void pulse(int ms, int amp) {
        if (!enabled || vibrator == null) return;
        long now = System.currentTimeMillis();
        if (now - lastPulseMs < 18) return;
        lastPulseMs = now;
        try {
            vibrator.vibrate(VibrationEffect.createOneShot(ms, Math.max(1, Math.min(255, amp))));
        } catch (Throwable ignored) {}
    }
}
