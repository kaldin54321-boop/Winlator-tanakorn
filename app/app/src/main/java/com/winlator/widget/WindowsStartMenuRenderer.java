package com.winlator.widget;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.TypedValue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Canvas renderer for the Start menu panel. The panel is composited into the
 * guest framebuffer by GLRenderer (just like the taskbar) so the real guest
 * cursor moves over it and clicks are routed by guest pointer position.
 */
class WindowsStartMenuRenderer {

    static final int RESULT_OUTSIDE = -1;
    static final int RESULT_CONSUMED = 0;
    static final int ACTION_ENTRY = 1;
    static final int ACTION_BACK = 2;
    static final int ACTION_ALL_APPS = 3;
    static final int ACTION_SEARCH = 4;
    static final int ACTION_SCROLL_UP = 5;
    static final int ACTION_SCROLL_DOWN = 6;
    static final int ACTION_SHUTDOWN = 7;

    static final class Hit {
        final int result;
        final WindowsTaskbarView.Entry entry;

        Hit(int result, WindowsTaskbarView.Entry entry) {
            this.result = result;
            this.entry = entry;
        }
    }

    static final class Capture {
        final Bitmap bitmap;
        final int x;
        final int y;
        final int width;
        final int height;

        Capture(Bitmap bitmap, int x, int y, int width, int height) {
            this.bitmap = bitmap;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
        }
    }

    private static final class HitRegion {
        final RectF rect;
        final int action;
        final WindowsTaskbarView.Entry entry;

        HitRegion(RectF rect, int action, WindowsTaskbarView.Entry entry) {
            this.rect = rect;
            this.action = action;
            this.entry = entry;
        }
    }

    private static final class RowStyle {
        float rowHeight;
        float iconSize;
        float textSize;
        float subTextSize;
        int textColor;
        int subTextColor;
        int arrowColor;
        int hoverColor;
        boolean thinRows;
    }

    private final Context context;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float uiScale = 1f;

    private final List<HitRegion> hits = new ArrayList<>();
    private int hoverIndex = -1;
    private float scrollY = 0;
    private float maxScroll = 0;
    private String scrollContext = "";
    private int captureX;
    private int captureY;
    private int captureWidth;
    private int captureHeight;
    private final RectF panelBgLocal = new RectF();
    private final RectF iconDst = new RectF();
    private java.util.function.Consumer<WindowsTaskbarView.Entry> iconRequestListener;

    WindowsStartMenuRenderer(Context context) {
        this.context = context;
    }

    // ---- public API --------------------------------------------------------

    void setOnIconRequestedListener(java.util.function.Consumer<WindowsTaskbarView.Entry> listener) {
        iconRequestListener = listener;
    }

    void setUiScale(float scale) {
        if (!(scale > 0f) || Float.isNaN(scale) || Float.isInfinite(scale)) scale = 1f;
        uiScale = Math.max(0.25f, Math.min(4f, scale));
    }

    Capture render(int viewportWidthPx, int viewportHeightPx, int barHeightPx,
                   WindowsTaskbarView.Style style, String versionKey,
                   List<WindowsTaskbarView.Entry> rootEntries,
                   WindowsTaskbarView.Entry currentFolder,
                   List<WindowsTaskbarView.Entry> exeEntries,
                   String searchQuery, boolean win11AllApps,
                   boolean light11, boolean searchFocused) {
        hits.clear();
        panelBgLocal.setEmpty();
        if (viewportWidthPx <= 0 || viewportHeightPx <= 0) return null;
        String contextKey = style + "|" + (searchQuery != null ? searchQuery : "")
            + "|" + win11AllApps + "|"
            + (currentFolder != null ? System.identityHashCode(currentFolder) : 0);
        if (!contextKey.equals(scrollContext)) {
            scrollContext = contextKey;
            scrollY = 0;
            hoverIndex = -1;
        }
        int areaHeight = viewportHeightPx - barHeightPx;
        if (areaHeight <= 8) return null;
        Capture capture;
        switch (style) {
            case CLASSIC:
                capture = renderClassic(viewportWidthPx, viewportHeightPx, barHeightPx,
                    rootEntries, currentFolder, exeEntries, searchQuery, searchFocused);
                break;
            case XP:
                capture = renderXp(viewportWidthPx, viewportHeightPx, barHeightPx,
                    rootEntries, currentFolder, exeEntries, searchQuery, searchFocused);
                break;
            case AERO:
                capture = renderAero(viewportWidthPx, viewportHeightPx, barHeightPx,
                    rootEntries, currentFolder, exeEntries, searchQuery, searchFocused);
                break;
            case WIN8:
                capture = renderWin8(viewportWidthPx, viewportHeightPx, barHeightPx,
                    rootEntries, currentFolder, exeEntries, searchQuery, searchFocused);
                break;
            case WIN10:
                capture = renderWin10(viewportWidthPx, viewportHeightPx, barHeightPx,
                    rootEntries, currentFolder, exeEntries, searchQuery, searchFocused);
                break;
            case WIN11:
            default:
                capture = renderWin11(viewportWidthPx, viewportHeightPx, barHeightPx,
                    rootEntries, currentFolder, exeEntries, searchQuery, win11AllApps,
                    light11, searchFocused);
                break;
        }
        if (capture == null) return null;
        captureX = capture.x;
        captureY = capture.y;
        captureWidth = capture.width;
        captureHeight = capture.height;
        return capture;
    }

    Hit clickAt(float surfaceX, float surfaceY, boolean leftButton) {
        float x = surfaceX - captureX;
        float y = surfaceY - captureY;
        if (!panelBgLocal.isEmpty() && !panelBgLocal.contains(x, y)) {
            return new Hit(RESULT_OUTSIDE, null);
        }
        if (panelBgLocal.isEmpty()) return new Hit(RESULT_OUTSIDE, null);
        if (!leftButton) return new Hit(RESULT_CONSUMED, null);
        for (int i = hits.size() - 1; i >= 0; i--) {
            HitRegion hit = hits.get(i);
            if (hit.rect.contains(x, y)) {
                return new Hit(hit.action, hit.entry);
            }
        }
        return new Hit(RESULT_CONSUMED, null);
    }

    boolean containsPoint(float surfaceX, float surfaceY) {
        float x = surfaceX - captureX;
        float y = surfaceY - captureY;
        return !panelBgLocal.isEmpty() && panelBgLocal.contains(x, y);
    }

    boolean scrollAt(float surfaceX, float surfaceY, int direction) {
        if (!containsPoint(surfaceX, surfaceY)) return false;
        scrollBy(direction * dpf(56));
        return true;
    }

    boolean pointerMovedAt(float surfaceX, float surfaceY) {
        if (panelBgLocal.isEmpty()) return false;
        float x = surfaceX - captureX;
        float y = surfaceY - captureY;
        int newHover = -1;
        if (panelBgLocal.contains(x, y)) {
            for (int i = hits.size() - 1; i >= 0; i--) {
                if (hits.get(i).rect.contains(x, y)) {
                    newHover = i;
                    break;
                }
            }
        }
        if (newHover != hoverIndex) {
            hoverIndex = newHover;
            return true;
        }
        return false;
    }

    void resetInteraction() {
        scrollY = 0;
        hoverIndex = -1;
        scrollContext = "";
    }

    WindowsTaskbarView.Entry firstSearchResult(List<WindowsTaskbarView.Entry> root,
                                               List<WindowsTaskbarView.Entry> exeEntries,
                                               String query) {
        List<WindowsTaskbarView.Entry> results = filterResults(root, exeEntries, query);
        return results.isEmpty() ? null : results.get(0);
    }

    void scrollBy(float delta) {
        float newY = scrollY + delta;
        if (newY < 0) newY = 0;
        if (newY > maxScroll) newY = maxScroll;
        if (newY != scrollY) {
            scrollY = newY;
            hoverIndex = -1;
        }
    }

    // ---- state helpers -----------------------------------------------------

    private List<WindowsTaskbarView.Entry> filterResults(
            List<WindowsTaskbarView.Entry> root,
            List<WindowsTaskbarView.Entry> exeEntries, String query) {
        List<WindowsTaskbarView.Entry> out = new ArrayList<>();
        if (query == null || query.trim().isEmpty()) return out;
        String q = query.trim().toLowerCase(Locale.ROOT);
        Set<String> seen = new HashSet<>();
        collectMatches(root, q, out, seen);
        if (exeEntries != null) {
            for (WindowsTaskbarView.Entry entry : exeEntries) {
                if (out.size() >= 120) break;
                if (entry != null && matchesQuery(entry, q)) {
                    String key = dedupeKey(entry);
                    if (key.isEmpty() || seen.add(key)) out.add(entry);
                }
            }
        }
        return out;
    }

    private static String normalizeTarget(String target) {
        if (target == null) return "";
        return target.replace('/', '\\').trim().toLowerCase(Locale.ROOT);
    }

    private static String entryTarget(WindowsTaskbarView.Entry entry) {
        if (entry.executable != null && !entry.executable.isEmpty()) return entry.executable;
        return entry.execCommand;
    }

    private static String dedupeKey(WindowsTaskbarView.Entry entry) {
        String key = normalizeTarget(entryTarget(entry));
        if (entry.arguments != null && !entry.arguments.trim().isEmpty()) {
            key += " " + entry.arguments.trim().toLowerCase(Locale.ROOT);
        }
        return key;
    }

    private boolean matchesQuery(WindowsTaskbarView.Entry entry, String queryLower) {
        if (entry == null || entry.isFolder()) return false;
        String label = entry.label.toLowerCase(Locale.ROOT);
        if (label.contains(queryLower)) return true;
        String target = normalizeTarget(entryTarget(entry));
        if (target.isEmpty()) return false;
        int slash = Math.max(target.lastIndexOf('\\'), target.lastIndexOf('/'));
        String base = slash >= 0 ? target.substring(slash + 1) : target;
        if (base.contains(queryLower)) return true;
        int dot = base.lastIndexOf('.');
        if (dot > 0 && base.substring(0, dot).contains(queryLower)) return true;
        String normalizedQuery = queryLower.replace('/', '\\');
        return (queryLower.contains("\\") || queryLower.contains("/") || queryLower.contains(":"))
            && target.contains(normalizedQuery);
    }

    private void collectMatches(List<WindowsTaskbarView.Entry> list, String query,
                                List<WindowsTaskbarView.Entry> out, Set<String> seen) {
        if (list == null) return;
        for (WindowsTaskbarView.Entry entry : list) {
            if (entry == null) continue;
            if (entry.isFolder()) {
                collectMatches(entry.children, query, out, seen);
            }
            else if (out.size() < 120 && matchesQuery(entry, query)) {
                String key = dedupeKey(entry);
                if (key.isEmpty() || seen.add(key)) out.add(entry);
            }
        }
    }

    private boolean isSearching(String query) {
        return query != null && !query.trim().isEmpty();
    }

    private List<WindowsTaskbarView.Entry> currentItems(
            List<WindowsTaskbarView.Entry> root, WindowsTaskbarView.Entry currentFolder) {
        if (currentFolder != null && currentFolder.children != null) return currentFolder.children;
        return root != null ? root : Collections.emptyList();
    }

    private String backLabel(WindowsTaskbarView.Entry currentFolder, boolean win11AllApps,
                             WindowsTaskbarView.Style style) {
        if (currentFolder != null) return "‹  Back";
        if (style == WindowsTaskbarView.Style.WIN11 && win11AllApps) return "‹  Back to Pinned";
        return "‹  Back";
    }

    // ---- draw helpers ------------------------------------------------------

    private float dpf(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
            context.getResources().getDisplayMetrics()) * uiScale;
    }

    private float spf(float value) {
        // Use the same density-based unit as dp so system font scaling cannot
        // distort the fixed-layout Start menu across devices.
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
            context.getResources().getDisplayMetrics()) * uiScale;
    }

    private void fillRoundRect(Canvas canvas, float l, float t, float r, float b,
                               float radius, int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(color);
        canvas.drawRoundRect(l, t, r, b, radius, radius, paint);
    }

    private void strokeRoundRect(Canvas canvas, float l, float t, float r, float b,
                                 float radius, float width, int color) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setShader(null);
        paint.setStrokeWidth(width);
        paint.setColor(color);
        canvas.drawRoundRect(l, t, r, b, radius, radius, paint);
    }

    private void fillTopRoundRect(Canvas canvas, RectF rect, float radius, int color) {
        Path path = new Path();
        float[] radii = {radius, radius, radius, radius, 0, 0, 0, 0};
        path.addRoundRect(rect, radii, Path.Direction.CW);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(color);
        canvas.drawPath(path, paint);
    }

    private void fillTopRoundRectGradient(Canvas canvas, RectF rect, float radius,
                                          int topColor, int bottomColor) {
        Path path = new Path();
        float[] radii = {radius, radius, radius, radius, 0, 0, 0, 0};
        path.addRoundRect(rect, radii, Path.Direction.CW);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0, rect.top, 0, rect.bottom,
            topColor, bottomColor, Shader.TileMode.CLAMP));
        canvas.drawPath(path, paint);
        paint.setShader(null);
    }

    private void fillLinearGradient(Canvas canvas, float l, float t, float r, float b,
                                    int topColor, int bottomColor) {
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0, t, 0, b, topColor, bottomColor,
            Shader.TileMode.CLAMP));
        canvas.drawRect(l, t, r, b, paint);
        paint.setShader(null);
    }

    private String fitText(String text, float maxWidth, float sizePx, boolean bold) {
        if (text == null) return "";
        paint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        paint.setTextSize(sizePx);
        if (maxWidth <= 0) return "";
        if (paint.measureText(text) <= maxWidth) return text;
        String ellipsis = "…";
        float ellW = paint.measureText(ellipsis);
        int lo = 0, hi = text.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            if (paint.measureText(text, 0, mid) + ellW <= maxWidth) lo = mid;
            else hi = mid - 1;
        }
        return text.substring(0, lo) + ellipsis;
    }

    private void drawText(Canvas canvas, String text, float x, float baseline,
                          float sizePx, int color, boolean bold, Paint.Align align,
                          float maxWidth) {
        if (text == null) return;
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(color);
        paint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        paint.setTextSize(sizePx);
        paint.setTextAlign(align);
        if (maxWidth > 0) {
            float available = maxWidth;
            String fitted = fitText(text, available, sizePx, bold);
            paint.setTextSize(sizePx);
            paint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            paint.setTextAlign(align);
            canvas.drawText(fitted, x, baseline, paint);
        }
        else {
            canvas.drawText(text, x, baseline, paint);
        }
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setTypeface(Typeface.DEFAULT);
    }

    private float centerBaseline(float centerY, float sizePx, boolean bold) {
        paint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        paint.setTextSize(sizePx);
        Paint.FontMetrics fm = paint.getFontMetrics();
        return centerY - (fm.ascent + fm.descent) * 0.5f;
    }

    private void drawTextCentered(Canvas canvas, String text, float centerX, float centerY,
                                  float sizePx, int color, boolean bold, float maxWidth) {
        if (text == null) return;
        paint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        paint.setTextSize(sizePx);
        String fitted = maxWidth > 0 ? fitText(text, maxWidth, sizePx, bold) : text;
        paint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        paint.setTextSize(sizePx);
        Paint.FontMetrics fm = paint.getFontMetrics();
        float baseline = centerY - (fm.ascent + fm.descent) * 0.5f;
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(color);
        paint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(fitted, centerX, baseline, paint);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setTypeface(Typeface.DEFAULT);
    }

    private int tileColor(String label, boolean folder) {
        if (folder) return 0xFF2E7D9A;
        int hash = label != null ? label.hashCode() : 0;
        int[] colors = {0xFF0078D4, 0xFF107C10, 0xFF8764B8, 0xFFCA5010,
            0xFF038387, 0xFFC50F1F, 0xFF4F6BED, 0xFF8E562E, 0xFFB4009E};
        return colors[Math.abs(hash) % colors.length];
    }

    private void drawEntryIcon(Canvas canvas, WindowsTaskbarView.Entry entry,
                               float left, float top, float size) {
        if (entry == null) return;
        if (entry.isFolder()) {
            drawFolderIcon(canvas, left, top, size);
            return;
        }
        Bitmap bitmap = entry.icon;
        if (bitmap != null && !bitmap.isRecycled()) {
            int bw = bitmap.getWidth();
            int bh = bitmap.getHeight();
            if (bw > 0 && bh > 0) {
                float scale = Math.min(size / bw, size / bh);
                float dw = bw * scale;
                float dh = bh * scale;
                iconDst.set(left + (size - dw) / 2f, top + (size - dh) / 2f,
                    left + (size + dw) / 2f, top + (size + dh) / 2f);
                paint.setStyle(Paint.Style.FILL);
                paint.setShader(null);
                paint.setAlpha(255);
                paint.setFilterBitmap(true);
                canvas.drawBitmap(bitmap, null, iconDst, paint);
                paint.setFilterBitmap(false);
                return;
            }
        }
        if (!entry.iconRequested && iconRequestListener != null) {
            iconRequestListener.accept(entry);
        }
        drawAppIcon(canvas, left, top, size, entry.label);
    }

    private void drawFolderIcon(Canvas canvas, float left, float top, float size) {
        canvas.save();
        canvas.translate(left, top);
        canvas.scale(size, size);
        Path back = new Path();
        back.moveTo(0.06f, 0.24f);
        back.lineTo(0.40f, 0.24f);
        back.lineTo(0.48f, 0.33f);
        back.lineTo(0.94f, 0.33f);
        back.lineTo(0.94f, 0.86f);
        back.lineTo(0.06f, 0.86f);
        back.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(0xFFD69224);
        canvas.drawPath(back, paint);
        Path front = new Path();
        front.moveTo(0.03f, 0.38f);
        front.lineTo(0.97f, 0.38f);
        front.lineTo(0.97f, 0.88f);
        front.lineTo(0.03f, 0.88f);
        front.close();
        paint.setShader(new LinearGradient(0, 0.38f, 0, 0.88f,
            0xFFFFE08A, 0xFFE7AE3F, Shader.TileMode.CLAMP));
        canvas.drawPath(front, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(0.045f);
        paint.setColor(0xFFB57A1A);
        canvas.drawPath(front, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.restore();
    }

    private void drawAppIcon(Canvas canvas, float left, float top, float size, String label) {
        canvas.save();
        canvas.translate(left, top);
        canvas.scale(size, size);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(tileColor(label, false));
        canvas.drawRoundRect(new RectF(0.04f, 0.04f, 0.96f, 0.96f), 0.18f, 0.18f, paint);
        paint.setColor(0x33FFFFFF);
        canvas.drawRoundRect(new RectF(0.04f, 0.04f, 0.96f, 0.52f), 0.18f, 0.18f, paint);
        paint.setColor(0xFFFFFFFF);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(0.58f);
        String letter = label == null || label.isEmpty() ? "?"
            : label.substring(0, 1).toUpperCase(Locale.ROOT);
        Paint.FontMetrics fm = paint.getFontMetrics();
        float baseline = 0.5f - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(letter, 0.5f, baseline, paint);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setTypeface(Typeface.DEFAULT);
        canvas.restore();
    }

    private void drawGlyph(Canvas canvas, int glyph, float left, float top, float size, int color) {
        canvas.save();
        canvas.translate(left, top);
        canvas.scale(size, size);
        paint.setShader(null);
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(0.085f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        switch (glyph) {
            case 0: // menu
                for (int i = 0; i < 3; i++) {
                    float y = 0.22f + i * 0.28f;
                    canvas.drawLine(0.12f, y, 0.88f, y, paint);
                }
                break;
            case 1: // user
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(0.5f, 0.32f, 0.18f, paint);
                canvas.drawArc(new RectF(0.16f, 0.52f, 0.84f, 1.06f), 180, 180, true, paint);
                break;
            case 2: // document
                canvas.drawRoundRect(new RectF(0.20f, 0.10f, 0.80f, 0.90f), 0.05f, 0.05f, paint);
                for (int i = 0; i < 3; i++) {
                    float y = 0.34f + i * 0.17f;
                    canvas.drawLine(0.32f, y, 0.68f, y, paint);
                }
                break;
            case 3: // picture
                canvas.drawRoundRect(new RectF(0.12f, 0.18f, 0.88f, 0.82f), 0.05f, 0.05f, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(0.32f, 0.36f, 0.06f, paint);
                Path mountain = new Path();
                mountain.moveTo(0.16f, 0.76f);
                mountain.lineTo(0.40f, 0.50f);
                mountain.lineTo(0.58f, 0.68f);
                mountain.lineTo(0.70f, 0.56f);
                mountain.lineTo(0.84f, 0.76f);
                mountain.close();
                canvas.drawPath(mountain, paint);
                break;
            case 4: // settings
                canvas.drawCircle(0.5f, 0.5f, 0.16f, paint);
                canvas.drawCircle(0.5f, 0.5f, 0.32f, paint);
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI * i / 4.0;
                    float x1 = 0.5f + (float)Math.cos(a) * 0.35f;
                    float y1 = 0.5f + (float)Math.sin(a) * 0.35f;
                    float x2 = 0.5f + (float)Math.cos(a) * 0.45f;
                    float y2 = 0.5f + (float)Math.sin(a) * 0.45f;
                    canvas.drawLine(x1, y1, x2, y2, paint);
                }
                break;
            case 5: // power
            default:
                RectF arc = new RectF(0.18f, 0.16f, 0.82f, 0.80f);
                canvas.drawArc(arc, -55, 290, false, paint);
                canvas.drawLine(0.5f, 0.08f, 0.5f, 0.48f, paint);
                break;
        }
        canvas.restore();
        paint.setStyle(Paint.Style.FILL);
        paint.setStrokeCap(Paint.Cap.BUTT);
    }

    private void drawScrollControls(Canvas canvas, RectF area, boolean drawArrows) {
        if (maxScroll <= 0) return;
        float barW = dpf(5);
        float trackX = area.right - barW - dpf(2);
        float trackTop = area.top + dpf(2);
        float trackBottom = area.bottom - dpf(2);
        float trackH = trackBottom - trackTop;
        if (trackH <= 0) return;
        fillRoundRect(canvas, trackX, trackTop, trackX + barW, trackBottom, barW / 2f, 0x33000000);
        float thumbH = Math.max(dpf(16), trackH * (area.height() / Math.max(area.height(), area.height() + maxScroll)));
        float thumbT = trackTop + (trackH - thumbH) * (maxScroll > 0 ? scrollY / maxScroll : 0);
        fillRoundRect(canvas, trackX, thumbT, trackX + barW, thumbT + thumbH, barW / 2f, 0x88FFFFFF);
        if (drawArrows) {
            float arrowSize = dpf(11);
            RectF up = new RectF(trackX - dpf(4), trackTop, trackX + barW + dpf(4), trackTop + arrowSize);
            RectF down = new RectF(trackX - dpf(4), trackBottom - arrowSize, trackX + barW + dpf(4), trackBottom);
            hits.add(new HitRegion(up, ACTION_SCROLL_UP, null));
            hits.add(new HitRegion(down, ACTION_SCROLL_DOWN, null));
            int arrowColor = 0xCCFFFFFF;
            boolean upHover = hoverIndex == hits.size() - 2;
            boolean downHover = hoverIndex == hits.size() - 1;
            if (upHover) fillRoundRect(canvas, up.left, up.top, up.right, up.bottom, dpf(2), 0x55FFFFFF);
            if (downHover) fillRoundRect(canvas, down.left, down.top, down.right, down.bottom, dpf(2), 0x55FFFFFF);
            drawChevron(canvas, up.centerX(), up.centerY(), arrowSize * 0.32f, true, arrowColor);
            drawChevron(canvas, down.centerX(), down.centerY(), arrowSize * 0.32f, false, arrowColor);
        }
    }

    private void drawChevron(Canvas canvas, float cx, float cy, float size,
                             boolean up, int color) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setShader(null);
        paint.setColor(color);
        paint.setStrokeWidth(Math.max(dpf(1.4f), size * 0.22f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        Path p = new Path();
        if (up) {
            p.moveTo(cx - size, cy + size * 0.5f);
            p.lineTo(cx, cy - size * 0.5f);
            p.lineTo(cx + size, cy + size * 0.5f);
        }
        else {
            p.moveTo(cx - size, cy - size * 0.5f);
            p.lineTo(cx, cy + size * 0.5f);
            p.lineTo(cx + size, cy - size * 0.5f);
        }
        canvas.drawPath(p, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setStrokeCap(Paint.Cap.BUTT);
    }

    private boolean rowHovered(int hitIndex) {
        return hoverIndex == hitIndex;
    }

    private void addHit(RectF rect, int action, WindowsTaskbarView.Entry entry) {
        hits.add(new HitRegion(new RectF(rect), action, entry));
    }

    // ---- list section ------------------------------------------------------

    private float drawListSection(Canvas canvas, float x, float y, float width, float maxHeight,
                                  List<WindowsTaskbarView.Entry> items,
                                  boolean showBack, String backLabel,
                                  RowStyle style, float paddingTop) {
        int totalNodes = items.size() + (showBack ? 1 : 0);
        float desiredH = paddingTop * 2f + totalNodes * style.rowHeight;
        float sectionH = Math.min(maxHeight, Math.max(style.rowHeight + paddingTop * 2f, desiredH));
        float contentH = paddingTop * 2f + totalNodes * style.rowHeight;
        maxScroll = Math.max(0, contentH - sectionH);
        if (scrollY > maxScroll) scrollY = maxScroll;
        if (scrollY < 0) scrollY = 0;

        RectF clipRect = new RectF(x, y, x + width, y + sectionH);
        canvas.save();
        canvas.clipRect(clipRect);
        float rowY = y + paddingTop - scrollY;
        float scrollReserve = maxScroll > 0 ? dpf(13) : 0;
        float rowX = x + dpf(2);
        float rowW = width - dpf(4) - scrollReserve;

        if (totalNodes == 0) {
            drawTextCentered(canvas, "No programs", x + width / 2f, y + sectionH / 2f,
                spf(12), style.subTextColor, false, width - dpf(16));
        }

        int nodeIndex = 0;
        if (showBack) {
            RectF rect = new RectF(rowX, rowY, rowX + rowW, rowY + style.rowHeight);
            if (rect.bottom > clipRect.top && rect.top < clipRect.bottom) {
                int hitIndex = hits.size();
                if (rowHovered(hitIndex)) {
                    fillRoundRect(canvas, rect.left, rect.top + dpf(1),
                        rect.right, rect.bottom - dpf(1), dpf(3), style.hoverColor);
                }
                addHit(rect, ACTION_BACK, null);
                float textSize = spf(style.textSize);
                drawText(canvas, backLabel, rect.left + dpf(8),
                    centerBaseline(rect.centerY(), textSize, false), textSize,
                    style.textColor, false, Paint.Align.LEFT, rect.width() - dpf(16));
            }
            rowY += style.rowHeight;
            nodeIndex++;
        }

        for (WindowsTaskbarView.Entry entry : items) {
            RectF rect = new RectF(rowX, rowY, rowX + rowW, rowY + style.rowHeight);
            if (rect.bottom >= clipRect.top && rect.top <= clipRect.bottom) {
                int hitIndex = hits.size();
                boolean hovered = rowHovered(hitIndex);
                if (hovered) {
                    fillRoundRect(canvas, rect.left, rect.top + dpf(1),
                        rect.right, rect.bottom - dpf(1), dpf(3),
                        entry.isFolder() ? style.hoverColor : style.hoverColor);
                }
                addHit(rect, ACTION_ENTRY, entry);
                float iconSize = style.iconSize;
                float iconLeft = rect.left + dpf(7);
                float iconTop = rect.centerY() - iconSize / 2f;
                drawEntryIcon(canvas, entry, iconLeft, iconTop, iconSize);
                float textLeft = iconLeft + iconSize + dpf(7);
                float textRight = rect.right - dpf(6);
                if (entry.isFolder()) textRight -= dpf(12);
                boolean hasSub = entry.subtitle != null && !entry.subtitle.isEmpty();
                float labelSize = spf(style.textSize);
                if (hasSub) {
                    float labelY = rect.top + rect.height() * 0.40f;
                    drawText(canvas, entry.label, textLeft,
                        centerBaseline(labelY, labelSize, false), labelSize,
                        style.textColor, false, Paint.Align.LEFT, textRight - textLeft);
                    float subSize = spf(style.subTextSize);
                    drawText(canvas, entry.subtitle, textLeft,
                        centerBaseline(rect.top + rect.height() * 0.74f, subSize, false), subSize,
                        style.subTextColor, false, Paint.Align.LEFT, textRight - textLeft);
                }
                else {
                    drawText(canvas, entry.label, textLeft,
                        centerBaseline(rect.centerY(), labelSize, false), labelSize,
                        style.textColor, false, Paint.Align.LEFT, textRight - textLeft);
                }
                if (entry.isFolder()) {
                    drawText(canvas, "›", rect.right - dpf(10),
                        centerBaseline(rect.centerY(), spf(style.textSize + 3f), false),
                        spf(style.textSize + 3f), style.arrowColor, false, Paint.Align.RIGHT, 0);
                }
            }
            rowY += style.rowHeight;
            nodeIndex++;
        }
        canvas.restore();

        drawScrollControls(canvas, new RectF(x, y, x + width, y + sectionH), true);
        return sectionH;
    }

    // ---- grid section ------------------------------------------------------

    private float drawGridSection(Canvas canvas, float x, float y, float width, float maxHeight,
                                  List<WindowsTaskbarView.Entry> items,
                                  boolean showBack, String backLabel,
                                  int columns, float cellHeight, boolean win8Style,
                                  boolean lightTheme, int fg, int sub, int hoverColor,
                                  float backRowHeight) {
        int rows = (items.size() + columns - 1) / columns;
        float backH = showBack ? backRowHeight : 0;
        float desiredH = backH + rows * cellHeight;
        float sectionH = Math.min(maxHeight, Math.max(backRowHeight, desiredH));
        float contentH = backH + rows * cellHeight;
        maxScroll = Math.max(0, contentH - sectionH);
        if (scrollY > maxScroll) scrollY = maxScroll;
        if (scrollY < 0) scrollY = 0;
        RectF clipRect = new RectF(x, y, x + width, y + sectionH);
        canvas.save();
        canvas.clipRect(clipRect);

        float scrollReserve = maxScroll > 0 ? dpf(13) : 0;
        float contentLeft = x + dpf(2);
        float contentW = width - dpf(4) - scrollReserve;
        float cursorY = y - scrollY;

        if (showBack) {
            RectF rect = new RectF(contentLeft, cursorY, contentLeft + contentW, cursorY + backRowHeight);
            if (rect.bottom > clipRect.top && rect.top < clipRect.bottom) {
                int hitIndex = hits.size();
                if (rowHovered(hitIndex)) {
                    fillRoundRect(canvas, rect.left, rect.top + dpf(1),
                        rect.right, rect.bottom - dpf(1), dpf(3), hoverColor);
                }
                addHit(rect, ACTION_BACK, null);
                drawText(canvas, backLabel, rect.left + dpf(8),
                    centerBaseline(rect.centerY(), spf(11.5f), false), spf(11.5f),
                    fg, false, Paint.Align.LEFT, rect.width() - dpf(16));
            }
            cursorY += backRowHeight;
        }

        if (items.isEmpty()) {
            drawTextCentered(canvas, "No programs", x + width / 2f, y + sectionH / 2f,
                spf(12), sub, false, width - dpf(16));
        }

        if (win8Style) {
            float gap = dpf(3);
            float cellW = (contentW - gap * (columns - 1)) / columns;
            for (int i = 0; i < items.size(); i++) {
                int row = i / columns;
                int col = i % columns;
                float left = contentLeft + col * (cellW + gap);
                float top = cursorY + row * cellHeight + gap / 2f;
                RectF rect = new RectF(left, top, left + cellW, top + cellHeight - gap);
                if (rect.bottom >= clipRect.top && rect.top <= clipRect.bottom) {
                    int hitIndex = hits.size();
                    boolean hovered = rowHovered(hitIndex);
                    WindowsTaskbarView.Entry entry = items.get(i);
                    int color = tileColor(entry.label, entry.isFolder());
                    if (hovered) color = lighten(color, 1.18f);
                    fillRoundRect(canvas, rect.left, rect.top, rect.right, rect.bottom,
                        dpf(2), color);
                    // subtle top highlight
                    fillRoundRect(canvas, rect.left, rect.top, rect.right,
                        rect.top + rect.height() * 0.45f, dpf(2), 0x18FFFFFF);
                    addHit(rect, ACTION_ENTRY, entry);
                    float iconSize = dpf(21);
                    float iconLeft = rect.left + dpf(7);
                    float iconTop = rect.top + dpf(6);
                    drawEntryIcon(canvas, entry, iconLeft, iconTop, iconSize);
                    float labelSize = spf(10.5f);
                    drawText(canvas, entry.label, rect.left + dpf(7),
                        rect.bottom - dpf(7), labelSize, 0xFFFFFFFF, false,
                        Paint.Align.LEFT, rect.width() - dpf(14));
                }
            }
        }
        else {
            float gap = dpf(2);
            float cellW = (contentW - gap * (columns - 1)) / columns;
            float cellH = cellHeight;
            for (int i = 0; i < items.size(); i++) {
                int row = i / columns;
                int col = i % columns;
                float left = contentLeft + col * (cellW + gap);
                float top = cursorY + row * cellH + gap / 2f;
                RectF rect = new RectF(left, top, left + cellW, top + cellH - gap);
                if (rect.bottom >= clipRect.top && rect.top <= clipRect.bottom) {
                    int hitIndex = hits.size();
                    boolean hovered = rowHovered(hitIndex);
                    WindowsTaskbarView.Entry entry = items.get(i);
                    fillRoundRect(canvas, rect.left, rect.top, rect.right, rect.bottom,
                        dpf(6), hovered ? lightTheme ? 0x24000000 : 0x38FFFFFF
                            : lightTheme ? 0x0F000000 : 0x14FFFFFF);
                    addHit(rect, ACTION_ENTRY, entry);
                    float iconSize = dpf(32);
                    float iconLeft = rect.centerX() - iconSize / 2f;
                    float iconTop = rect.top + dpf(6);
                    drawEntryIcon(canvas, entry, iconLeft, iconTop, iconSize);
                    float labelSize = spf(10);
                    drawTextCentered(canvas, entry.label, rect.centerX(),
                        rect.bottom - dpf(11), labelSize, fg, false, rect.width() - dpf(8));
                }
            }
        }
        canvas.restore();
        drawScrollControls(canvas, new RectF(x, y, x + width, y + sectionH), true);
        return sectionH;
    }

    private static int lighten(int color, float factor) {
        int r = Math.min(255, (int)(Color.red(color) * factor));
        int g = Math.min(255, (int)(Color.green(color) * factor));
        int b = Math.min(255, (int)(Color.blue(color) * factor));
        return Color.rgb(r, g, b);
    }

    // ---- search field ------------------------------------------------------

    private void drawSearchField(Canvas canvas, RectF rect, String hint, String query,
                                 boolean light, boolean focused, float radius) {
        int bg = light ? 0xFFFFFFFF : 0xFF3A3A3A;
        int border = focused ? 0xFF4CC2FF : (light ? 0xFFB8B8B8 : 0xFF555555);
        int textColor = light ? 0xFF1B1B1B : 0xFFFFFFFF;
        int hintColor = light ? 0xFF8A8A8A : 0xFFA8A8A8;
        fillRoundRect(canvas, rect.left, rect.top, rect.right, rect.bottom, radius, bg);
        strokeRoundRect(canvas, rect.left, rect.top, rect.right, rect.bottom, radius,
            focused ? dpf(1.6f) : dpf(1), border);
        float iconSize = Math.min(rect.height() * 0.55f, dpf(14));
        drawSearchGlyph(canvas, rect.left + dpf(9),
            rect.centerY() - iconSize / 2f, iconSize,
            light ? 0xFF5D5D5D : 0xFFBFBFBF);
        float textLeft = rect.left + dpf(9) + iconSize + dpf(7);
        float textRight = rect.right - dpf(9);
        float size = spf(11.5f);
        String shown = query != null ? query : "";
        if (shown.isEmpty()) {
            drawText(canvas, hint, textLeft, centerBaseline(rect.centerY(), size, false),
                size, hintColor, false, Paint.Align.LEFT, textRight - textLeft);
        }
        else {
            drawText(canvas, shown, textLeft, centerBaseline(rect.centerY(), size, false),
                size, textColor, false, Paint.Align.LEFT, textRight - textLeft);
        }
        if (focused) {
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(null);
            paint.setColor(0xFF4CC2FF);
            float caretX = textLeft;
            if (!shown.isEmpty()) {
                paint.setTextSize(size);
                float measured = paint.measureText(shown);
                float maxW = textRight - textLeft;
                if (measured > maxW) measured = maxW;
                caretX = textLeft + measured + dpf(1);
                if (caretX > textRight) caretX = textRight;
            }
            canvas.drawRect(caretX, rect.top + dpf(6), caretX + dpf(1.4f),
                rect.bottom - dpf(6), paint);
        }
    }

    private void drawSearchGlyph(Canvas canvas, float left, float top, float size, int color) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setShader(null);
        paint.setStrokeWidth(Math.max(dpf(1.4f), size * 0.11f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(color);
        float r = size * 0.34f;
        canvas.drawCircle(left + r, top + r, r, paint);
        canvas.drawLine(left + r * 1.65f, top + r * 1.65f,
            left + size * 0.96f, top + size * 0.96f, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setStrokeCap(Paint.Cap.BUTT);
    }

    // ---- Classic (Windows 2000) -------------------------------------------

    private Capture renderClassic(int vpW, int vpH, int barH,
                                  List<WindowsTaskbarView.Entry> root,
                                  WindowsTaskbarView.Entry folder,
                                  List<WindowsTaskbarView.Entry> exe,
                                  String query, boolean searchFocused) {
        boolean searching = isSearching(query);
        List<WindowsTaskbarView.Entry> items = searching
            ? filterResults(root, exe, query) : currentItems(root, folder);
        boolean showBack = !searching && folder != null;
        int panelW = (int)Math.min(dpf(210), vpW * 0.30f);
        float pad = dpf(4f);
        float rowH = dpf(26f);
        float searchH = dpf(24f);
        float maxPanelH = vpH - barH - dpf(2f);
        float bottomBlock = dpf(62f);
        float listTop = pad + searchH + dpf(4f);
        float maxListH = Math.max(rowH, maxPanelH - pad - listTop - bottomBlock);
        float listTopPad = dpf(2f);
        int nodes = items.size() + (showBack ? 1 : 0);
        float listH = Math.min(maxListH,
            Math.max(rowH + listTopPad * 2f, nodes * rowH + listTopPad * 2f));
        float totalH = listTop + listH + bottomBlock + pad;
        Bitmap bmp = Bitmap.createBitmap(panelW, Math.max(1, (int)Math.ceil(totalH)), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);

        // Gray beveled body
        canvas.drawColor(0xFFC0C0C0);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dpf(2f));
        paint.setShader(null);
        paint.setColor(0xFFFFFFFF);
        canvas.drawLine(dpf(1), bmp.getHeight() - dpf(1), dpf(1), dpf(1), paint);
        canvas.drawLine(dpf(1), dpf(1), panelW - dpf(1), dpf(1), paint);
        paint.setColor(0xFF404040);
        canvas.drawLine(panelW - dpf(1), dpf(1), panelW - dpf(1), bmp.getHeight() - dpf(1), paint);
        canvas.drawLine(dpf(1), bmp.getHeight() - dpf(1), panelW - dpf(1), bmp.getHeight() - dpf(1), paint);
        paint.setStyle(Paint.Style.FILL);

        RowStyle rs = new RowStyle();
        rs.rowHeight = rowH;
        rs.iconSize = dpf(18f);
        rs.textSize = 11.5f;
        rs.subTextSize = 9f;
        rs.textColor = 0xFF000000;
        rs.subTextColor = 0xFF333333;
        rs.arrowColor = 0xFF000000;
        rs.hoverColor = 0xFFC7D8F5;
        rs.thinRows = false;

        RectF searchRect = new RectF(pad, pad, panelW - pad, pad + searchH);
        drawSearchField(canvas, searchRect, "Search apps and .exe files", query, true,
            searchFocused, dpf(2f));
        addHit(searchRect, ACTION_SEARCH, null);

        float usedListH = drawListSection(canvas, pad, listTop, panelW - pad * 2f, listH,
            items, showBack, backLabel(folder, false, WindowsTaskbarView.Style.CLASSIC),
            rs, listTopPad);

        // Separator + footer entries
        float footTop = listTop + usedListH + dpf(4f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF808080);
        canvas.drawRect(pad + dpf(2), footTop, panelW - pad - dpf(2), footTop + dpf(1), paint);
        paint.setColor(0xFFFFFFFF);
        canvas.drawRect(pad + dpf(2), footTop + dpf(1), panelW - pad - dpf(2), footTop + dpf(2), paint);
        float btnH = dpf(24f);
        float btnTop = footTop + dpf(5f);
        drawClassicBevelButton(canvas, pad + dpf(2), btnTop, panelW - pad - dpf(2), btnTop + btnH,
            "Log Off...");
        RectF shutRect = new RectF(pad + dpf(2), btnTop + btnH + dpf(2),
            panelW - pad - dpf(2), btnTop + btnH * 2 + dpf(2));
        drawClassicBevelButton(canvas, shutRect.left, shutRect.top, shutRect.right, shutRect.bottom,
            "Shut Down...");
        addHit(shutRect, ACTION_SHUTDOWN, null);

        int totalHpx = bmp.getHeight();
        panelBgLocal.set(0, 0, panelW, totalHpx);
        int x = 0;
        int y = (vpH - barH) - totalHpx;
        return new Capture(bmp, x, y, panelW, totalHpx);
    }

    private void drawClassicBevelButton(Canvas canvas, float l, float t, float r, float b, String label) {
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(0xFFC0C0C0);
        canvas.drawRect(l, t, r, b, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dpf(1f));
        paint.setColor(0xFFFFFFFF);
        canvas.drawLine(l, b, l, t, paint);
        canvas.drawLine(l, t, r, t, paint);
        paint.setColor(0xFF404040);
        canvas.drawLine(r, t, r, b, paint);
        canvas.drawLine(l, b, r, b, paint);
        float size = spf(11.5f);
        drawText(canvas, label, l + dpf(8), centerBaseline((t + b) / 2f, size, true),
            size, 0xFF000000, true, Paint.Align.LEFT, r - l - dpf(12));
    }

    // ---- Windows XP --------------------------------------------------------

    private Capture renderXp(int vpW, int vpH, int barH,
                             List<WindowsTaskbarView.Entry> root,
                             WindowsTaskbarView.Entry folder,
                             List<WindowsTaskbarView.Entry> exe,
                             String query, boolean searchFocused) {
        boolean searching = isSearching(query);
        List<WindowsTaskbarView.Entry> items = searching
            ? filterResults(root, exe, query) : currentItems(root, folder);
        boolean showBack = !searching && folder != null;
        int panelW = (int)Math.min(dpf(430), vpW * 0.47f);
        float pad = dpf(3f);
        float headerH = dpf(34f);
        float footerH = dpf(27f);
        float maxPanelH = vpH - barH - dpf(2f);
        float maxContentH = Math.max(dpf(100f), maxPanelH - pad * 2f - headerH - footerH);
        float rowH = dpf(26f);
        float listPad = dpf(3f);
        float searchH = dpf(24f);
        float searchGap = dpf(4f);
        int nodes = items.size() + (showBack ? 1 : 0);
        float desiredList = Math.max(rowH, nodes * rowH + listPad * 2f);
        float rightColW = Math.max(dpf(112f), panelW * 0.36f);
        float linksH = dpf(8f) * 2f + dpf(20f) * 8f + dpf(4f);
        float leftDesired = dpf(4f) + searchH + searchGap + desiredList + dpf(3f);
        float contentH = Math.min(maxContentH,
            Math.max(Math.max(leftDesired, linksH), dpf(180f)));
        float totalH = pad + headerH + contentH + footerH + pad;
        Bitmap bmp = Bitmap.createBitmap(panelW, Math.max(1, (int)Math.ceil(totalH)), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        RectF body = new RectF(0, 0, panelW, bmp.getHeight());
        fillTopRoundRectGradient(canvas, body, dpf(8f), 0xFF245EDB, 0xFF1941A5);
        // Authentic XP Luna glossy blue header band.
        fillLinearGradient(canvas, 0, 0, panelW, pad + headerH + dpf(10f),
            0xFF3D8CEB, 0xFF225BD5);
        strokeRoundRect(canvas, dpf(0.8f), dpf(0.8f), panelW - dpf(0.8f), bmp.getHeight() - dpf(0.8f),
            dpf(8f), dpf(1.2f), 0xAA5B8CE8);

        // Header
        float avatar = dpf(25f);
        float ax = pad + dpf(8f);
        float ay = pad + (headerH - avatar) / 2f;
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0, ay, 0, ay + avatar, 0xFFFFB558, 0xFFE07A1F,
            Shader.TileMode.CLAMP));
        canvas.drawCircle(ax + avatar / 2f, ay + avatar / 2f, avatar / 2f, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dpf(1.5f));
        paint.setColor(0xFFFFFFFF);
        canvas.drawCircle(ax + avatar / 2f, ay + avatar / 2f, avatar / 2f - dpf(0.8f), paint);
        paint.setStyle(Paint.Style.FILL);
        drawTextCentered(canvas, "U", ax + avatar / 2f, ay + avatar / 2f, spf(13f), 0xFFFFFFFF, true, 0);
        drawText(canvas, "User", ax + avatar + dpf(8f),
            centerBaseline(pad + headerH / 2f, spf(13f), true), spf(13f), 0xFFFFFFFF, true,
            Paint.Align.LEFT, rightColW - dpf(4f));
        drawText(canvas, "Windows XP", panelW - pad - dpf(10f),
            centerBaseline(pad + headerH / 2f, spf(10f), false), spf(10f), 0xCCFFFFFF, false,
            Paint.Align.RIGHT, 0);

        // Columns
        float contentTop = pad + headerH;
        float leftX = pad + dpf(2f);
        float leftW = panelW - pad * 2f - dpf(4f) - rightColW - dpf(3f);
        fillRoundRect(canvas, leftX, contentTop, leftX + leftW, contentTop + contentH, dpf(1f), 0xFFFFFFFF);
        float rightX = leftX + leftW + dpf(3f);
        fillRoundRect(canvas, rightX, contentTop, rightX + rightColW, contentTop + contentH,
            dpf(1f), 0xFFD3E5FA);

        RowStyle rs = new RowStyle();
        rs.rowHeight = rowH;
        rs.iconSize = dpf(18f);
        rs.textSize = 11.5f;
        rs.subTextSize = 9f;
        rs.textColor = 0xFF1A1A1A;
        rs.subTextColor = 0xFF555555;
        rs.arrowColor = 0xFF1A4F8A;
        rs.hoverColor = 0xFFDCEEFF;
        RectF searchRect = new RectF(leftX + dpf(4f), contentTop + dpf(4f),
            leftX + leftW - dpf(4f), contentTop + dpf(4f) + searchH);
        drawSearchField(canvas, searchRect, "Search apps and .exe files", query, true,
            searchFocused, dpf(1f));
        addHit(searchRect, ACTION_SEARCH, null);
        float listTop = contentTop + dpf(4f) + searchH + searchGap;
        float listMaxH = Math.max(rowH, contentTop + contentH - listTop - dpf(3f));
        drawListSection(canvas, leftX + dpf(2f), listTop, leftW - dpf(4f),
            listMaxH, items, showBack,
            backLabel(folder, false, WindowsTaskbarView.Style.XP), rs, dpf(3f));

        String[] links = {"My Documents", "My Pictures", "My Music", "My Computer",
            "Control Panel", "Help and Support", "Search", "Run..."};
        float linkY = contentTop + dpf(8f);
        for (int i = 0; i < links.length; i++) {
            drawText(canvas, links[i], rightX + dpf(10f),
                centerBaseline(linkY + dpf(10f), spf(11f), false), spf(11f),
                0xFF1A4F8A, false, Paint.Align.LEFT, rightColW - dpf(16f));
            linkY += dpf(20f);
            if (i == 3) {
                paint.setColor(0xFFB5CBEA);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawRect(rightX + dpf(8f), linkY, rightX + rightColW - dpf(8f), linkY + dpf(1), paint);
                linkY += dpf(4f);
            }
        }

        // Footer bar and buttons (blue Luna bar with orange/gold Log Off and
        // orange/red Turn Off Computer, matching the original Windows XP menu).
        float footTop = pad + headerH + contentH;
        fillLinearGradient(canvas, pad, footTop, panelW - pad, bmp.getHeight() - pad,
            0xFF2A6EDF, 0xFF1744B6);
        // subtle glossy line near the top of the footer bar
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(0x33FFFFFF);
        canvas.drawRect(pad, footTop, panelW - pad, footTop + dpf(1.2f), paint);
        float btnH = dpf(19f);
        float turnW = dpf(118f);
        float logW = dpf(56f);
        float rightEdge = panelW - pad - dpf(6f);
        float btnY = footTop + (footerH - btnH) / 2f;
        RectF turnOffRect = new RectF(rightEdge - turnW, btnY, rightEdge, btnY + btnH);
        drawXpFooterButton(canvas, turnOffRect.left, turnOffRect.top,
            turnOffRect.right, turnOffRect.bottom, "Turn Off Computer");
        addHit(turnOffRect, ACTION_SHUTDOWN, null);
        drawXpFooterButton(canvas, rightEdge - turnW - dpf(5f) - logW, btnY,
            rightEdge - turnW - dpf(5f), btnY + btnH, "Log Off");

        int totalHpx = bmp.getHeight();
        panelBgLocal.set(0, 0, panelW, totalHpx);
        return new Capture(bmp, 0, (vpH - barH) - totalHpx, panelW, totalHpx);
    }

    private void drawXpFooterButton(Canvas canvas, float l, float t, float r, float b, String label) {
        boolean turnOff = label != null && label.startsWith("Turn Off");
        int topColor;
        int bottomColor;
        int borderColor;
        if (turnOff) {
            // Original XP Turn Off Computer button: bright orange-red gradient.
            topColor = 0xFFF27649;
            bottomColor = 0xFFD04015;
            borderColor = 0xFFFFC09C;
        }
        else {
            // Original XP Log Off button: gold-orange gradient.
            topColor = 0xFFF9BE55;
            bottomColor = 0xFFE58A12;
            borderColor = 0xFFFFE1A3;
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0, t, 0, b, topColor, bottomColor,
            Shader.TileMode.CLAMP));
        canvas.drawRoundRect(l, t, r, b, dpf(4f), dpf(4f), paint);
        paint.setShader(null);
        // glossy top highlight
        fillRoundRect(canvas, l + dpf(1), t + dpf(1), r - dpf(1),
            t + (b - t) * 0.45f, dpf(3.5f), 0x55FFFFFF);
        strokeRoundRect(canvas, l, t, r, b, dpf(4f), dpf(1.1f), borderColor);
        drawTextCentered(canvas, label, (l + r) / 2f, (t + b) / 2f + dpf(0.7f),
            spf(10.5f), 0x66000000, true, r - l - dpf(8f));
        drawTextCentered(canvas, label, (l + r) / 2f, (t + b) / 2f,
            spf(10.5f), 0xFFFFFFFF, true, r - l - dpf(8f));
    }

    // ---- Vista / 7 Aero ----------------------------------------------------

    private Capture renderAero(int vpW, int vpH, int barH,
                               List<WindowsTaskbarView.Entry> root,
                               WindowsTaskbarView.Entry folder,
                               List<WindowsTaskbarView.Entry> exe,
                               String query, boolean searchFocused) {
        boolean searching = isSearching(query);
        List<WindowsTaskbarView.Entry> items = searching
            ? filterResults(root, exe, query) : currentItems(root, folder);
        boolean showBack = !searching && folder != null;
        int panelW = (int)Math.min(dpf(430), vpW * 0.47f);
        float pad = dpf(5f);
        float maxPanelH = vpH - barH - dpf(2f);
        float contentMaxH = Math.max(dpf(120f), maxPanelH - pad * 2f - dpf(2f));
        float rightColW = Math.max(dpf(110f), panelW * 0.34f);
        float searchH = dpf(27f);
        float rowH = searching ? dpf(33f) : dpf(26f);
        float listPad = dpf(3f);
        int nodes = items.size() + (showBack ? 1 : 0);
        float desiredList = Math.max(rowH, nodes * rowH + listPad * 2f);
        float rightMinH = dpf(8f) * 2f + dpf(21f) * 7f + dpf(30f) + dpf(24f);
        float contentH = Math.min(contentMaxH, Math.max(
            Math.max(desiredList + searchH + dpf(5f), rightMinH), dpf(170f)));
        float leftH = contentH;
        float listH = Math.max(dpf(62f), leftH - searchH - dpf(5f));
        float totalH = pad + contentH + pad;
        Bitmap bmp = Bitmap.createBitmap(panelW, Math.max(1, (int)Math.ceil(totalH)), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        RectF body = new RectF(0, 0, panelW, bmp.getHeight());
        fillTopRoundRectGradient(canvas, body, dpf(8f), 0xF2141414, 0xF21C1C1C);
        strokeRoundRect(canvas, dpf(0.7f), dpf(0.7f), panelW - dpf(0.7f), bmp.getHeight() - dpf(0.7f),
            dpf(8f), dpf(1.2f), 0x55FFFFFF);
        // faint glass highlight top
        fillTopRoundRect(canvas, new RectF(dpf(2), dpf(2), panelW - dpf(2), dpf(18)),
            dpf(7f), 0x18FFFFFF);

        float leftX = pad;
        float leftTop = pad;
        float leftW = panelW - pad * 2f - rightColW - dpf(4f);
        fillRoundRect(canvas, leftX, leftTop, leftX + leftW, leftTop + leftH, dpf(2f), 0xFFFFFFFF);
        float rightX = leftX + leftW + dpf(4f);

        RowStyle rs = new RowStyle();
        rs.rowHeight = rowH;
        rs.iconSize = dpf(18f);
        rs.textSize = 11.5f;
        rs.subTextSize = 8.5f;
        rs.textColor = 0xFF1A1A1A;
        rs.subTextColor = 0xFF666666;
        rs.arrowColor = 0xFF555555;
        rs.hoverColor = 0xFFE5F1FB;
        drawListSection(canvas, leftX + dpf(2f), leftTop + dpf(2f), leftW - dpf(4f),
            listH - dpf(2f), items, showBack,
            backLabel(folder, false, WindowsTaskbarView.Style.AERO), rs, dpf(3f));

        // Search box pinned bottom of left pane
        RectF searchRect = new RectF(leftX + dpf(5f), leftTop + leftH - searchH - dpf(4f),
            leftX + leftW - dpf(5f), leftTop + leftH - dpf(4f));
        drawSearchField(canvas, searchRect, "Start search", query, true, searchFocused, dpf(0f));
        addHit(searchRect, ACTION_SEARCH, null);

        // Right column
        float rightTop = pad + dpf(5f);
        drawText(canvas, "User", rightX + dpf(8f),
            centerBaseline(rightTop + dpf(8f), spf(12.5f), true), spf(12.5f),
            0xFFFFFFFF, true, Paint.Align.LEFT, rightColW - dpf(10f));
        rightTop += dpf(25f);
        String[] links = {"Documents", "Pictures", "Music", "Games", "Computer",
            "Control Panel", "Help and Support"};
        for (String link : links) {
            drawText(canvas, link, rightX + dpf(8f),
                centerBaseline(rightTop + dpf(8f), spf(11f), false), spf(11f),
                0xFFFFFFFF, false, Paint.Align.LEFT, rightColW - dpf(12f));
            rightTop += dpf(21f);
        }
        rightTop += dpf(6f);
        RectF shutRect = new RectF(rightX + dpf(6f), rightTop,
            rightX + rightColW - dpf(6f), rightTop + dpf(26f));
        fillRoundRect(canvas, shutRect.left, shutRect.top, shutRect.right, shutRect.bottom,
            dpf(3f), 0x33FFFFFF);
        strokeRoundRect(canvas, shutRect.left, shutRect.top, shutRect.right, shutRect.bottom,
            dpf(3f), dpf(1f), 0x66FFFFFF);
        drawTextCentered(canvas, "Shut down", shutRect.centerX(), shutRect.centerY(),
            spf(11f), 0xFFFFFFFF, false, shutRect.width() - dpf(8f));
        addHit(shutRect, ACTION_SHUTDOWN, null);

        int totalHpx = bmp.getHeight();
        panelBgLocal.set(0, 0, panelW, totalHpx);
        return new Capture(bmp, 0, (vpH - barH) - totalHpx, panelW, totalHpx);
    }

    // ---- Windows 8 / 8.1 ---------------------------------------------------

    private Capture renderWin8(int vpW, int vpH, int barH,
                               List<WindowsTaskbarView.Entry> root,
                               WindowsTaskbarView.Entry folder,
                               List<WindowsTaskbarView.Entry> exe,
                               String query, boolean searchFocused) {
        boolean searching = isSearching(query);
        List<WindowsTaskbarView.Entry> items = searching
            ? filterResults(root, exe, query) : currentItems(root, folder);
        boolean showBack = !searching && folder != null;
        int panelW = (int)Math.min(dpf(600), vpW * 0.62f);
        float pad = dpf(11f);
        float headerH = dpf(25f);
        float searchH = dpf(25f);
        float searchTop = pad + headerH + dpf(4f);
        float contentTop = searchTop + searchH + dpf(6f);
        float maxPanelH = vpH - barH - dpf(3f);
        float maxContentH = Math.max(dpf(70f),
            maxPanelH - pad - contentTop);
        int columns = 4;
        float gap = dpf(3f);
        float cellW = (panelW - pad * 2f - gap * (columns - 1)) / columns;
        // Win8 tiles are roughly square-ish wide tiles.
        float cellH = Math.min(dpf(62f), Math.max(dpf(44f), cellW * 0.78f));
        float backH = dpf(27f);
        float rowH = dpf(33f);
        float contentH;
        if (searching) {
            int nodes = items.size();
            float desired = Math.max(rowH, nodes * rowH + dpf(6f));
            contentH = Math.min(maxContentH, desired);
        }
        else {
            int rows = (items.size() + columns - 1) / columns;
            float desiredH = (showBack ? backH : 0) + rows * cellH;
            contentH = Math.min(maxContentH, Math.max(Math.min(maxContentH, dpf(155f)),
                Math.max(showBack ? backH : 0, desiredH)));
        }
        float totalH = contentTop + contentH + pad;
        Bitmap bmp = Bitmap.createBitmap(panelW, Math.max(1, (int)Math.ceil(totalH)), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        fillLinearGradient(canvas, 0, 0, panelW, bmp.getHeight(), 0xFF16465F, 0xFF0B2230);
        strokeRoundRect(canvas, dpf(0.6f), dpf(0.6f), panelW - dpf(0.6f), bmp.getHeight() - dpf(0.6f),
            dpf(0), dpf(1f), 0x33FFFFFF);

        String title = searching ? "Search results" : (folder != null ? folder.label : "Start");
        float powerSize = dpf(15f);
        RectF powerRect = new RectF(panelW - pad - dpf(28f), pad - dpf(2f),
            panelW - pad, pad + headerH + dpf(2f));
        drawText(canvas, title, pad, centerBaseline(pad + headerH / 2f, spf(15f), true),
            spf(15f), 0xFFFFFFFF, true, Paint.Align.LEFT,
            powerRect.left - pad - dpf(8f));
        int powerHit = hits.size();
        addHit(powerRect, ACTION_SHUTDOWN, null);
        if (rowHovered(powerHit)) {
            fillRoundRect(canvas, powerRect.left, powerRect.top, powerRect.right,
                powerRect.bottom, dpf(3f), 0x33FFFFFF);
        }
        drawGlyph(canvas, 5, powerRect.centerX() - powerSize / 2f,
            powerRect.centerY() - powerSize / 2f, powerSize, 0xFFFFFFFF);

        RectF searchRect = new RectF(pad, searchTop, panelW - pad, searchTop + searchH);
        drawSearchField(canvas, searchRect, "Search apps and .exe files", query, false,
            searchFocused, dpf(2f));
        addHit(searchRect, ACTION_SEARCH, null);

        if (searching) {
            RowStyle rs = new RowStyle();
            rs.rowHeight = rowH;
            rs.iconSize = dpf(19f);
            rs.textSize = 11.5f;
            rs.subTextSize = 8.5f;
            rs.textColor = 0xFFFFFFFF;
            rs.subTextColor = 0xFFD4E2EA;
            rs.arrowColor = 0xFFFFFFFF;
            rs.hoverColor = 0x33FFFFFF;
            drawListSection(canvas, pad, contentTop, panelW - pad * 2f, contentH,
                items, false, "", rs, dpf(3f));
        }
        else {
            drawGridSection(canvas, pad, contentTop, panelW - pad * 2f, contentH,
                items, showBack, backLabel(folder, false, WindowsTaskbarView.Style.WIN8),
                columns, cellH, true, false, 0xFFFFFFFF, 0xFFD4E2EA, 0x33FFFFFF, backH);
        }

        int totalHpx = bmp.getHeight();
        panelBgLocal.set(0, 0, panelW, totalHpx);
        int x = (vpW - panelW) / 2;
        return new Capture(bmp, x, (vpH - barH) - totalHpx, panelW, totalHpx);
    }

    // ---- Windows 10 --------------------------------------------------------

    private Capture renderWin10(int vpW, int vpH, int barH,
                                List<WindowsTaskbarView.Entry> root,
                                WindowsTaskbarView.Entry folder,
                                List<WindowsTaskbarView.Entry> exe,
                                String query, boolean searchFocused) {
        boolean searching = isSearching(query);
        List<WindowsTaskbarView.Entry> items = searching
            ? filterResults(root, exe, query) : currentItems(root, folder);
        boolean showBack = !searching && folder != null;
        int panelW = (int)Math.min(dpf(410), vpW * 0.43f);
        float pad = dpf(2f);
        float searchH = dpf(26f);
        float searchTop = dpf(7f);
        float searchMarginX = dpf(6f);
        float headerH = dpf(23f);
        float maxPanelH = vpH - barH - dpf(2f);
        float railW = dpf(34f);
        float rightPad = dpf(4f);
        float listTopPad = dpf(2f);
        float rowH = searching ? dpf(34f) : dpf(28f);
        int nodes = items.size() + (showBack ? 1 : 0);
        float maxListH = Math.max(rowH, maxPanelH - pad * 2f - searchTop - searchH - dpf(6f) - headerH - dpf(4f));
        float listH = Math.min(maxListH,
            Math.max(rowH + listTopPad * 2f, nodes * rowH + listTopPad * 2f));
        float totalH = pad + searchTop + searchH + dpf(6f) + headerH + listH + dpf(4f) + pad;
        Bitmap bmp = Bitmap.createBitmap(panelW, Math.max(1, (int)Math.ceil(totalH)), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        fillLinearGradient(canvas, 0, 0, panelW, bmp.getHeight(), 0xF22B2B2B, 0xF21F1F1F);
        strokeRoundRect(canvas, dpf(0.5f), dpf(0.5f), panelW - dpf(0.5f), bmp.getHeight() - dpf(0.5f),
            dpf(0), dpf(1f), 0xFF444444);

        // Left rail starts under the search bar
        float railTop = pad + searchTop + searchH + dpf(2f);
        float railBottom = bmp.getHeight() - pad;
        fillRoundRect(canvas, pad + dpf(2f), railTop, pad + dpf(2f) + railW, railBottom,
            dpf(0f), 0xFF1B1B1B);

        RectF searchRect = new RectF(pad + searchMarginX, pad + searchTop,
            panelW - pad - searchMarginX, pad + searchTop + searchH);
        drawSearchField(canvas, searchRect, "Search apps and .exe files", query, false,
            searchFocused, dpf(2f));
        addHit(searchRect, ACTION_SEARCH, null);

        float rightX = pad + dpf(2f) + railW + dpf(5f);
        float rightW = panelW - rightX - pad - rightPad;
        float headerTop = pad + searchTop + searchH + dpf(8f);
        String header = searching ? "Search results"
            : (folder != null ? folder.label : "All apps");
        drawText(canvas, header, rightX + dpf(4f),
            centerBaseline(headerTop + headerH / 2f, spf(11.5f), true), spf(11.5f),
            0xFFF2F2F2, true, Paint.Align.LEFT, rightW - dpf(8f));

        RowStyle rs = new RowStyle();
        rs.rowHeight = rowH;
        rs.iconSize = dpf(19f);
        rs.textSize = 11.5f;
        rs.subTextSize = 8.5f;
        rs.textColor = 0xFFFFFFFF;
        rs.subTextColor = 0xFFB8B8B8;
        rs.arrowColor = 0xFFCCCCCC;
        rs.hoverColor = 0xFF3A3A3A;
        float listTop = headerTop + headerH;
        drawListSection(canvas, rightX, listTop, rightW, listH, items, showBack,
            backLabel(folder, false, WindowsTaskbarView.Style.WIN10), rs, listTopPad);

        // Rail glyphs
        float gx = pad + dpf(2f) + (railW - dpf(16f)) / 2f;
        float gy = railTop + dpf(9f);
        int[] glyphs = {0, 1, 2, 3, 4};
        for (int g : glyphs) {
            drawGlyph(canvas, g, gx, gy, dpf(16f), 0xFFE6E6E6);
            gy += dpf(26f);
        }
        RectF powerRect = new RectF(pad + dpf(2f), railBottom - dpf(32f),
            pad + dpf(2f) + railW, railBottom);
        int powerHit = hits.size();
        addHit(powerRect, ACTION_SHUTDOWN, null);
        if (rowHovered(powerHit)) {
            fillRoundRect(canvas, powerRect.left + dpf(3f), powerRect.top + dpf(2f),
                powerRect.right - dpf(3f), powerRect.bottom - dpf(2f), dpf(4f), 0xFF3A3A3A);
        }
        drawGlyph(canvas, 5, powerRect.centerX() - dpf(8f),
            powerRect.centerY() - dpf(8f), dpf(16f), 0xFFE6E6E6);

        int totalHpx = bmp.getHeight();
        panelBgLocal.set(0, 0, panelW, totalHpx);
        return new Capture(bmp, 0, (vpH - barH) - totalHpx, panelW, totalHpx);
    }

    // ---- Windows 11 --------------------------------------------------------

    private Capture renderWin11(int vpW, int vpH, int barH,
                                List<WindowsTaskbarView.Entry> root,
                                WindowsTaskbarView.Entry folder,
                                List<WindowsTaskbarView.Entry> exe,
                                String query, boolean win11AllApps,
                                boolean light, boolean searchFocused) {
        boolean searching = isSearching(query);
        boolean showBack = !searching && (folder != null || win11AllApps);
        boolean listMode = searching || win11AllApps;
        List<WindowsTaskbarView.Entry> items;
        if (searching) items = filterResults(root, exe, query);
        else if (win11AllApps) items = currentItems(root, null);
        else items = currentItems(root, folder);

        int panelW = (int)Math.min(dpf(520), vpW * 0.52f);
        float pad = dpf(12f);
        float gapBottom = dpf(8f);
        float maxPanelH = vpH - barH - dpf(2f);
        float searchH = dpf(29f);
        float headerH = dpf(21f);
        float footerH = dpf(24f);
        float dividerBlock = dpf(13f);
        boolean showAllApps = !searching && !win11AllApps && folder == null;
        float allAppsH = showAllApps ? dpf(24f) : 0;
        float maxContentH = Math.max(dpf(70f),
            maxPanelH - gapBottom - pad * 2f - searchH - dpf(9f) - headerH - dividerBlock - footerH - allAppsH);
        float rowH = dpf(31f);
        int columns = 4;
        float cellH = dpf(58f);
        float backH = dpf(27f);
        float contentH;
        if (listMode) {
            int nodes = items.size() + (showBack ? 1 : 0);
            contentH = Math.min(maxContentH,
                Math.max(rowH + dpf(4f), nodes * rowH + dpf(4f)));
        }
        else {
            int rows = (items.size() + columns - 1) / columns;
            float desired = (showBack ? backH : 0) + rows * cellH;
            contentH = Math.min(maxContentH,
                Math.max(Math.min(maxContentH, dpf(120f)), Math.max(showBack ? backH : 0, desired)));
        }
        float panelContentH = pad + searchH + dpf(9f) + headerH + contentH
            + allAppsH + dividerBlock + footerH + pad;
        float totalH = panelContentH + gapBottom;
        Bitmap bmp = Bitmap.createBitmap(panelW, Math.max(1, (int)Math.ceil(totalH)), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int bg = light ? 0xFFF3F3F3 : 0xFF202020;
        int fg = light ? 0xFF1B1B1B : 0xFFFFFFFF;
        int sub = light ? 0xFF5D5D5D : 0xFFCCCCCC;
        int border = light ? 0xFFD8D8D8 : 0xFF3A3A3A;
        fillRoundRect(canvas, 0, 0, panelW, panelContentH, dpf(10f), bg);
        strokeRoundRect(canvas, dpf(0.6f), dpf(0.6f), panelW - dpf(0.6f),
            panelContentH - dpf(0.6f), dpf(10f), dpf(1f), border);

        RectF searchRect = new RectF(pad, pad, panelW - pad, pad + searchH);
        drawSearchField(canvas, searchRect, "Search for apps and .exe files", query,
            light, searchFocused, searchH / 2f);
        addHit(searchRect, ACTION_SEARCH, null);

        float headerTop = pad + searchH + dpf(9f);
        String header = searching ? "Search results"
            : (win11AllApps ? "All apps"
            : (folder != null ? folder.label : "Pinned"));
        drawText(canvas, header, pad + dpf(2f),
            centerBaseline(headerTop + headerH / 2f, spf(12.5f), true), spf(12.5f),
            fg, true, Paint.Align.LEFT, panelW - pad * 2f);

        float contentTop = headerTop + headerH;
        if (listMode) {
            RowStyle rs = new RowStyle();
            rs.rowHeight = rowH;
            rs.iconSize = dpf(19f);
            rs.textSize = 11.5f;
            rs.subTextSize = 8.5f;
            rs.textColor = fg;
            rs.subTextColor = sub;
            rs.arrowColor = sub;
            rs.hoverColor = light ? 0x14000000 : 0x22FFFFFF;
            drawListSection(canvas, pad, contentTop, panelW - pad * 2f, contentH, items,
                showBack, backLabel(win11AllApps ? null : folder, win11AllApps,
                    WindowsTaskbarView.Style.WIN11), rs, dpf(2f));
        }
        else {
            drawGridSection(canvas, pad, contentTop, panelW - pad * 2f, contentH, items,
                showBack, backLabel(folder, false, WindowsTaskbarView.Style.WIN11),
                columns, cellH, false, light, fg, sub,
                light ? 0x24000000 : 0x38FFFFFF, backH);
        }

        float afterContent = contentTop + contentH;
        if (showAllApps) {
            RectF allAppsRect = new RectF(pad, afterContent + dpf(3f), panelW - pad,
                afterContent + dpf(3f) + allAppsH);
            int hitIndex = hits.size();
            if (rowHovered(hitIndex)) {
                fillRoundRect(canvas, allAppsRect.left, allAppsRect.top,
                    allAppsRect.right, allAppsRect.bottom, dpf(4f),
                    light ? 0x14000000 : 0x22FFFFFF);
            }
            addHit(allAppsRect, ACTION_ALL_APPS, null);
            drawText(canvas, "All apps  ›", allAppsRect.left + dpf(8f),
                centerBaseline(allAppsRect.centerY(), spf(11.5f), false), spf(11.5f),
                fg, false, Paint.Align.LEFT, allAppsRect.width() - dpf(16f));
        }

        float dividerY = contentTop + contentH + allAppsH + dpf(3f);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(light ? 0xFFE0E0E0 : 0xFF3A3A3A);
        canvas.drawRect(pad + dpf(2f), dividerY, panelW - pad - dpf(2f), dividerY + dpf(1f), paint);

        float footerCenter = dividerY + dividerBlock / 2f + footerH / 2f;
        float avatar = dpf(23f);
        float ax = pad + dpf(4f);
        float ay = footerCenter - avatar / 2f;
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(light ? 0xFF0078D4 : 0xFFB8D8F5);
        canvas.drawCircle(ax + avatar / 2f, ay + avatar / 2f, avatar / 2f, paint);
        drawTextCentered(canvas, "U", ax + avatar / 2f, ay + avatar / 2f,
            spf(10.5f), light ? 0xFFFFFFFF : 0xFF202020, true, 0);
        drawText(canvas, "User", ax + avatar + dpf(7f),
            centerBaseline(footerCenter, spf(11.5f), false), spf(11.5f), fg, false,
            Paint.Align.LEFT, panelW - pad * 2f - avatar - dpf(42f));
        RectF powerRect = new RectF(panelW - pad - dpf(32f), footerCenter - dpf(15f),
            panelW - pad, footerCenter + dpf(15f));
        int powerHit = hits.size();
        addHit(powerRect, ACTION_SHUTDOWN, null);
        if (rowHovered(powerHit)) {
            fillRoundRect(canvas, powerRect.left, powerRect.top, powerRect.right,
                powerRect.bottom, dpf(4f), light ? 0x14000000 : 0x22FFFFFF);
        }
        drawGlyph(canvas, 5, powerRect.centerX() - dpf(8f), footerCenter - dpf(8f),
            dpf(16f), fg);

        panelBgLocal.set(0, 0, panelW, panelContentH);
        int x = (vpW - panelW) / 2;
        int y = (vpH - barH) - bmp.getHeight();
        return new Capture(bmp, x, y, panelW, bmp.getHeight());
    }
}
