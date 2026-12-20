package com.winlator.widget;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;

import com.winlator.ui.theme.ChristmasSeason;

import java.util.Random;

/**
 * Frost Christmas decoration for classic (non-Compose) windows: a garland of
 * glowing lights along the top edge plus static snowfall, in the Frost icy
 * cyan/white palette so it matches every theme preset. Attached to the
 * window decor by ControllerActivity (store activities) and the icon-pack
 * activities while {@link ChristmasSeason} is active; outside
 * 23 Dec 2026 - 1 Jan 2027 it is never added. It is deliberately not
 * attached in MainActivity (app main menu), XServerDisplayActivity
 * (game surface, menus and HUD panels) or ControlsEditorActivity (editor
 * canvas), and menus/dialogs opt out of the Compose overlay too, so the
 * decoration only appears on app screens. Draw-only:
 * not clickable/focusable and never consumes touches meant for the UI below.
 */
public class ChristmasDecorationView extends View {
    private static final int FROST_CYAN = Color.parseColor("#55C8F5");
    private static final int FROST_ICE = Color.parseColor("#E7F1F8");
    private static final int FROST_PALE_ICE = Color.parseColor("#A8BAC9");
    private static final int FROST_MINT = Color.parseColor("#8FE3C0");
    private static final int WARM_LIGHT = Color.parseColor("#FFD98A");
    private static final int[] BULB_COLORS = {FROST_CYAN, FROST_ICE, FROST_MINT, WARM_LIGHT};
    private static final int SNOW_FLAKES = 90;

    private final Paint garlandPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bulbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint snowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path garlandPath = new Path();
    private final float[] flakeX = new float[SNOW_FLAKES];
    private final float[] flakeY = new float[SNOW_FLAKES];
    private final float[] flakeRadius = new float[SNOW_FLAKES];
    private final int[] flakeAlpha = new int[SNOW_FLAKES];
    private final int[] flakeColor = new int[SNOW_FLAKES];

    public ChristmasDecorationView(Context context) {
        super(context);
        init();
    }

    public ChristmasDecorationView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        garlandPaint.setStyle(Paint.Style.STROKE);
        garlandPaint.setStrokeCap(Paint.Cap.ROUND);
        bulbPaint.setStyle(Paint.Style.FILL);
        glowPaint.setStyle(Paint.Style.FILL);
        snowPaint.setStyle(Paint.Style.FILL);
        Random random = new Random(20261223L);
        for (int i = 0; i < SNOW_FLAKES; i++) {
            flakeX[i] = random.nextFloat();
            flakeY[i] = random.nextFloat();
            flakeRadius[i] = 1.4f + random.nextFloat() * 2.4f;
            flakeAlpha[i] = (int) (90 + random.nextFloat() * 140);
            flakeColor[i] = i % 5 == 0 ? FROST_CYAN : FROST_ICE;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;
        drawGarland(canvas, width);
        drawSnow(canvas, width, height);
    }

    private void drawGarland(Canvas canvas, int width) {
        float density = getResources().getDisplayMetrics().density;
        float segmentWidth = width / 7f;
        float sag = 34f * density;
        garlandPaint.setStrokeWidth(2.5f * density);
        garlandPaint.setColor(withAlpha(FROST_PALE_ICE, 140));
        int bulbIndex = 0;
        for (int segment = 0; segment < 7; segment++) {
            float startX = segment * segmentWidth;
            float endX = startX + segmentWidth;
            garlandPath.reset();
            garlandPath.moveTo(startX, 0f);
            garlandPath.quadTo((startX + endX) / 2f, sag * 2f, endX, 0f);
            canvas.drawPath(garlandPath, garlandPaint);
            int bulbs = 5;
            for (int i = 1; i <= bulbs; i++) {
                float t = i / (bulbs + 1f);
                float x = (1f - t) * (1f - t) * startX + 2f * (1f - t) * t * (startX + endX) / 2f + t * t * endX;
                float y = 2f * (1f - t) * t * sag * 2f + 5f * density;
                int color = BULB_COLORS[bulbIndex % BULB_COLORS.length];
                bulbIndex++;
                glowPaint.setColor(withAlpha(color, 56));
                canvas.drawCircle(x, y, 11f * density, glowPaint);
                bulbPaint.setColor(withAlpha(color, 242));
                canvas.drawCircle(x, y, 4.5f * density, bulbPaint);
            }
        }
    }

    private void drawSnow(Canvas canvas, int width, int height) {
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < SNOW_FLAKES; i++) {
            snowPaint.setColor(withAlpha(flakeColor[i], flakeAlpha[i]));
            canvas.drawCircle(flakeX[i] * width, flakeY[i] * height, flakeRadius[i] * density, snowPaint);
        }
    }

    private static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    /**
     * Adds the decoration as the topmost child of the activity window decor
     * while the Christmas season is active. Safe to call on every onCreate:
     * it no-ops outside the season and never adds a second copy.
     */
    public static void attachToActivity(Activity activity) {
        if (activity == null || !ChristmasSeason.INSTANCE.isActiveNow()) return;
        Window window = activity.getWindow();
        if (window == null) return;
        View decor = window.getDecorView();
        if (decor == null) return;
        decor.post(() -> {
            if (!(decor instanceof ViewGroup)) return;
            ViewGroup group = (ViewGroup)decor;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (group.getChildAt(i) instanceof ChristmasDecorationView) return;
            }
            ChristmasDecorationView view = new ChristmasDecorationView(activity);
            view.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            group.addView(view);
            view.bringToFront();
        });
    }
}
