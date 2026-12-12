package com.winlator.renderer;

import android.os.Build;
import android.util.Log;
import android.view.Surface;
import android.view.SurfaceControl;

import java.nio.ByteBuffer;

/**
 * Direct scanout driver over SurfaceControl / SurfaceFlinger (Android 10+).
 *
 * <p>Owns two sibling SurfaceControls (game + cursor) built as children of the
 * XServerView's SurfaceControl, above the GLSurfaceView content, and forwards
 * per-frame {@link com.winlator.renderer.GPUImage} AHardwareBuffers to them
 * through the native ScanoutContext. With a buffer on the game layer the
 * SurfaceFlinger compositor draws the guest frame directly (HWC overlay when
 * possible), so the GL compositor pass is skipped entirely.
 *
 * <p>Ported from Bannerlator's DirectScanout (winlator_bionic fork); the
 * geometry math stays in {@link GLRenderer} where the view transformation
 * lives, so this class only forwards rects.
 */
public class DirectScanout {
    private static final String TAG = "DirectScanout";

    static {
        System.loadLibrary("winlator");
    }

    private long nativeHandle = 0;
    private SurfaceControl gameSC;
    private SurfaceControl cursorSC;
    private Surface gameSurface;
    private Surface cursorSurface;

    private native long nativeInit();
    private native void nativeSetWindows(long handle, Surface game, Surface cursor);
    private native void nativeSetBuffer(long handle, long ahbPtr,
                                        int srcW, int srcH, int x, int y, int w, int h, int fenceFd);
    private native void nativeSetCursorImage(long handle, ByteBuffer pixels, short w, short h, short stride);
    private native void nativeSetCursorPos(long handle, int x, int y, int hotX, int hotY, float scale);
    private native void nativeSetCursorVisible(long handle, boolean visible);
    private native void nativeHideGame(long handle);
    private native boolean nativeIsActive(long handle);
    private native void nativeDestroy(long handle);

    /**
     * Build the game + cursor SurfaceControls under {@code parent} and wire them
     * to the native scanout context. Must run on the UI thread after the view's
     * surface exists. Returns true when the native layers are active.
     */
    public synchronized boolean enable(SurfaceControl parent, float targetFps) {
        if (Build.VERSION.SDK_INT < 29 || parent == null) return false;
        if (nativeHandle == 0) nativeHandle = nativeInit();
        if (nativeHandle == 0) return false;

        try {
            releaseSurfaces();

            gameSC = new SurfaceControl.Builder()
                .setParent(parent).setName("winlator_game").setOpaque(true).build();
            gameSurface = new Surface(gameSC);
            cursorSC = new SurfaceControl.Builder()
                .setParent(parent).setName("winlator_cursor").setFormat(1).build();
            cursorSurface = new Surface(cursorSC);

            SurfaceControl.Transaction txn = new SurfaceControl.Transaction()
                .setLayer(gameSC, 1)
                .setLayer(cursorSC, 2)
                .setVisibility(gameSC, true)
                .setVisibility(cursorSC, true);
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    txn.setFrameRate(gameSC, targetFps, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
                } catch (Exception ignored) {}
            }
            txn.apply();

            nativeSetWindows(nativeHandle, gameSurface, cursorSurface);
            return nativeIsActive(nativeHandle);
        } catch (Exception e) {
            Log.w(TAG, "SurfaceControl setup failed: " + e);
            releaseSurfaces();
            return false;
        }
    }

    public synchronized void disable() {
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                SurfaceControl.Transaction txn = new SurfaceControl.Transaction();
                if (gameSC != null) txn.setVisibility(gameSC, false);
                if (cursorSC != null) txn.setVisibility(cursorSC, false);
                txn.apply();
            } catch (Exception ignored) {}
        }
        releaseSurfaces();
        if (nativeHandle != 0) {
            nativeDestroy(nativeHandle);
            nativeHandle = 0;
        }
    }

    public synchronized void present(long ahbPtr, int srcW, int srcH, int x, int y, int w, int h, int fence) {
        if (nativeHandle != 0 && ahbPtr != 0 && w > 0 && h > 0)
            nativeSetBuffer(nativeHandle, ahbPtr, srcW, srcH, x, y, w, h, fence);
    }

    public synchronized void hideGame() {
        if (nativeHandle != 0) nativeHideGame(nativeHandle);
    }

    public synchronized void setCursorImage(ByteBuffer pixels, short w, short h, short stride) {
        if (nativeHandle != 0) nativeSetCursorImage(nativeHandle, pixels, w, h, stride);
    }

    public synchronized void setCursorPos(int x, int y, int hotX, int hotY, float scale) {
        if (nativeHandle != 0) nativeSetCursorPos(nativeHandle, x, y, hotX, hotY, scale);
    }

    public synchronized void setCursorVisible(boolean visible) {
        if (nativeHandle != 0) nativeSetCursorVisible(nativeHandle, visible);
    }

    public synchronized boolean isActive() {
        return nativeHandle != 0 && nativeIsActive(nativeHandle);
    }

    private void releaseSurfaces() {
        if (gameSurface   != null) { gameSurface.release();   gameSurface   = null; }
        if (cursorSurface != null) { cursorSurface.release(); cursorSurface = null; }
        if (gameSC        != null) { gameSC.release();        gameSC        = null; }
        if (cursorSC      != null) { cursorSC.release();      cursorSC      = null; }
    }
}
