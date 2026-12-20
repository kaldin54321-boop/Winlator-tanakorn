package com.winlator.inputcontrols;

import android.content.Context;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.view.InputDevice;

import com.winlator.math.Mathf;

public class GamepadVibration {
    private static final int MIN_DURATION_MS = 20;
    private static final int DEFAULT_DURATION_MS = 1000;
    private static final int MAX_DURATION_MS = 60000;
    private static final int RENEW_MARGIN_MS = 500;
    private static final int AMPLITUDE_STEP = 15;
    private final Vibrator[] vibrators = new Vibrator[2];
    private final short[] currentSpeed = new short[2];
    private final boolean[] vibrating = new boolean[2];
    private final long[] effectEndTime = new long[2];

    /** Vibration through the Android device's own vibrator (virtual gamepad). */
    protected GamepadVibration(Context context) {
        resolveVibrators(context, null);
    }

    /** Vibration through the controller's own vibrators, with the device vibrator as fallback. */
    protected GamepadVibration(String id, Context context) {
        resolveVibrators(context, id);
    }

    private void resolveVibrators(Context context, String id) {
        if (id != null) {
            InputDevice device = findDevice(id);

            if (device != null) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        VibratorManager manager = device.getVibratorManager();
                        vibrators[0] = getVibratorAt(0, manager, null);
                        vibrators[1] = getVibratorAt(1, manager, null);
                    }
                    else {
                        Vibrator vibrator = device.getVibrator();
                        vibrators[0] = getVibratorAt(0, null, vibrator);
                        vibrators[1] = getVibratorAt(1, null, vibrator);
                    }
                }
                catch (RuntimeException ignored) {}
            }
        }

        // Devices with a built-in controller (Retroid Pocket, AYN Odin, ...) often expose
        // rumble through the device vibrator even when the gamepad has no vibrator of its
        // own. The same fallback gives feedback for controllers without vibration.
        if (vibrators[0] == null && vibrators[1] == null && context != null) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    VibratorManager manager = (VibratorManager)context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                    vibrators[0] = getVibratorAt(0, manager, null);
                    vibrators[1] = getVibratorAt(1, manager, null);
                }
                else {
                    Vibrator vibrator = (Vibrator)context.getSystemService(Context.VIBRATOR_SERVICE);
                    vibrators[0] = getVibratorAt(0, null, vibrator);
                    vibrators[1] = getVibratorAt(1, null, vibrator);
                }
            }
            catch (RuntimeException ignored) {}
        }
    }

    private static InputDevice findDevice(String id) {
        for (int deviceId : InputDevice.getDeviceIds()) {
            InputDevice device = InputDevice.getDevice(deviceId);
            if (device != null && id.equals(device.getDescriptor())) return device;
        }
        return null;
    }

    private static Vibrator getVibratorAt(int index, VibratorManager manager, Vibrator defaultVibrator) {
        Vibrator result;
        if (manager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            int[] ids = manager.getVibratorIds();
            result = ids.length >= 2 && index < ids.length ? manager.getVibrator(ids[index]) : manager.getDefaultVibrator();
        }
        else result = defaultVibrator;
        return result != null && result.hasVibrator() ? result : null;
    }

    private short parseAmplitude(int motorSpeed) {
        if (motorSpeed <= 0) return 0;
        float ratio = Math.min(motorSpeed, 65535) / 65535.0f;
        int amplitude = (int)Mathf.roundTo(ratio * 255, AMPLITUDE_STEP);
        return (short)Math.max(AMPLITUDE_STEP, Math.min(255, amplitude));
    }

    private int normalizeDuration(int durationMs) {
        if (durationMs <= 0) return DEFAULT_DURATION_MS;
        return Math.max(MIN_DURATION_MS, Math.min(durationMs, MAX_DURATION_MS));
    }

    private void vibrateAt(int index, short newSpeed, int durationMs) {
        Vibrator vibrator = vibrators[index];
        if (vibrator == null) return;

        if (newSpeed <= 0) {
            if (vibrating[index]) {
                try {
                    vibrator.cancel();
                }
                catch (RuntimeException ignored) {}
            }
            vibrating[index] = false;
            currentSpeed[index] = 0;
            effectEndTime[index] = 0;
            return;
        }

        long now = System.currentTimeMillis();
        boolean needsRenew = effectEndTime[index] - now <= RENEW_MARGIN_MS;

        if (newSpeed != currentSpeed[index] || needsRenew) {
            int duration = normalizeDuration(durationMs);
            // Devices without amplitude control ignore the value, but some OEM vibrators
            // throw when it is set; use the default amplitude there instead.
            int amplitude = vibrator.hasAmplitudeControl() ? newSpeed : VibrationEffect.DEFAULT_AMPLITUDE;
            try {
                vibrator.vibrate(VibrationEffect.createOneShot(duration, amplitude));
                vibrating[index] = true;
                effectEndTime[index] = now + duration;
            }
            catch (RuntimeException ignored) {}
        }

        currentSpeed[index] = newSpeed;
    }

    public boolean hasVibrator() {
        return vibrators[0] != null || vibrators[1] != null;
    }

    public synchronized void cancel() {
        for (int i = 0; i < vibrators.length; i++) {
            Vibrator vibrator = vibrators[i];
            if (vibrating[i] && vibrator != null) {
                try {
                    vibrator.cancel();
                }
                catch (RuntimeException ignored) {}
            }
            vibrating[i] = false;
            currentSpeed[i] = 0;
            effectEndTime[i] = 0;
        }
    }

    public synchronized void vibrate(int leftMotorSpeed, int rightMotorSpeed, int durationMs) {
        Vibrator left = vibrators[0];
        Vibrator right = vibrators[1];
        if (left == null && right == null) return;

        short speedX = parseAmplitude(leftMotorSpeed);
        short speedY = parseAmplitude(rightMotorSpeed);

        if (left != null && right != null && left != right) {
            vibrateAt(0, speedX, durationMs);
            vibrateAt(1, speedY, durationMs);
        }
        else {
            // Single-motor controller or device vibrator: fold both motors into it.
            short combinedSpeed = (short)Math.max(speedX, speedY);
            if (left != null) vibrateAt(0, combinedSpeed, durationMs);
            else vibrateAt(1, combinedSpeed, durationMs);
        }
    }
}
