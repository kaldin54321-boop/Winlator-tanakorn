package com.winlator.renderer;

import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLES30;
import android.opengl.GLES32;
import android.util.Log;

import com.winlator.xserver.Drawable;

import java.nio.ByteBuffer;

public class Texture {
    /**
     * Global high-quality stretch filtering switch, driven by the renderer's
     * Soft Stretch mode. When true, newly uploaded textures use smooth
     * (bi)linear magnification with mipmapped minification plus generated
     * mipmaps, so a guest frame stretched to fill the device panel keeps
     * smooth gradients and edge detail close to the unstretched image.
     * The stock Fullscreen Stretched path leaves this off and only uses
     * plain bilinear sampling without mipmaps.
     */
    public static volatile boolean highQualityStretchFiltering = false;
    protected int textureId = 0;
    protected int wrapS = GLES20.GL_CLAMP_TO_EDGE;
    protected int wrapT = GLES20.GL_CLAMP_TO_EDGE;
    protected int magFilter = GLES20.GL_LINEAR;
    protected int minFilter = GLES20.GL_LINEAR;
    protected int format = GLES11Ext.GL_BGRA;
    protected boolean needsUpdate = true;
    private boolean flipY = false;
    protected Drawable owner;

    // GL texture names, framebuffers and EGLImage bindings belong to the EGL
    // context that created them. A new surface/context (rotation, activity
    // restart, surface re-creation) silently invalidates all of them, so track
    // the context generation and force a re-allocation when it changes.
    private static volatile int glContextGeneration = 0;
    protected int allocatedGLGeneration = -1;

    public Texture(Drawable owner) {
        this.owner = owner;
    }

    /** Called on the GL thread when a new GL context becomes current. */
    public static void onGLContextCreated() {
        glContextGeneration++;
    }

    protected static int currentGLGeneration() {
        return glContextGeneration;
    }

    private static final String TAG = "VortekTex";
    private static final java.util.Set<Integer> reportedGlErrors = new java.util.HashSet<>();
    private static boolean loggedBgraSupport = false;
    private int allocatedWidth = 0;
    private int allocatedHeight = 0;

    /**
     * Drains glGetError() and reports each distinct code once.
     *
     * The whole upload path used to be unchecked, so a driver that rejects the
     * format (Mali needs EXT_texture_format_BGRA8888 for GL_BGRA + GL_UNSIGNED_BYTE)
     * failed silently and every drawable stayed blank while the X server happily
     * kept receiving MIT-SHM content. Reporting once per distinct code is enough to
     * identify the failure without flooding logcat every frame.
     */
    private void checkGlError(String where) {
        int err;
        while ((err = GLES20.glGetError()) != GLES20.GL_NO_ERROR) {
            if (reportedGlErrors.add(err)) {
                Log.e(TAG, "GL error 0x" + Integer.toHexString(err) + " at " + where
                        + " format=0x" + Integer.toHexString(format)
                        + " (" + (format == GLES11Ext.GL_BGRA ? "GL_BGRA" : "other") + ")");
            }
        }
    }

    private static void logBgraSupportOnce() {
        if (loggedBgraSupport) return;
        loggedBgraSupport = true;
        String ext = GLES20.glGetString(GLES20.GL_EXTENSIONS);
        boolean ok = ext != null
                && (ext.contains("GL_EXT_texture_format_BGRA8888")
                    || ext.contains("GL_IMG_texture_format_BGRA8888"));
        Log.e(TAG, "bgra8888 extension=" + ok + " renderer="
                + GLES20.glGetString(GLES20.GL_RENDERER)
                + " version=" + GLES20.glGetString(GLES20.GL_VERSION));
    }

    protected void generateTextureId() {
        int[] textureIds = new int[1];
        GLES20.glGenTextures(1, textureIds, 0);
        textureId = textureIds[0];
    }

    public int getId() {
        return textureId;
    }

    protected void setTextureParameters() {
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrapS);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrapT);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, magFilter);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, minFilter);
    }

    public void allocateTexture(short width, short height, ByteBuffer data) {
        logBgraSupportOnce();
        generateTextureId();

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);

        if (data != null) {
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, format, width, height, 0, format, GLES20.GL_UNSIGNED_BYTE, data);
            checkGlError("allocateTexture " + width + "x" + height);
        }

        allocatedWidth = width;
        allocatedHeight = height;
        allocatedGLGeneration = glContextGeneration;

        setTextureParameters();
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
    }

    public Drawable getOwner() {
        return owner;
    }

    public void setOwner(Drawable owner) {
        this.owner = owner;
    }

    public boolean isFlipY() {
        return flipY;
    }

    public void setFlipY(boolean flipY) {
        this.flipY = flipY;
    }

    public int getWrapS() {
        return wrapS;
    }

    public void setWrapS(int wrapS) {
        this.wrapS = wrapS;
    }

    public int getWrapT() {
        return wrapT;
    }

    public void setWrapT(int wrapT) {
        this.wrapT = wrapT;
    }

    public int getMagFilter() {
        return magFilter;
    }

    public void setMagFilter(int magFilter) {
        this.magFilter = magFilter;
    }

    public int getMinFilter() {
        return minFilter;
    }

    public void setMinFilter(int minFilter) {
        this.minFilter = minFilter;
    }

    public int getFormat() {
        return format;
    }

    public void setFormat(int format) {
        this.format = format;
    }

    public boolean isNeedsUpdate() {
        return needsUpdate;
    }

    public void setNeedsUpdate(boolean needsUpdate) {
        this.needsUpdate = needsUpdate;
    }

    public void updateFromDrawable() {
        // Snapshot the owner: DrawableManager.removeDrawable() clears the field
        // from another thread, and a null dereference mid-upload would take the
        // whole app down if a stale drawable is being composited.
        Drawable owner = this.owner;
        if (owner == null || owner.getData() == null) return;

        ByteBuffer data = owner.getData();

        // A drawable can be reused at a different size. glTexSubImage2D with
        // dimensions the texture was not allocated with is a silent
        // GL_INVALID_VALUE, so re-allocate instead of trusting the old id.
        if (isAllocated() && (owner.width != allocatedWidth || owner.height != allocatedHeight)) {
            GLES20.glDeleteTextures(1, new int[]{textureId}, 0);
            textureId = 0;
        }

        if (!isAllocated()) {
            if (highQualityStretchFiltering) {
                magFilter = GLES20.GL_LINEAR;
                minFilter = GLES20.GL_LINEAR_MIPMAP_LINEAR;
            }
            logBgraSupportOnce();
            allocateTexture(owner.width, owner.height, data);
            if (highQualityStretchFiltering && data != null) {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);
                GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
                checkGlError("generateMipmap");
            }
        }
        else if (needsUpdate) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);
            if (highQualityStretchFiltering && minFilter != GLES20.GL_LINEAR_MIPMAP_LINEAR) {
                magFilter = GLES20.GL_LINEAR;
                minFilter = GLES20.GL_LINEAR_MIPMAP_LINEAR;
                setTextureParameters();
            } else if (!highQualityStretchFiltering && minFilter != GLES20.GL_LINEAR) {
                magFilter = GLES20.GL_LINEAR;
                minFilter = GLES20.GL_LINEAR;
                setTextureParameters();
            }
            GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, owner.width, owner.height, format, GLES20.GL_UNSIGNED_BYTE, data);
            checkGlError("texSubImage2D " + owner.width + "x" + owner.height);
            if (highQualityStretchFiltering) GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
            needsUpdate = false;
        }
    }

    public boolean isAllocated() {
        return textureId > 0 && allocatedGLGeneration == glContextGeneration;
    }

    public int getTextureId() {
        return textureId;
    }

    public void copyFromSource(Texture source) {
        if (!source.isAllocated()) source.allocateTexture(source.owner.width, source.owner.height, null);
        if (!this.isAllocated()) this.allocateTexture(source.owner.width, source.owner.height, null);
        GLES32.glCopyImageSubData(
            source.textureId, GLES20.GL_TEXTURE_2D, 0, 0, 0, 0,
            this.textureId, GLES20.GL_TEXTURE_2D, 0, 0, 0, 0,
            source.owner.width, source.owner.height, 1
        );
        GLES20.glFlush();
    }

    /** Internal format that glCopyTexImage2D accepted on this driver, 0 = not probed yet. */
    private static volatile int copyInternalFormat = 0;

    public void copyFromReadBuffer(short width, short height) {
        if (!isAllocated()) allocateTexture(width, height, null);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);
        /* The read buffer may implement a BGRA color format. Adreno requires
         * the copy's internalformat to match it (GL_BGRA), but Mali rejects
         * GL_BGRA as an internalformat with GL_INVALID_ENUM while happily
         * converting a BGRA read buffer into RGBA storage. Probe once and
         * remember which internalformat this driver accepts. */
        int preferred = copyInternalFormat;
        if (preferred == 0) {
            int[] readFormat = new int[1];
            GLES30.glGetIntegerv(0x8B9B /* GL_IMPLEMENTATION_COLOR_READ_FORMAT */, readFormat, 0);
            preferred = readFormat[0] == GLES11Ext.GL_BGRA ? GLES11Ext.GL_BGRA : GLES20.GL_RGBA;
        }

        while (GLES20.glGetError() != GLES20.GL_NO_ERROR) {}

        GLES20.glCopyTexImage2D(GLES20.GL_TEXTURE_2D, 0, preferred, 0, 0, width, height, 0);
        int error = GLES20.glGetError();
        if (error != GLES20.GL_NO_ERROR) {
            int preferredError = error;
            int fallback = preferred == GLES11Ext.GL_BGRA ? GLES20.GL_RGBA : GLES11Ext.GL_BGRA;
            GLES20.glCopyTexImage2D(GLES20.GL_TEXTURE_2D, 0, fallback, 0, 0, width, height, 0);
            error = GLES20.glGetError();
            if (error == GLES20.GL_NO_ERROR) {
                copyInternalFormat = fallback;
                Log.i(TAG, "glCopyTexImage2D internalFormat=0x" + Integer.toHexString(preferred)
                    + " rejected (0x" + Integer.toHexString(preferredError)
                    + "); using 0x" + Integer.toHexString(fallback));
            }
        }
        else {
            copyInternalFormat = preferred;
        }

        if (error != GLES20.GL_NO_ERROR) {
            int[] readFormat = new int[1];
            GLES30.glGetIntegerv(0x8B9B, readFormat, 0);
            if (reportedGlErrors.add(error)) {
                Log.e(TAG, "copyFromReadBuffer failed err=0x" + Integer.toHexString(error)
                    + " internalFormat=0x" + Integer.toHexString(preferred)
                    + " readFormat=0x" + Integer.toHexString(readFormat[0])
                    + " size=" + width + "x" + height);
            }
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
        GLES20.glFlush();
    }

    public void destroy() {
        if (textureId > 0) {
            int[] textureIds = new int[]{textureId};
            GLES20.glDeleteTextures(textureIds.length, textureIds, 0);
            textureId = 0;
        }
    }
}
