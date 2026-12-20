package com.winlator.renderer;

import com.winlator.xserver.Drawable;

class RenderableWindow {
    final Drawable content;
    short rootX;
    short rootY;
    final boolean transparent;
    final FullscreenTransformation fullscreenTransformation;
    // True for transient guest overlays (menus/tooltips) that are drawn above
    // the host desktop bar instead of underneath it.
    final boolean popup;

    public RenderableWindow(Drawable content, int rootX, int rootY, boolean transparent,
                            FullscreenTransformation fullscreenTransformation, boolean popup) {
        this.content = content;
        this.rootX = (short)rootX;
        this.rootY = (short)rootY;
        this.transparent = transparent;
        this.fullscreenTransformation = fullscreenTransformation;
        this.popup = popup;
    }
}
