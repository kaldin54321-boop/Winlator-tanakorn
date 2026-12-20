package com.winlator.renderer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.opengl.EGL14;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.SurfaceControl;

import androidx.core.graphics.ColorUtils;

import com.winlator.R;
import com.winlator.XrActivity;
import com.winlator.core.AppUtils;
import com.winlator.core.Bitmask;
import com.winlator.core.Callback;
import com.winlator.core.GPUHelper;
import com.winlator.core.ImageUtils;
import com.winlator.math.Mathf;
import com.winlator.math.XForm;
import com.winlator.renderer.material.CursorMaterial;
import com.winlator.renderer.material.ScreenMaterial;
import com.winlator.renderer.material.WindowMaterial;
import com.winlator.widget.XServerView;
import com.winlator.xserver.Atom;
import com.winlator.xserver.Cursor;
import com.winlator.xserver.Decoration;
import com.winlator.xserver.Drawable;
import com.winlator.xserver.ChildDrawable;
import com.winlator.xserver.Pointer;
import com.winlator.xserver.Property;
import com.winlator.xserver.ScreenInfo;
import com.winlator.xserver.Window;
import com.winlator.xserver.WindowAttributes;
import com.winlator.xserver.WindowManager;
import com.winlator.xserver.XLock;
import com.winlator.xserver.XServer;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.ArrayList;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

public class GLRenderer implements GLSurfaceView.Renderer, WindowManager.OnWindowModificationListener, Pointer.OnPointerMotionListener {
    public final XServerView xServerView;
    private final XServer xServer;
    protected final VertexAttribute quadVertices = new VertexAttribute("position", 2);
    private final float[] tmpXForm1 = XForm.getInstance();
    private final float[] tmpXForm2 = XForm.getInstance();
    private final CursorMaterial cursorMaterial = new CursorMaterial();
    private final WindowMaterial windowMaterial = new WindowMaterial();
    public final ViewTransformation viewTransformation = new ViewTransformation();
    private final Drawable rootCursorDrawable;
    private final ArrayList<RenderableWindow> renderableWindows = new ArrayList<>();
    private boolean forceWindowsFullscreen;
    private boolean fullscreen = false;
    private boolean toggleFullscreen = false;
    private boolean softStretch = false;
    private boolean fullscreenBeforeSoftStretch = false;
    protected boolean viewportNeedsUpdate = true;
    private boolean cursorVisible = true;
    private float cursorScale = 1.0f;
    private int cursorBackColor = 0xffffff;
    private int cursorForeColor = 0x000000;
    private boolean screenOffsetYRelativeToCursor = false;
    private float magnifierZoom = 1.0f;
    protected short surfaceWidth;
    protected short surfaceHeight;
    public final EffectComposer effectComposer = new EffectComposer(this);

    // ---- Native Rendering (direct scanout via SurfaceControl / SurfaceFlinger) ----
    // When nativeMode is on, the guest frame's AHardwareBuffer is handed straight
    // to a child SurfaceControl layer that composites above the GLSurfaceView
    // content, and the GL compositor pass is skipped (no requestRender). The
    // cursor gets its own layer. Ported from Bannerlator's GLRenderer native path.
    private static final String TAG = "GLRenderer";
    private static final int SCANOUT_BUFFER_COUNT = 2;
    private volatile DirectScanout scanout;
    private volatile boolean nativeMode = false;
    private volatile Window scanoutWindow;
    private Cursor lastScanoutCursor;
    private boolean scanoutCursorUploaded = false;
    private long lastScanoutPresentUptimeMs = 0;
    private volatile long scanoutFrameIntervalMs = 16;
    private int scanoutFrameCount = 0;

    // Pending guest frame handed over by the Present/Vortek threads; consumed
    // by the GL thread in onDrawFrame.
    private final Object scanoutRequestLock = new Object();
    private Window pendingScanoutWindow;
    private Drawable pendingScanoutSource;
    private int pendingScanoutXOff;
    private int pendingScanoutYOff;
    private boolean scanoutRequestPending = false;
    private long lastScanoutRequestRenderUptimeMs = 0;

    // RGBA_8888 scanout targets used when the guest buffer is BGRA/RGBX.
    private ScanoutBuffer[] scanoutBuffers;
    private short scanoutBufferWidth = 0;
    private short scanoutBufferHeight = 0;
    private int scanoutBufferIndex = 0;
    private ScreenMaterial scanoutMaterial;

    // ---- Host taskbar (desktop sessions) composited into the guest
    // framebuffer so the guest cursor renders over it. The UI thread hands
    // off bar bitmaps through pendingTaskbarBitmap (ownership transfer:
    // the GL thread copies the pixels, then recycles the bitmap).
    private volatile Bitmap pendingTaskbarBitmap;
    private Drawable taskbarDrawable;
    private int taskbarBarHeightPx;
    private int taskbarGuestHeight;

    // ---- Host Start menu (rendered in guest space above the taskbar so the
    // guest cursor stays visible and can hover/click menu entries).
    private final Object startPanelLock = new Object();
    private Bitmap pendingStartPanelBitmap;
    private boolean startPanelPending;
    private int pendingStartPanelX;
    private int pendingStartPanelY;
    private int pendingStartPanelWidthPx;
    private int pendingStartPanelHeightPx;
    private Drawable startPanelDrawable;
    private int startPanelX;
    private int startPanelY;
    private int startPanelWidthPx;
    private int startPanelHeightPx;

    public GLRenderer(XServerView xServerView, XServer xServer) {
        this.xServerView = xServerView;
        this.xServer = xServer;
        rootCursorDrawable = createRootCursorDrawable();

        quadVertices.put(new float[]{
            0.0f, 0.0f,
            0.0f, 1.0f,
            1.0f, 0.0f,
            1.0f, 1.0f
        });

        xServer.windowManager.addOnWindowModificationListener(this);
        xServer.pointer.addOnPointerMotionListener(this);
    }

    public VertexAttribute getQuadVertices() {
        return quadVertices;
    }

    public void setViewportNeedsUpdate(boolean viewportNeedsUpdate) {
        this.viewportNeedsUpdate = viewportNeedsUpdate;
    }

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        GPUHelper.setGlobalEGLContext();

        // New EGL context: every GL texture name, framebuffer and EGLImage
        // binding from the previous context is gone. Bump the generation so
        // drawables/GPUImages re-allocate on their next use instead of binding
        // dead names (which samples as a blank window while the game runs).
        Texture.onGLContextCreated();

        GLES20.glFrontFace(GLES20.GL_CCW);
        GLES20.glDisable(GLES20.GL_CULL_FACE);

        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(false);

        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glClearColor(0.0f, 0.0f, 0.0f, 0.0f);

        EGL14.eglSwapInterval(EGL14.eglGetCurrentDisplay(), 0);

        // A (re)created GL context invalidates the EGLImage textures used as
        // RGBA scanout targets; drop them here on the GL thread so the next
        // Native Rendering frame allocates fresh ones.
        releaseScanoutBuffers();
        scanoutMaterial = null;
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int width, int height) {
        // OpenXR: when a VR session is active, initialize it and render at
        // the headset's eye resolution instead of the surface size. The
        // regular (non-VR) path below is completely unchanged.
        boolean xrEnabled = XrActivity.isEnabled(null) && XrActivity.getInstance() != null;
        if (xrEnabled) {
            XrActivity activity = XrActivity.getInstance();
            activity.init();
            width = activity.getWidth();
            height = activity.getHeight();
            GLES20.glViewport(0, 0, width, height);
        }
        surfaceWidth = (short)width;
        surfaceHeight = (short)height;
        viewTransformation.update(width, height, xServer.screenInfo.width, xServer.screenInfo.height);
        viewportNeedsUpdate = true;
        if (!xrEnabled) refreshScanoutGeometry();
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        if (toggleFullscreen) {
            fullscreen = !fullscreen;
            toggleFullscreen = false;
            viewportNeedsUpdate = true;
            refreshScanoutGeometry();
        }

        // OpenXR owns the frame while a VR session is active: bypass both
        // Native Rendering scanout and the effects composer (which renders
        // into its own framebuffers) and composite straight into the XR
        // framebuffer via drawFrame(). Normal path is untouched when XR
        // is not enabled/supported.
        if (XrActivity.isEnabled(null) && XrActivity.getInstance() != null) {
            drawFrame();
            return;
        }

        // Native Rendering owns the screen while its layer is up: present the
        // pending guest frame (direct scanout or RGBA blit) and skip the GL
        // compositor pass entirely.
        if (presentScanoutFrame()) return;

        if (effectComposer.hasEffects()) {
            effectComposer.render();
        }
        else drawFrame();
    }

    protected void drawFrame() {
        boolean xrFrame = false;
        if (XrActivity.isEnabled(null) && XrActivity.getInstance() != null) {
            xrFrame = XrActivity.getInstance().beginFrame(XrActivity.getImmersive(), XrActivity.getSBS());
        }

        if (viewportNeedsUpdate) {
            if (fullscreen) {
                GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight);
            }
            else GLES20.glViewport(viewTransformation.viewOffsetX, viewTransformation.viewOffsetY, viewTransformation.viewWidth, viewTransformation.viewHeight);
            viewportNeedsUpdate = false;
        }

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);

        float pointerX = 0;
        float pointerY = 0;
        float magnifierZoom = !screenOffsetYRelativeToCursor ? this.magnifierZoom : 1.0f;

        if (magnifierZoom != 1.0f) {
            pointerX = Mathf.clamp(xServer.pointer.getX() * magnifierZoom - xServer.screenInfo.width * 0.5f, 0, xServer.screenInfo.width * Math.abs(1.0f - magnifierZoom));
        }

        if (screenOffsetYRelativeToCursor || magnifierZoom != 1.0f) {
            float scaleY = magnifierZoom != 1.0f ? Math.abs(1.0f - magnifierZoom) : 0.5f;
            float offsetY = xServer.screenInfo.height * (screenOffsetYRelativeToCursor ? 0.25f : 0.5f);
            pointerY = Mathf.clamp(xServer.pointer.getY() * magnifierZoom - offsetY, 0, xServer.screenInfo.height * scaleY);
        }

        XForm.makeTransform(tmpXForm2, -pointerX, -pointerY, magnifierZoom, magnifierZoom, 0);

        renderWindows(false);
        renderTaskbar();
        // Guest popup menus/tooltips (right-click options near the bottom)
        // must stay above the host bar so they remain visible and clickable.
        renderWindows(true);
        renderStartPanel();
        if (cursorVisible && !isNativeActive()) renderCursor();

        if (xrFrame) {
            XrActivity.getInstance().endFrame();
            XrActivity.updateControllers();
            xServerView.requestRender();
        }
    }

    @Override
    public void onMapWindow(Window window) {
        xServerView.queueEvent(this::updateScene);
        xServerView.requestRender();
    }

    @Override
    public void onUnmapWindow(Window window) {
        if (window == scanoutWindow) dropScanoutWindow();
        xServerView.queueEvent(this::updateScene);
        xServerView.requestRender();
    }

    @Override
    public void onChangeWindowZOrder(Window window) {
        xServerView.queueEvent(this::updateScene);
        xServerView.requestRender();
    }

    @Override
    public void onUpdateWindowContent(Window window) {
        // The scanned-out window is drawn by SurfaceFlinger from its own
        // AHardwareBuffer; waking the GL thread would only cost power.
        if (window == scanoutWindow && isNativeActive()) return;
        xServerView.requestRender();
    }

    @Override
    public void onUpdateWindowGeometry(final Window window, boolean resized) {
        if (resized) {
            xServerView.queueEvent(this::updateScene);
        }
        else xServerView.queueEvent(() -> updateWindowPosition(window));
        if (window == scanoutWindow) refreshScanoutGeometry();
        xServerView.requestRender();
    }

    @Override
    public void onUpdateWindowAttributes(Window window, Bitmask mask) {
        if (mask.isSet(WindowAttributes.FLAG_CURSOR)) {
            if (isNativeActive()) {
                lastScanoutCursor = null;
                updateScanoutCursor();
            }
            xServerView.requestRender();
        }
    }

    @Override
    public void onModifyWindowProperty(Window window, Property property) {
        if (property == null) return;
        String name = Atom.getName(property.name);
        // Window title/group/decoration/type changes affect which layer
        // (normal window vs. transient menu/popup) the window renders in.
        if ("WM_NAME".equals(name) || "_NET_WM_NAME".equals(name) || "WM_CLASS".equals(name)
                || "WM_HINTS".equals(name) || "_MOTIF_WM_HINTS".equals(name)
                || "_NET_WM_WINDOW_TYPE".equals(name)) {
            xServerView.queueEvent(this::updateScene);
            xServerView.requestRender();
        }
    }

    @Override
    public void onPointerMove(short x, short y) {
        if (isNativeActive()) {
            updateScanoutCursor();
            return;
        }
        xServerView.requestRender();
    }

    // ---- Native Rendering (direct scanout) ----

    public boolean isNativeMode() {
        return nativeMode;
    }

    /** Desired native mode applied before the GL surface exists (launch path). */
    public void setInitialNativeMode(boolean mode) {
        nativeMode = mode;
    }

    public boolean isNativeActive() {
        DirectScanout s = scanout;
        return nativeMode && s != null && s.isActive();
    }

    /** Runtime toggle: builds/tears down the scanout SurfaceControls. */
    public void setNativeMode(boolean mode) {
        if (nativeMode == mode) return;
        nativeMode = mode;
        scanoutFrameCount = 0;
        if (mode) {
            enableScanout();
        }
        else {
            scanoutWindow = null;
            disableScanout();
            xServerView.requestRender();
        }
        xServerView.post(() -> AppUtils.showToast(xServerView.getContext(),
            mode ? R.string.native_rendering_enabled : R.string.native_rendering_disabled));
    }

    private void enableScanout() {
        if (Build.VERSION.SDK_INT < 29) {
            Log.w(TAG, "Native Rendering requires Android 10 (API 29)");
            return;
        }
        xServerView.post(() -> {
            if (!nativeMode) return;
            try {
                if (scanout == null) scanout = new DirectScanout();
                SurfaceControl parent = xServerView.getSurfaceControl();
                if (parent == null) {
                    Log.w(TAG, "Native Rendering unavailable: view SurfaceControl is null");
                    return;
                }
                float targetFps = xServerView.getDisplay() != null ? xServerView.getDisplay().getRefreshRate() : 60f;
                if (targetFps < 24f) targetFps = 60f;
                scanoutFrameIntervalMs = Math.max(1, (long)(1000f / targetFps));
                if (!scanout.enable(parent, targetFps)) {
                    Log.w(TAG, "Native Rendering unavailable: scanout layers could not be created");
                    return;
                }
                scanoutCursorUploaded = false;
                updateScanoutCursor();
                Log.i(TAG, "Native Rendering enabled");
                refreshScanoutGeometry();
            }
            catch (Exception e) {
                Log.w(TAG, "Native Rendering enable failed: " + e);
            }
        });
    }

    private void disableScanout() {
        DirectScanout s = scanout;
        if (s == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) s.disable();
        else xServerView.post(s::disable);
        scanoutCursorUploaded = false;
        lastScanoutCursor = null;
    }

    /** Called by XServerView when the GL surface goes away (rotation, app switch). */
    public void onSurfaceDestroyed() {
        DirectScanout s = scanout;
        if (s != null) s.disable();
        scanoutWindow = null;
        scanoutCursorUploaded = false;
        scanoutFrameCount = 0;
        clearScanoutRequest();
        // ScanoutBuffers are released on the GL thread in onSurfaceCreated so
        // their EGLImages/AHardwareBuffers are torn down with a live context.
    }

    /** Called by XServerView when a surface exists again (rotation, resume). */
    public void onSurfaceViewCreated() {
        if (nativeMode) enableScanout();
    }

    private void dropScanoutWindow() {
        scanoutWindow = null;
        DirectScanout s = scanout;
        if (s != null) s.hideGame();
    }

    /**
     * A present for the scanned-out window arrived that cannot go through
     * Native Rendering (e.g. an SHM pixmap from a software Vulkan driver).
     * Hide the scanout layer and let the GL compositor take the window back.
     */
    public void onFallbackPresent(Window window) {
        if (window == scanoutWindow) dropScanoutWindow();
        xServerView.requestRender();
    }

    private void refreshScanoutGeometry() {
        Window window = scanoutWindow;
        if (window == null) return;
        lastScanoutPresentUptimeMs = 0;
        lastScanoutRequestRenderUptimeMs = 0;
        Drawable content = window.getContent();
        if (content != null) requestScanout(window, content, 0, 0);
    }

    /**
     * Queues a guest frame for Native Rendering. Called from the Present path
     * (epoll thread) and the Vortek present path; the actual scanout (direct
     * when the buffer is already RGBA_8888, otherwise a fenced blit into an
     * RGBA scanout buffer) happens on the GL thread.
     */
    public void requestScanout(Window window, Drawable source, int xOff, int yOff) {
        if (!nativeMode || window == null || source == null) return;
        synchronized (scanoutRequestLock) {
            pendingScanoutWindow = window;
            pendingScanoutSource = source;
            pendingScanoutXOff = xOff;
            pendingScanoutYOff = yOff;
            scanoutRequestPending = true;
        }
        // Coalesce wakeups to the panel rate. Each GL wake ends in an
        // eglSwapBuffers, so forwarding every guest present (TestD3D runs at
        // thousands of fps) would flood SurfaceFlinger with stale swaps.
        long now = SystemClock.uptimeMillis();
        if (now - lastScanoutRequestRenderUptimeMs < scanoutFrameIntervalMs) return;
        lastScanoutRequestRenderUptimeMs = now;
        xServerView.requestRender();
    }

    private void clearScanoutRequest() {
        synchronized (scanoutRequestLock) {
            pendingScanoutWindow = null;
            pendingScanoutSource = null;
            scanoutRequestPending = false;
        }
    }

    /** Called when the X server stack is going away; releases GL scanout targets. */
    private void releaseScanoutBuffers() {
        if (scanoutBuffers != null) {
            for (ScanoutBuffer buffer : scanoutBuffers) {
                if (buffer != null) buffer.destroy();
            }
            scanoutBuffers = null;
            scanoutBufferWidth = 0;
            scanoutBufferHeight = 0;
        }
    }

    /**
     * GL-thread half of Native Rendering: presents the pending guest frame and
     * returns true when the scanout layer is showing it (the GL compositor pass
     * is then redundant and must be skipped).
     */
    private boolean presentScanoutFrame() {
        DirectScanout s = scanout;
        if (!nativeMode || s == null || !s.isActive()) return false;

        Window window;
        Drawable source;
        int xOff, yOff;
        synchronized (scanoutRequestLock) {
            if (!scanoutRequestPending) return scanoutWindow != null;
            window = pendingScanoutWindow;
            source = pendingScanoutSource;
            xOff = pendingScanoutXOff;
            yOff = pendingScanoutYOff;
        }
        if (window == null || source == null || !window.attributes.isMapped()) return scanoutWindow != null;

        synchronized (source.renderLock) {
            Texture texture = source.getTexture();
            if (!(texture instanceof GPUImage)) return false;
            texture.updateFromDrawable(); // makes sure the EGLImage texture exists
            if (!texture.isAllocated()) return false;

            if (scanoutWindow == null) scanoutWindow = window;
            if (scanoutWindow != window) return false;

            int[] dst = computeScanoutDst(window, source, xOff, yOff);

            // Throttle to the panel rate: the guest can present far above it
            // (TestD3D runs uncapped), and dropping those frames keeps both the
            // blit and SurfaceFlinger's transaction load bounded.
            long now = SystemClock.uptimeMillis();
            if (dst[2] <= 0 || dst[3] <= 0 || now - lastScanoutPresentUptimeMs < scanoutFrameIntervalMs)
                return true;
            lastScanoutPresentUptimeMs = now;

            GPUImage image = (GPUImage)texture;
            int fenceFd = -1;
            long ahbPtr = image.getHardwareBufferPtr();
            if (ahbPtr == 0) return false;

            if (image.getHardwareBufferFormat() != GPUImage.FORMAT_R8G8B8A8_UNORM) {
                // BGRA/RGBX guest buffers must never reach SurfaceFlinger:
                // Skia's RenderEngine aborts on them (device reboot). Convert
                // into our own RGBA_8888 scanout buffer instead.
                ScanoutBuffer target = getScanoutBuffer(source.width, source.height);
                if (target == null) return false;
                blitToScanoutBuffer(target, texture);
                ahbPtr = target.getHardwareBufferPtr();
                fenceFd = target.createFenceFd();
            }

            if (ahbPtr == 0) return false;
            s.present(ahbPtr, source.width, source.height, dst[0], dst[1], dst[2], dst[3], fenceFd);
            synchronized (scanoutRequestLock) { scanoutRequestPending = false; }

            if (scanoutFrameCount++ == 0) {
                Log.i(TAG, "Native Rendering: first scanout frame window=" + window.id
                    + " buffer=" + source.width + "x" + source.height
                    + " srcFormat=" + image.getHardwareBufferFormat()
                    + " dst=" + dst[0] + "," + dst[1] + " " + dst[2] + "x" + dst[3]);
            }
            return true;
        }
    }

    private ScanoutBuffer getScanoutBuffer(short width, short height) {
        if (scanoutBuffers == null || width != scanoutBufferWidth || height != scanoutBufferHeight) {
            releaseScanoutBuffers();
            ScanoutBuffer[] buffers = new ScanoutBuffer[SCANOUT_BUFFER_COUNT];
            for (int i = 0; i < buffers.length; i++)
                buffers[i] = new ScanoutBuffer(width, height);
            scanoutBuffers = buffers;
            scanoutBufferWidth = width;
            scanoutBufferHeight = height;
            scanoutBufferIndex = 0;
        }
        ScanoutBuffer buffer = scanoutBuffers[scanoutBufferIndex];
        scanoutBufferIndex = (scanoutBufferIndex + 1) % scanoutBuffers.length;
        return buffer.allocate() ? buffer : null;
    }

    /** Samples the guest texture into an RGBA_8888 scanout buffer (format conversion). */
    private void blitToScanoutBuffer(ScanoutBuffer target, Texture source) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target.getFramebuffer());
        GLES20.glViewport(0, 0, target.getWidth(), target.getHeight());
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);

        if (scanoutMaterial == null) scanoutMaterial = new ScreenMaterial();
        scanoutMaterial.use();
        scanoutMaterial.setUniformBool(scanoutMaterial.uniforms.flipY, source.isFlipY());
        quadVertices.bind(scanoutMaterial.programId);

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, source.getTextureId());
        scanoutMaterial.setUniformInt(scanoutMaterial.uniforms.screenTexture, 0);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, quadVertices.count());
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
        quadVertices.disable();

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
        viewportNeedsUpdate = true;
    }

    private int[] computeScanoutDst(Window window, Drawable content, int xOff, int yOff) {
        int screenWidth = xServer.screenInfo.width;
        int screenHeight = xServer.screenInfo.height;
        if (screenWidth <= 0 || screenHeight <= 0 || surfaceWidth <= 0 || surfaceHeight <= 0)
            return new int[]{0, 0, 0, 0};

        int x = window.getRootX();
        int y = window.getRootY();
        int width = content.width;
        int height = content.height;

        if (forceWindowsFullscreen) {
            FullscreenTransformation transformation = window.getFullscreenTransformation();
            if (transformation != null) {
                x = transformation.x;
                y = transformation.y;
                width = transformation.width;
                height = transformation.height;
            }
        }
        else {
            x += xOff;
            y += yOff;
        }

        float scaleX, scaleY;
        int offsetX, offsetY;
        if (fullscreen) {
            scaleX = (float)surfaceWidth / screenWidth;
            scaleY = (float)surfaceHeight / screenHeight;
            offsetX = 0;
            offsetY = 0;
        }
        else {
            scaleX = scaleY = viewTransformation.aspect;
            offsetX = viewTransformation.viewOffsetX;
            offsetY = viewTransformation.viewOffsetY;
        }

        return new int[]{
            offsetX + Math.round(x * scaleX),
            offsetY + Math.round(y * scaleY),
            Math.round(width * scaleX),
            Math.round(height * scaleY)
        };
    }

    private float scanoutScaleX() {
        int screenWidth = xServer.screenInfo.width;
        if (screenWidth <= 0 || surfaceWidth <= 0) return 1.0f;
        return fullscreen ? (float)surfaceWidth / screenWidth : viewTransformation.aspect;
    }

    private float scanoutScaleY() {
        int screenHeight = xServer.screenInfo.height;
        if (screenHeight <= 0 || surfaceHeight <= 0) return 1.0f;
        return fullscreen ? (float)surfaceHeight / screenHeight : viewTransformation.aspect;
    }

    private int scanoutOffsetX() {
        return fullscreen ? 0 : viewTransformation.viewOffsetX;
    }

    private int scanoutOffsetY() {
        return fullscreen ? 0 : viewTransformation.viewOffsetY;
    }

    private void updateScanoutCursor() {
        DirectScanout s = scanout;
        if (!nativeMode || s == null || !s.isActive()) return;

        Window pointWindow = xServer.inputDeviceManager.getPointWindow();
        Cursor cursor = pointWindow != null ? pointWindow.attributes.getCursor() : null;

        boolean show = cursorVisible && (cursor == null || cursor.isVisible());
        s.setCursorVisible(show);
        if (!show) return;

        if (!scanoutCursorUploaded || cursor != lastScanoutCursor) {
            scanoutCursorUploaded = true;
            lastScanoutCursor = cursor;
            sendCursorToScanout(cursor);
        }

        short hotX = 0, hotY = 0;
        if (cursor != null) {
            hotX = (short)cursor.hotSpotX;
            hotY = (short)cursor.hotSpotY;
        }
        int x = Math.round(scanoutOffsetX() + xServer.pointer.getClampedX() * scanoutScaleX());
        int y = Math.round(scanoutOffsetY() + xServer.pointer.getClampedY() * scanoutScaleY());
        float scale = Math.min(scanoutScaleX(), scanoutScaleY()) * cursorScale;
        s.setCursorPos(x, y, hotX, hotY, scale);
    }

    private void sendCursorToScanout(Cursor cursor) {
        DirectScanout s = scanout;
        if (s == null) return;
        Drawable drawable = cursor != null ? cursor.cursorImage : rootCursorDrawable;
        if (drawable == null) return;
        synchronized (drawable.renderLock) {
            ByteBuffer data = drawable.getData();
            if (data == null) return;
            int stride = data.capacity() / (drawable.height * 4);
            s.setCursorImage(data, drawable.width, drawable.height, (short)stride);
        }
    }

    private void renderCursorDrawable(Drawable drawable, int x, int y) {
        synchronized (drawable.renderLock) {
            Texture texture = drawable.getTexture();
            texture.updateFromDrawable();

            XForm.set(tmpXForm1, x, y, drawable.width * cursorScale, drawable.height * cursorScale);
            XForm.multiply(tmpXForm1, tmpXForm1, tmpXForm2);

            cursorMaterial.setUniformColor(cursorMaterial.uniforms.backColor, cursorBackColor);
            cursorMaterial.setUniformColor(cursorMaterial.uniforms.foreColor, cursorForeColor);

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture.getTextureId());
            cursorMaterial.setUniformInt(cursorMaterial.uniforms.texture, 0);
            cursorMaterial.setUniformFloatArray(cursorMaterial.uniforms.xform, tmpXForm1);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, quadVertices.count());
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
        }
    }

    private void renderWindowDrawable(Drawable drawable, int x, int y, boolean transparent, FullscreenTransformation fullscreenTransformation) {
        synchronized (drawable.renderLock) {
            Texture texture = drawable.getTexture();
            texture.updateFromDrawable();

            if (fullscreenTransformation != null) {
                XForm.set(tmpXForm1, fullscreenTransformation.x, fullscreenTransformation.y, fullscreenTransformation.width, fullscreenTransformation.height);
            }
            else XForm.set(tmpXForm1, x, y, drawable.width, drawable.height);

            XForm.multiply(tmpXForm1, tmpXForm1, tmpXForm2);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture.getTextureId());
            windowMaterial.setUniformInt(windowMaterial.uniforms.texture, 0);
            windowMaterial.setUniformFloat(windowMaterial.uniforms.noAlpha, !transparent ? 1.0f : 0.0f);
            windowMaterial.setUniformFloatArray(windowMaterial.uniforms.xform, tmpXForm1);
            windowMaterial.setUniformBool(windowMaterial.uniforms.flipY, texture.isFlipY());
            windowMaterial.setUniformBool(windowMaterial.uniforms.softStretch, Texture.highQualityStretchFiltering);
            windowMaterial.setUniformVec2(windowMaterial.uniforms.texelSize, 1.0f / drawable.width, 1.0f / drawable.height);

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, quadVertices.count());
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);

            ChildDrawable childDrawable = drawable.getChildDrawable();
            if (childDrawable != null) {
                renderWindowDrawable(childDrawable.drawable, x + childDrawable.x, y + childDrawable.y, transparent, fullscreenTransformation);
            }
        }
    }

    private void renderWindows(boolean popupLayer) {
        windowMaterial.use();
        windowMaterial.setUniformVec2(windowMaterial.uniforms.viewSize, xServer.screenInfo.width, xServer.screenInfo.height);
        quadVertices.bind(windowMaterial.programId);

        try (XLock lock = xServer.lock(XServer.Lockable.DRAWABLE_MANAGER)) {
            for (RenderableWindow window : renderableWindows) {
                if (window.popup != popupLayer) continue;
                if (!window.content.isOffscreenStorage()) {
                    renderWindowDrawable(window.content, window.rootX, window.rootY, window.transparent, window.fullscreenTransformation);
                }
            }
        }

        quadVertices.disable();
    }

    /**
     * Hands a freshly rendered taskbar bitmap (surface pixels, ownership
     * transferred to the GL thread) to the compositor. Called on the UI thread.
     */
    public void setTaskbarBitmap(Bitmap bitmap, int barHeightPx, int barGuestHeight) {
        pendingTaskbarBitmap = bitmap;
        taskbarBarHeightPx = barHeightPx;
        taskbarGuestHeight = barGuestHeight;
    }

    /** Drops the host taskbar (session end); the next frame draws none. */
    public void clearTaskbar() {
        pendingTaskbarBitmap = null;
        taskbarDrawable = null;
        taskbarBarHeightPx = 0;
        taskbarGuestHeight = 0;
    }

    /**
     * Hands a freshly rendered Start-menu panel bitmap to the compositor.
     * The rectangle (x, y, width, height) is in viewport-local surface pixels;
     * a null bitmap clears the panel.
     */
    public void setStartPanelBitmap(Bitmap bitmap, int x, int y, int width, int height) {
        synchronized (startPanelLock) {
            if (pendingStartPanelBitmap != null && pendingStartPanelBitmap != bitmap) {
                pendingStartPanelBitmap.recycle();
            }
            pendingStartPanelBitmap = bitmap;
            pendingStartPanelX = x;
            pendingStartPanelY = y;
            pendingStartPanelWidthPx = width;
            pendingStartPanelHeightPx = height;
            startPanelPending = true;
        }
    }

    public void clearStartPanel() {
        synchronized (startPanelLock) {
            if (pendingStartPanelBitmap != null) {
                pendingStartPanelBitmap.recycle();
                pendingStartPanelBitmap = null;
            }
            pendingStartPanelX = 0;
            pendingStartPanelY = 0;
            pendingStartPanelWidthPx = 0;
            pendingStartPanelHeightPx = 0;
            startPanelPending = true;
        }
    }

    private void renderStartPanel() {
        boolean hasPending = false;
        Bitmap pending = null;
        synchronized (startPanelLock) {
            if (startPanelPending) {
                hasPending = true;
                startPanelPending = false;
                pending = pendingStartPanelBitmap;
                pendingStartPanelBitmap = null;
                startPanelX = pendingStartPanelX;
                startPanelY = pendingStartPanelY;
                startPanelWidthPx = pendingStartPanelWidthPx;
                startPanelHeightPx = pendingStartPanelHeightPx;
            }
        }
        if (hasPending) {
            if (pending != null) {
                try {
                    startPanelDrawable = Drawable.fromBitmap(pending);
                }
                catch (Exception ignored) {
                    startPanelDrawable = null;
                }
                finally {
                    pending.recycle();
                }
            }
            else {
                startPanelDrawable = null;
            }
        }
        Drawable drawable = startPanelDrawable;
        if (drawable == null || startPanelWidthPx <= 0 || startPanelHeightPx <= 0) return;
        float aspect = viewTransformation.aspect;
        if (aspect <= 0) return;
        float guestWidth = xServer.screenInfo.width;
        float guestHeight = xServer.screenInfo.height;
        float gx, gy, gw, gh;
        if (fullscreen) {
            float sw = Math.max(1, surfaceWidth);
            float sh = Math.max(1, surfaceHeight);
            gx = startPanelX * guestWidth / sw;
            gy = startPanelY * guestHeight / sh;
            gw = startPanelWidthPx * guestWidth / sw;
            gh = startPanelHeightPx * guestHeight / sh;
        }
        else {
            gx = startPanelX / aspect;
            gy = startPanelY / aspect;
            gw = startPanelWidthPx / aspect;
            gh = startPanelHeightPx / aspect;
        }
        if (gw <= 0 || gh <= 0) return;

        synchronized (drawable.renderLock) {
            Texture texture = drawable.getTexture();
            texture.updateFromDrawable();
            if (!texture.isAllocated()) return;

            XForm.set(tmpXForm1, gx, gy, gw, gh);
            XForm.multiply(tmpXForm1, tmpXForm1, tmpXForm2);

            windowMaterial.use();
            windowMaterial.setUniformVec2(windowMaterial.uniforms.viewSize, guestWidth, guestHeight);
            quadVertices.bind(windowMaterial.programId);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture.getTextureId());
            windowMaterial.setUniformInt(windowMaterial.uniforms.texture, 0);
            windowMaterial.setUniformFloat(windowMaterial.uniforms.noAlpha, 0.0f);
            windowMaterial.setUniformFloatArray(windowMaterial.uniforms.xform, tmpXForm1);
            windowMaterial.setUniformBool(windowMaterial.uniforms.flipY, texture.isFlipY());
            windowMaterial.setUniformBool(windowMaterial.uniforms.softStretch, false);
            windowMaterial.setUniformVec2(windowMaterial.uniforms.texelSize,
                1.0f / drawable.width, 1.0f / drawable.height);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, quadVertices.count());
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
            quadVertices.disable();
        }
    }

    // Drawn as a guest-space quad pinned to the bottom of the guest
    // viewport, after the windows and before the cursor. The bitmap was
    // rendered at surface resolution; the quad height converts it back to
    // guest pixels so the on-screen bar height stays BAR_HEIGHT_DP.
    private void renderTaskbar() {
        Bitmap pending = pendingTaskbarBitmap;
        if (pending != null) {
            pendingTaskbarBitmap = null;
            try {
                taskbarDrawable = Drawable.fromBitmap(pending);
            }
            catch (Exception ignored) {
                taskbarDrawable = null;
            }
            finally {
                pending.recycle();
            }
        }
        Drawable drawable = taskbarDrawable;
        if (drawable == null || taskbarBarHeightPx <= 0) return;

        float aspect = viewTransformation.aspect;
        if (aspect <= 0) return;
        float guestWidth = xServer.screenInfo.width;
        float guestHeight = xServer.screenInfo.height;
        float barGuestHeight = taskbarGuestHeight > 0
            ? taskbarGuestHeight : taskbarBarHeightPx / aspect;
        if (barGuestHeight <= 0 || barGuestHeight >= guestHeight) return;

        synchronized (drawable.renderLock) {
            Texture texture = drawable.getTexture();
            texture.updateFromDrawable();
            if (!texture.isAllocated()) return;

            XForm.set(tmpXForm1, 0, guestHeight - barGuestHeight, guestWidth, barGuestHeight);
            XForm.multiply(tmpXForm1, tmpXForm1, tmpXForm2);

            windowMaterial.use();
            windowMaterial.setUniformVec2(windowMaterial.uniforms.viewSize, guestWidth, guestHeight);
            quadVertices.bind(windowMaterial.programId);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture.getTextureId());
            windowMaterial.setUniformInt(windowMaterial.uniforms.texture, 0);
            windowMaterial.setUniformFloat(windowMaterial.uniforms.noAlpha, 0.0f);
            windowMaterial.setUniformFloatArray(windowMaterial.uniforms.xform, tmpXForm1);
            windowMaterial.setUniformBool(windowMaterial.uniforms.flipY, texture.isFlipY());
            windowMaterial.setUniformBool(windowMaterial.uniforms.softStretch, false);
            windowMaterial.setUniformVec2(windowMaterial.uniforms.texelSize,
                1.0f / drawable.width, 1.0f / drawable.height);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, quadVertices.count());
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
            quadVertices.disable();
        }
    }

    private void renderCursor() {
        cursorMaterial.use();
        cursorMaterial.setUniformVec2(cursorMaterial.uniforms.viewSize, xServer.screenInfo.width, xServer.screenInfo.height);
        quadVertices.bind(cursorMaterial.programId);

        try (XLock lock = xServer.lock(XServer.Lockable.DRAWABLE_MANAGER)) {
            Window pointWindow = xServer.inputDeviceManager.getPointWindow();
            Cursor cursor = pointWindow != null ? pointWindow.attributes.getCursor() : null;
            short x = xServer.pointer.getClampedX();
            short y = xServer.pointer.getClampedY();

            if (cursor != null) {
                if (cursor.isVisible()) renderCursorDrawable(cursor.cursorImage, x - cursor.hotSpotX, y - cursor.hotSpotY);
            }
            else renderCursorDrawable(rootCursorDrawable, x, y);
        }

        quadVertices.disable();
    }

    public void toggleFullscreen() {
        toggleFullscreen = true;
        xServerView.requestRender();
    }

    private Drawable createRootCursorDrawable() {
        Context context = xServerView.getContext();
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inScaled = false;
        Bitmap bitmap = BitmapFactory.decodeResource(context.getResources(), R.drawable.cursor, options);
        return Drawable.fromBitmap(bitmap);
    }

    private void updateScene() {
        try (XLock lock = xServer.lock(XServer.Lockable.WINDOW_MANAGER, XServer.Lockable.DRAWABLE_MANAGER)) {
            renderableWindows.clear();
            collectRenderableWindows(xServer.windowManager.rootWindow, xServer.windowManager.rootWindow.getX(), xServer.windowManager.rootWindow.getY());
        }
    }

    private void collectRenderableWindows(Window window, int x, int y) {
        if (!window.isRenderable()) return;
        if (window != xServer.windowManager.rootWindow && window.attributes.isViewable()) {
            Window parent = window.getParent();
            boolean transparent = window.attributes.isTransparent() || parent.attributes.isTransparent() || parent.isLayered() || window.isLayered();

            if (forceWindowsFullscreen) {
                short width = window.getWidth();
                short height = window.getHeight();
                FullscreenTransformation fullscreenTransformation = null;

                boolean inBounds = width >= ScreenInfo.MIN_WIDTH && height >= ScreenInfo.MIN_HEIGHT && width < xServer.screenInfo.width && height < xServer.screenInfo.height;
                if (window.getType() == Window.Type.NORMAL && inBounds && window.hasNoDecorations()) {
                    fullscreenTransformation = window.getFullscreenTransformation();
                    if (fullscreenTransformation == null) window.setFullscreenTransformation(fullscreenTransformation = new FullscreenTransformation(window));
                    fullscreenTransformation.update(xServer.screenInfo, window.getWidth(), window.getHeight());

                    if (parent != xServer.windowManager.rootWindow && parent.getChildCount() == 1 && parent.hasDecoration(Decoration.BORDER) && parent.hasDecoration(Decoration.TITLE)) {
                        FullscreenTransformation parentFullscreenTransformation = parent.getFullscreenTransformation();
                        if (parentFullscreenTransformation == null) parent.setFullscreenTransformation(parentFullscreenTransformation = new FullscreenTransformation(parent));
                        parentFullscreenTransformation.update(xServer.screenInfo, parent.getWidth(), parent.getHeight());

                        removeRenderableWindow(parent);
                    }
                    else parent.setFullscreenTransformation(null);
                }
                else window.setFullscreenTransformation(null);

                renderableWindows.add(new RenderableWindow(window.getContent(), x, y, transparent,
                    fullscreenTransformation, window.isPopupWindow()));
            }
            else {
                // No stretching active: drop any transform left over from a
                // previous Soft Stretch / force-fullscreen session. Rendering
                // already ignores it (null is passed to RenderableWindow),
                // but the input path (InputDeviceManager) reads
                // window.getFullscreenTransformation() directly — a stale
                // entry remaps every click through the dead stretch rect,
                // producing "ghost clicks" after Soft Stretch is disabled.
                window.setFullscreenTransformation(null);
                renderableWindows.add(new RenderableWindow(window.getContent(), x, y, transparent,
                    null, window.isPopupWindow()));
            }
        }

        for (Window child : window.getChildren()) {
            collectRenderableWindows(child, child.getX() + x, child.getY() + y);
        }
    }

    private void removeRenderableWindow(Window window) {
        for (int i = 0; i < renderableWindows.size(); i++) {
            if (renderableWindows.get(i).content == window.getContent()) {
                renderableWindows.remove(i);
                break;
            }
        }
    }

    private void updateWindowPosition(Window window) {
        for (RenderableWindow renderableWindow : renderableWindows) {
            if (renderableWindow.content == window.getContent()) {
                renderableWindow.rootX = window.getRootX();
                renderableWindow.rootY = window.getRootY();
                break;
            }
        }
    }

    public void setCursorVisible(boolean cursorVisible) {
        this.cursorVisible = cursorVisible;
        if (isNativeActive()) {
            updateScanoutCursor();
            return;
        }
        xServerView.requestRender();
    }

    public boolean isCursorVisible() {
        return cursorVisible;
    }

    public float getCursorScale() {
        return cursorScale;
    }

    public void setCursorScale(float cursorScale) {
        this.cursorScale = cursorScale;
        if (isNativeActive()) updateScanoutCursor();
    }

    public int getCursorColor() {
        return cursorBackColor;
    }

    public void setCursorColor(int cursorColor) {
        this.cursorBackColor = cursorColor;
        this.cursorForeColor = ColorUtils.calculateLuminance(cursorColor) < 0.5f ? 0xffffff : 0x000000;
    }

    public boolean isScreenOffsetYRelativeToCursor() {
        return screenOffsetYRelativeToCursor;
    }

    public void setScreenOffsetYRelativeToCursor(boolean screenOffsetYRelativeToCursor) {
        this.screenOffsetYRelativeToCursor = screenOffsetYRelativeToCursor;
        xServerView.requestRender();
    }

    public boolean isForceWindowsFullscreen() {
        return forceWindowsFullscreen;
    }

    public void setForceWindowsFullscreen(boolean forceWindowsFullscreen) {
        this.forceWindowsFullscreen = forceWindowsFullscreen;
    }

    public boolean isFullscreen() {
        return fullscreen;
    }

    public void setFullscreen(boolean fullscreen) {
        this.fullscreen = fullscreen;
        this.viewportNeedsUpdate = true;
        refreshScanoutGeometry();
    }

    /**
     * Soft Stretch behaves exactly like Fullscreen Stretched: each game
     * window is upscaled to fit the device panel (aspect-preserving, through
     * a per-window {@link FullscreenTransformation}) instead of stretching
     * the whole viewport, and high-quality texture filtering (smooth
     * magnification with mipmapped minification plus a bicubic upsampling
     * pass) is enabled on top, so the stretched image keeps detail and
     * gradient smoothness close to the original unstretched resolution.
     * Plain Fullscreen only stretches the viewport to fill the surface
     * (distorting the image whenever the guest and panel aspects differ)
     * without that quality pass.
     */
    public boolean isSoftStretch() {
        return softStretch;
    }

    public void setSoftStretch(boolean softStretch) {
        this.softStretch = softStretch;
        Texture.highQualityStretchFiltering = softStretch;
        // Route through the per-window stretch path (the same one the
        // Fullscreen Stretched container/shortcut option uses), NOT the
        // viewport fill: the viewport stays aspect-correct so the image fits
        // the screen instead of being distorted exactly like the Fullscreen
        // toggle. Remember the viewport state so disabling Soft Stretch
        // restores it.
        if (softStretch) {
            fullscreenBeforeSoftStretch = this.fullscreen;
            this.fullscreen = false;
            this.forceWindowsFullscreen = true;
        }
        else {
            this.forceWindowsFullscreen = false;
            this.fullscreen = fullscreenBeforeSoftStretch;
        }
        this.viewportNeedsUpdate = true;
        // The stretch mode is baked into the renderable-window list when it
        // is collected, so rebuild the scene for the toggle to take effect
        // immediately mid-session (this also keeps touch-coordinate mapping
        // in sync, since it follows the per-window transformation).
        refreshScene();
        refreshScanoutGeometry();
    }

    public void toggleSoftStretch() {
        setSoftStretch(!softStretch);
    }

    /** Re-collects the renderable windows on the GL thread. */
    public void refreshScene() {
        xServerView.queueEvent(this::updateScene);
        xServerView.requestRender();
    }

    public float getMagnifierZoom() {
        return magnifierZoom;
    }

    public void setMagnifierZoom(float magnifierZoom) {
        this.magnifierZoom = magnifierZoom;
        xServerView.requestRender();
    }

    public int[] getPixelsARGB(int x, int y, int width, int height, boolean flipY) {
        ByteBuffer pixelBuffer = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder());
        GLES20.glReadPixels(x, y, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixelBuffer);

        IntBuffer colors = pixelBuffer.asIntBuffer();
        int[] result = new int[width * height];
        if (flipY) {
            for (int i = 0; i < height; i++) {
                colors.position((height - i - 1) * width);
                colors.get(result, i * width, width);
            }
        }
        else colors.get(result);

        for (int i = 0; i < result.length; i++) {
            result[i] = ((result[i] & 0xff00ff00)) | ((result[i] & 0x000000ff) << 16) | ((result[i] & 0x00ff0000) >> 16);
        }
        return result;
    }

    public void takeWindowScreenshot(final Drawable drawable, final Callback<Bitmap> callback) {
        xServerView.queueEvent(() -> {
            synchronized (drawable.renderLock) {
                Texture texture = drawable.getTexture();
                texture.updateFromDrawable();

                int[] framebufferSize = ImageUtils.getScaledSize(drawable.width, drawable.height, 0, 256);

                RenderTarget renderTarget = new RenderTarget();
                renderTarget.allocateFramebuffer(framebufferSize[0], framebufferSize[1]);

                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, renderTarget.getFramebuffer());
                GLES20.glViewport(0, 0, framebufferSize[0], framebufferSize[1]);
                viewportNeedsUpdate = true;
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);

                ScreenMaterial material = new ScreenMaterial();
                material.use();
                material.setUniformBool(material.uniforms.flipY, texture.isFlipY());
                quadVertices.bind(material.programId);

                GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture.getTextureId());
                material.setUniformInt(material.uniforms.screenTexture, 0);
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, quadVertices.count());
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
                quadVertices.disable();

                int[] colors = getPixelsARGB(0, 0, framebufferSize[0], framebufferSize[1], false);
                Bitmap bitmap = Bitmap.createBitmap(colors, framebufferSize[0], framebufferSize[1], Bitmap.Config.ARGB_8888);

                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
                renderTarget.destroy();
                material.destroy();

                callback.call(bitmap);
            }
        });
        xServerView.requestRender();
    }
}
