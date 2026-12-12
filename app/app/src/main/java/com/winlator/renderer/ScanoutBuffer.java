package com.winlator.renderer;

import android.opengl.GLES20;
import android.util.Log;

/**
 * Renderable RGBA_8888 AHardwareBuffer backed by an EGLImage texture and an
 * FBO, used as the Native Rendering scanout target when the guest frame is not
 * already in an RGBA buffer (e.g. Turnip's BGRA swapchain pixmaps).
 *
 * <p>RGBA_8888 is mandatory: SurfaceFlinger's Skia RenderEngine imports only
 * RGBA_8888 AHBs as a regular GL texture. Any other format falls back to an
 * external texture, which Skia cannot wrap, and the resulting hard abort kills
 * SurfaceFlinger (the device reboots).
 *
 * <p>All methods must run on the GL thread.
 */
public class ScanoutBuffer {
    private static final String TAG = "ScanoutBuffer";

    static {
        System.loadLibrary("winlator");
    }

    private long hardwareBufferPtr;
    private long imageKHRPtr;
    private int textureId;
    private int framebuffer;
    private short width;
    private short height;

    public ScanoutBuffer(short width, short height) {
        this.width = width;
        this.height = height;
    }

    public short getWidth() {
        return width;
    }

    public short getHeight() {
        return height;
    }

    public int getTextureId() {
        return textureId;
    }

    public int getFramebuffer() {
        return framebuffer;
    }

    public long getHardwareBufferPtr() {
        return hardwareBufferPtr;
    }

    public boolean isAllocated() {
        return hardwareBufferPtr != 0 && textureId != 0 && framebuffer != 0;
    }

    public boolean allocate() {
        if (isAllocated()) return true;

        hardwareBufferPtr = nativeCreateHardwareBuffer(width, height);
        if (hardwareBufferPtr == 0) return false;

        int[] ids = new int[1];
        GLES20.glGenTextures(1, ids, 0);
        textureId = ids[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);

        imageKHRPtr = nativeCreateImageKHR(hardwareBufferPtr, textureId);
        if (imageKHRPtr == 0) {
            destroy();
            return false;
        }

        GLES20.glGenFramebuffers(1, ids, 0);
        framebuffer = ids[0];
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D, textureId, 0);
        int status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);

        if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            Log.w(TAG, "scanout framebuffer incomplete: 0x" + Integer.toHexString(status));
            destroy();
            return false;
        }
        return true;
    }

    /** Acquire fence for the work just rendered into this buffer (-1 = none). */
    public int createFenceFd() {
        return nativeCreateFenceFd();
    }

    public void destroy() {
        if (imageKHRPtr != 0) {
            nativeDestroyImageKHR(imageKHRPtr);
            imageKHRPtr = 0;
        }
        if (textureId != 0) {
            GLES20.glDeleteTextures(1, new int[]{textureId}, 0);
            textureId = 0;
        }
        if (framebuffer != 0) {
            GLES20.glDeleteFramebuffers(1, new int[]{framebuffer}, 0);
            framebuffer = 0;
        }
        if (hardwareBufferPtr != 0) {
            nativeDestroyHardwareBuffer(hardwareBufferPtr);
            hardwareBufferPtr = 0;
        }
    }

    private static native long nativeCreateHardwareBuffer(int width, int height);
    private static native void nativeDestroyHardwareBuffer(long ptr);
    private static native long nativeCreateImageKHR(long ahbPtr, int textureId);
    private static native void nativeDestroyImageKHR(long ptr);
    private static native int nativeCreateFenceFd();
}
