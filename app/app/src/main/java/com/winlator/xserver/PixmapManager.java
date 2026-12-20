package com.winlator.xserver;

import android.graphics.Bitmap;
import android.util.SparseArray;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public class PixmapManager extends XResourceManager {
    public final Visual visual;
    public final Visual glxVisual;
    public final Visual[] supportedVisuals;
    public final PixmapFormat[] supportedPixmapFormats;
    private final SparseArray<Pixmap> pixmaps = new SparseArray<>();

    public PixmapManager() {
        visual = new Visual(IDGenerator.generate(), true, 32, 24, 0xff0000, 0x00ff00, 0x0000ff);
        glxVisual = new Visual(IDGenerator.generate(), true, 24, 8, 0xff0000, 0x00ff00, 0x0000ff);
        supportedVisuals = new Visual[]{visual, glxVisual, new Visual(IDGenerator.generate(), false, 1, 1, 0, 0, 0)};

        supportedPixmapFormats = new PixmapFormat[] {
            new PixmapFormat(1, 1, 32),
            new PixmapFormat(24, 32, 32),
            new PixmapFormat(32, 32, 32)
        };
    }

    public Pixmap getPixmap(int id) {
        return pixmaps.get(id);
    }

    public Pixmap createPixmap(Drawable drawable) {
        if (pixmaps.indexOfKey(drawable.id) >= 0) return null;
        Pixmap pixmap = new Pixmap(drawable);
        pixmaps.put(drawable.id, pixmap);
        triggerOnCreateResourceListener(pixmap);
        return pixmap;
    }

    public void freePixmap(int id) {
        triggerOnFreeResourceListener(pixmaps.get(id));
        pixmaps.remove(id);
    }

    public Visual getVisualForDepth(byte depth) {
        if (depth == visual.depth) return visual;
        for (Visual visual : supportedVisuals) {
            if (depth == visual.depth) return visual;
        }
        return null;
    }

    public Visual getVisual(int id) {
        if (id == visual.id) return visual;
        for (Visual visual : supportedVisuals) {
            if (id == visual.id && visual.displayable) return visual;
        }
        return null;
    }

    public Bitmap getWindowIcon(Window window) {
        if (window == null) return null;
        // Prefer _NET_WM_ICON: it carries full ARGB alpha and multiple sizes.
        Bitmap icon = getNetWmIcon(window);
        if (icon != null) return icon;
        int colorPixmapId = window.getWMHintsValue(Window.WMHints.ICON_PIXMAP);
        int maskPixmapId = window.getWMHintsValue(Window.WMHints.ICON_MASK);
        Pixmap colorPixmap = colorPixmapId != 0 ? getPixmap(colorPixmapId) : null;
        Pixmap maskPixmap = maskPixmapId != 0 ? getPixmap(maskPixmapId) : null;
        return colorPixmap != null ? colorPixmap.toBitmap(maskPixmap) : null;
    }

    /**
     * Parses the EWMH {@code _NET_WM_ICON} property (an array of
     * [width, height, ARGB pixels...] entries) and picks the icon closest to
     * 48px so the taskbar gets a crisp application icon.
     */
    private Bitmap getNetWmIcon(Window window) {
        int atomId = Atom.getId("_NET_WM_ICON");
        if (atomId <= 0) atomId = Atom.internAtom("_NET_WM_ICON");
        if (atomId <= 0) return null;
        Property property = window.getProperty(atomId);
        if (property == null || property.format != Property.Format.INT_ARRAY) return null;
        try {
            ByteBuffer data = property.data.duplicate();
            data.order(ByteOrder.LITTLE_ENDIAN);
            data.rewind();
            int count = data.capacity() / 4;
            int index = 0;
            Bitmap best = null;
            int bestScore = Integer.MAX_VALUE;
            while (index + 2 <= count) {
                int width = data.getInt(index * 4);
                int height = data.getInt((index + 1) * 4);
                if (width <= 0 || height <= 0) break;
                long pixelCountLong = (long)width * (long)height;
                if (pixelCountLong > 1024L * 1024L) break;
                int pixelCount = (int)pixelCountLong;
                int pixelStart = index + 2;
                if (pixelStart + pixelCount > count) break;
                if (width <= 128 && height <= 128) {
                    int[] pixels = new int[pixelCount];
                    for (int i = 0; i < pixelCount; i++) {
                        pixels[i] = data.getInt((pixelStart + i) * 4);
                    }
                    try {
                        Bitmap bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
                        int score = Math.abs(Math.max(width, height) - 48);
                        if (score < bestScore) {
                            best = bitmap;
                            bestScore = score;
                        }
                    }
                    catch (Exception ignored) {}
                }
                index = pixelStart + pixelCount;
            }
            return best;
        }
        catch (Exception ignored) {
            return null;
        }
    }
}
