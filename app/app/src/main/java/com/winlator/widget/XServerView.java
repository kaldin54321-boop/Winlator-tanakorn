package com.winlator.widget;

import android.annotation.SuppressLint;
import android.content.Context;
import android.opengl.GLSurfaceView;
import android.view.SurfaceHolder;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.winlator.renderer.GLRenderer;
import com.winlator.xserver.XServer;

@SuppressLint("ViewConstructor")
public class XServerView extends GLSurfaceView {
    private final GLRenderer renderer;

    public XServerView(Context context, XServer xServer) {
        super(context);
        setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setEGLContextClientVersion(3);
        setEGLConfigChooser(8, 8, 8, 8, 0, 0);
        setPreserveEGLContextOnPause(true);
        renderer = new GLRenderer(this, xServer);
        setRenderer(renderer);
        setRenderMode(RENDERMODE_WHEN_DIRTY);
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        super.surfaceCreated(holder);
        // Rebuild the Native Rendering scanout SurfaceControls after a surface
        // recreation (rotation, resume); getSurfaceControl() is valid here.
        renderer.onSurfaceViewCreated();
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        // Release the native-rendering scanout SurfaceControls against the dead
        // view surface; GLRenderer.onSurfaceCreated rebuilds them when needed.
        renderer.onSurfaceDestroyed();
        super.surfaceDestroyed(holder);
    }

    public GLRenderer getRenderer() {
        return renderer;
    }
}
