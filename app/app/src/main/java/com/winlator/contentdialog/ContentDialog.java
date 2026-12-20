package com.winlator.contentdialog;

import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.graphics.Point;
import android.graphics.drawable.ColorDrawable;
import android.view.Display;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.KeyEvent;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.SpinnerAdapter;
import android.widget.TextView;

import androidx.activity.ComponentActivity;
import androidx.annotation.NonNull;
import androidx.compose.ui.platform.ComposeView;
import androidx.core.graphics.PathParser;
import androidx.core.view.ViewCompat;

import com.winlator.R;
import com.winlator.core.Callback;
import com.winlator.core.ControllerNavigation;
import com.winlator.ui.DialogComposeOwners;
import com.winlator.ui.ModernLegacyButtons;
import com.winlator.ui.theme.AppThemeState;
import com.winlator.widget.MultiSelectionComboBox;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import kotlin.Pair;

/**
 * Dialog shell rebuilt in Jetpack Compose.
 *
 * The legacy `content_dialog.xml` hierarchy (title bar, message row, prompt
 * EditText, ListView, custom-content FrameLayout and bottom bar) is now
 * rendered by ContentDialogUI from a per-instance {@link ContentDialogState}.
 *
 * Subclass custom layouts keep working unchanged: the layout passed to the
 * constructor is pre-inflated into {@code customFrame}, a fixed middle child
 * of the root (header ComposeView / customFrame / divider / footer
 * ComposeView). Nothing is reparented at attach time. Subclass
 * `findViewById(theirLayoutIds)` and `getContentView().findViewById(...)`
 * calls resolve pre-show; {@link #findViewById(int)} searches customFrame
 * first for the same reason.
 */
public class ContentDialog extends Dialog {
    private Runnable onConfirmCallback;
    private Runnable onCancelCallback;
    private Runnable onResetCallback;
    private Runnable onConfirmClickListener;
    private Runnable onCancelClickListener;

    private final ContentDialogState state = new ContentDialogState();
    private final LinearLayout root;
    private final FrameLayout customFrame;
    private final ScrollView customScrollView;
    private final ComposeView headerComposeView;
    private final ComposeView footerComposeView;
    private final View dividerView;

    public ContentDialog(@NonNull Context context) {
        this(context, 0);
    }

    public ContentDialog(@NonNull Context context, int layoutResId) {
        // Wrap the context with the active preset's overlay so every
        // ?attr/* colour in the inflated custom layout (and in drawables or
        // widgets that resolve theme attrs) follows the live Compose theme
        // (AppThemeState) instead of the static stock activity theme.
        super(new ContextThemeWrapper(context, AppThemeState.overlayThemeRes(context)), R.style.ContentDialog);
        Context themedContext = getContext();

        float density = themedContext.getResources().getDisplayMetrics().density;
        int padH = (int)(16 * density);
        int padV = (int)(12 * density);

        root = new LinearLayout(themedContext);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(padH, padV, padH, padV);

        headerComposeView = new ComposeView(themedContext);
        footerComposeView = new ComposeView(themedContext);
        customFrame = new FrameLayout(themedContext);
        customFrame.setVisibility(View.GONE);

        if (layoutResId > 0) {
            View view = LayoutInflater.from(themedContext).inflate(layoutResId, customFrame, false);
            customFrame.addView(view);
            fixEntriesSpinners(view, themedContext);
            customFrame.setVisibility(View.VISIBLE);
            state.setHasCustomContent(true);
        }

        dividerView = new View(themedContext);
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, (int)(1 * density));
        dividerParams.topMargin = (int)(8 * density);
        dividerParams.bottomMargin = (int)(8 * density);
        dividerView.setLayoutParams(dividerParams);

        customFrame.setLayoutParams(new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        customScrollView = new ScrollView(themedContext);
        customScrollView.setFillViewport(false);
        customScrollView.addView(customFrame);

        root.addView(headerComposeView, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(customScrollView, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(dividerView);
        LinearLayout.LayoutParams footerParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        footerParams.gravity = Gravity.END;
        root.addView(footerComposeView, footerParams);

        Window window = getWindow();
        if (window != null) window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));

        state.setOnDismiss(this::dismiss);
        ContentDialogUI.applyCardBackground(root);
        ContentDialogUI.applyDividerColor(dividerView);
        ContentDialogUI.bindHeader(headerComposeView, state);
        ContentDialogUI.bindFooter(footerComposeView, state);

        setContentView(root);
        bindComposeOwners();
    }

    private void bindComposeOwners() {
        ComponentActivity activity = findComponentActivity(getContext());
        if (activity == null) return;
        DialogComposeOwners.bind(headerComposeView, activity, getWindow());
        DialogComposeOwners.bind(footerComposeView, activity, getWindow());
        DialogComposeOwners.bind(root, activity, getWindow());
    }

    private static ComponentActivity findComponentActivity(Context context) {
        Context current = context;
        while (current != null && !(current instanceof ComponentActivity)) {
            if (current instanceof ContextWrapper) current = ((ContextWrapper)current).getBaseContext();
            else return null;
        }
        return (ComponentActivity)current;
    }

    @Override
    public void show() {
        bindComposeOwners();
        super.show();
        if (ControllerNavigation.isEnabledFor(getContext())) {
            ControllerNavigation.attach(getWindow());
        }
        fitWindowToDisplay();
    }

    @Override
    public boolean dispatchKeyEvent(@NonNull KeyEvent event) {
        if (ControllerNavigation.isEnabledFor(getContext())) {
            return ControllerNavigation.dispatch(event, getWindow(), super::dispatchKeyEvent);
        }
        return super.dispatchKeyEvent(event);
    }

    /**
     * Clamps the dialog window to the display bounds so it always shows up in
     * full in landscape mode (short viewport height). Tall custom layouts are
     * expected to scroll internally (ScrollView / ListView); this only
     * guarantees the window itself never extends past the screen edges.
     */
    @SuppressWarnings("deprecation")
    private void fitWindowToDisplay() {
        final Window window = getWindow();
        if (window == null) return;
        final View decor = window.getDecorView();
        if (decor == null) return;
        // Two passes: on the first traversal the footer (measured last) can be
        // squeezed to zero height, corrupting the fixed-height math. The
        // second pass runs after the first adjustments have settled, when all
        // measured heights are real.
        decor.post(() -> {
            applyFit(window, decor);
            root.post(() -> applyFit(window, decor));
        });
    }

    /**
     * Width spec mirroring what the parent would pass for this child: a fixed
     * layout width must be measured EXACTLY (measuring with AT_MOST instead
     * would shrink fixed-width roots like WineApps' 320dp column to their
     * widest child's desired width, clipping the dialog to half size).
     */
    private static int contentWidthSpec(View content, int boundPx) {
        ViewGroup.LayoutParams lp = content.getLayoutParams();
        if (lp != null && lp.width > 0) {
            return View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY);
        }
        return View.MeasureSpec.makeMeasureSpec(boundPx, View.MeasureSpec.AT_MOST);
    }

    @SuppressWarnings("deprecation")
    private void applyFit(Window window, View decor) {
            if (!isShowing()) return;
            try {
                WindowManager wm = (WindowManager)getContext().getSystemService(Context.WINDOW_SERVICE);
                if (wm == null) return;
                Display display = wm.getDefaultDisplay();
                Point size = new Point();
                display.getSize(size);
                int maxWidth = (int)(size.x * 0.94f);
                int maxHeight = (int)(size.y * 0.95f);
                int currentWidth = decor.getWidth();
                int currentHeight = decor.getHeight();
                WindowManager.LayoutParams params = window.getAttributes();
                boolean changed = false;
                if (currentWidth > maxWidth) {
                    params.width = maxWidth;
                    if (root.getLayoutParams() != null) {
                        root.getLayoutParams().width = maxWidth - (decor.getWidth() - root.getWidth());
                        root.requestLayout();
                    }
                    changed = true;
                }
                // Bound total height to 95% of the screen. Header/footer heights
                // are measured explicitly with bounded specs: in the first layout
                // pass the footer is measured last and can be squeezed to zero
                // when the tall content ScrollView consumes all remaining space,
                // which would corrupt the math (footer pushed off-screen).
                int decorInsetHeight = decor.getHeight() - root.getHeight();
                int decorInsetWidth = decor.getWidth() - root.getWidth();
                if (decorInsetWidth < 0) decorInsetWidth = 0;
                int paddingH = root.getPaddingLeft() + root.getPaddingRight();
                int widthBound = Math.max(0, maxWidth - decorInsetWidth - paddingH);
                if (widthBound <= 0) widthBound = maxWidth;
                int boundWidthSpec = View.MeasureSpec.makeMeasureSpec(widthBound, View.MeasureSpec.AT_MOST);
                int heightSpec = View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST);

                // Measure the custom content first and size the card from the
                // widest real child (content / footer). The header's measured
                // width must NOT drive this: its title divider fills whatever
                // AT_MOST bound it is measured with, which inflated the card
                // far beyond narrow fixed-width content (e.g. the 300dp
                // config-dialog columns) leaving a large blank area beside
                // the content in landscape. The header still fills the final
                // card width during layout, so its divider spans the card.
                int contentHeight = 0;
                int contentWidthMeasured = 0;
                boolean hasCustomContent = state.getHasCustomContent()
                    && customScrollView.getVisibility() == View.VISIBLE && customFrame.getChildCount() > 0;
                if (hasCustomContent) {
                    View content = customFrame.getChildAt(0);
                    content.measure(contentWidthSpec(content, widthBound), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                    contentHeight = content.getMeasuredHeight();
                    contentWidthMeasured = content.getMeasuredWidth();
                }
                footerComposeView.measure(boundWidthSpec, heightSpec);
                int desiredInnerWidth = Math.max(contentWidthMeasured, footerComposeView.getMeasuredWidth());
                if (desiredInnerWidth > widthBound) desiredInnerWidth = widthBound;
                if (hasCustomContent && desiredInnerWidth > 0) {
                    int desiredRootWidth = desiredInnerWidth + paddingH;
                    if (root.getLayoutParams() != null && root.getLayoutParams().width != desiredRootWidth) {
                        root.getLayoutParams().width = desiredRootWidth;
                        root.requestLayout();
                    }
                    int desiredWindowWidth = desiredRootWidth + decorInsetWidth;
                    if (params.width != desiredWindowWidth) {
                        params.width = desiredWindowWidth;
                        changed = true;
                    }
                    // Re-measure content height at the final width so wrapped
                    // text heights match the laid-out width.
                    View content = customFrame.getChildAt(0);
                    content.measure(contentWidthSpec(content, desiredInnerWidth),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                    contentHeight = content.getMeasuredHeight();
                }
                int headerWidthBound = desiredInnerWidth > 0 ? desiredInnerWidth
                    : root.getWidth() - paddingH;
                if (headerWidthBound <= 0) headerWidthBound = widthBound;
                headerComposeView.measure(
                    View.MeasureSpec.makeMeasureSpec(headerWidthBound, View.MeasureSpec.AT_MOST), heightSpec);
                int fixedHeight = headerComposeView.getMeasuredHeight()
                    + footerComposeView.getMeasuredHeight()
                    + root.getPaddingTop() + root.getPaddingBottom();
                if (dividerView.getVisibility() == View.VISIBLE && dividerView.getLayoutParams() instanceof LinearLayout.LayoutParams) {
                    LinearLayout.LayoutParams dividerParams = (LinearLayout.LayoutParams)dividerView.getLayoutParams();
                    fixedHeight += dividerParams.height + dividerParams.topMargin + dividerParams.bottomMargin;
                }
                if (contentHeight > 0 || fixedHeight > 0) {
                    int available = Math.max(0, maxHeight - decorInsetHeight - fixedHeight);
                    int scrollHeight = Math.min(contentHeight, available);
                    customScrollView.getLayoutParams().height = scrollHeight;
                    customScrollView.requestLayout();
                    int desiredRootHeight = fixedHeight + scrollHeight;
                    if (root.getLayoutParams() != null) {
                        root.getLayoutParams().height = desiredRootHeight;
                        root.requestLayout();
                    }
                    params.height = desiredRootHeight + decorInsetHeight;
                    changed = true;
                }
                else if (currentHeight > maxHeight) {
                    params.height = maxHeight;
                    if (root.getLayoutParams() != null) {
                        root.getLayoutParams().height = maxHeight - decorInsetHeight;
                        root.requestLayout();
                    }
                    changed = true;
                }
                if (changed) {
                    params.gravity = Gravity.CENTER;
                    window.setAttributes(params);
                }
            }
            catch (Exception ignored) {}
    }

    /**
     * Custom-layout views must stay findable before show() (subclass
     * constructors look them up), when they are not yet in the window decor
     * but are children of customFrame under the root. Search customFrame
     * first, then fall back to the dialog's normal decor search.
     */
    @SuppressWarnings("unchecked")
    @Override
    public <T extends View> T findViewById(int id) {
        if (customFrame != null) {
            View view = customFrame.findViewById(id);
            if (view != null) return (T)view;
        }
        return super.findViewById(id);
    }

    public View getContentView() {
        return root;
    }

    public ContentDialogState getState() {
        return state;
    }

    public FrameLayout getCustomFrame() {
        return customFrame;
    }

    /** Hosts a programmatically built view in the custom-content slot. */
    public void setCustomContentView(View view) {
        if (view == null) return;
        if (view.getParent() != null) ((ViewGroup)view.getParent()).removeView(view);
        customFrame.addView(view);
        if (view instanceof ComposeView) {
            ComponentActivity owner = findComponentActivity(getContext());
            if (owner != null) DialogComposeOwners.bind(view, owner, getWindow());
        }
        fixEntriesSpinners(view, view.getContext());
        customFrame.setVisibility(View.VISIBLE);
        state.setHasCustomContent(true);
    }

    /**
     * Post-inflation fixes for themed dialog content:
     * - Spinners backed by android:entries get a framework ArrayAdapter using
     *   the stock simple_spinner_item layout, whose text colour follows the
     *   stock spinner-item theme and renders near-black on the themed dialog
     *   surface. Replace those adapters (only ones present right after
     *   inflation; subclass adapters are set afterwards) with the app spinner
     *   layouts, which colour their text explicitly from the theme.
     * - CheckBoxes, Buttons and ComboBox-style fields get drawables/tints
     *   generated from the live theme snapshot. The static per-preset overlay
     *   styles cannot encode a user-picked custom accent, so accent-driven
     *   surfaces built from them stayed Frost blue after a theme switch.
     */
    private static void fixEntriesSpinners(View view, Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        if (view instanceof Spinner) {
            // Every spinner in a content dialog is now the modern Compose
            // dropdown (same single accent tick + scroll-to-selected list as
            // the main screens); the legacy spinner stays hidden inside the
            // host as the data holder so existing dialog code is unchanged.
            if (com.winlator.ui.ModernSpinnerHostView.replaceSpinner((Spinner)view)) {
                return;
            }
            fixEntriesSpinner((Spinner)view, context);
            ((Spinner)view).setBackground(createComboBackground(density));
            ((Spinner)view).setPopupBackgroundDrawable(createPopupBackground(density));
            ((Spinner)view).setDropDownHorizontalOffset(0);
            ((Spinner)view).setDropDownVerticalOffset((int)(2 * density));
            // Match the popup width to the laid-out field width (the generic
            // MATCH_PARENT width is measured from content instead), and tune
            // the internal popup window (selector, offsets) to the menu look.
            com.winlator.ui.ModernSpinner.tunePopup((Spinner)view, density);
            wrapSpinnerArrow((Spinner)view, context, density);
            return;
        }
        else if (view instanceof MultiSelectionComboBox) {
            view.setBackground(createComboBackground(density));
            applyDropdownArrow((TextView)view, context, density);
        }
        else if (view instanceof EditText) {
            view.setBackground(createComboBackground(density));
        }
        if (view instanceof CheckBox) {
            CheckBox checkBox = (CheckBox)view;
            // Restore the generous row spacing of the original checkbox style
            // (the 18dp Material button alone makes rows too compact), and
            // keep proper clearance between the box and its label text. The
            // gap is baked into the button drawable itself: AppCompat resets
            // compound-drawable padding when the button drawable is replaced,
            // which left the label touching the box despite the padding calls.
            checkBox.setButtonDrawable(new GapButtonDrawable(createCheckboxButtonDrawable(density), (int)(12 * density)));
            checkBox.setMinHeight((int)(48 * density));
            checkBox.setPadding(checkBox.getPaddingLeft(), (int)(6 * density),
                checkBox.getPaddingRight(), (int)(6 * density));
            checkBox.setCompoundDrawablePadding(0);
            // Label color from the live snapshot (onSurface): theme-attr
            // resolution for the checkbox label could pick the wrong mode's
            // tone, leaving white text invisible on the light dialog card
            // in light theme. The snapshot always matches the card surface.
            checkBox.setTextColor(AppThemeState.getCurrentOnSurfaceArgb());
        }
        else if (view instanceof android.widget.RadioButton) {
            ((android.widget.RadioButton)view).setTextColor(AppThemeState.getCurrentOnSurfaceArgb());
        }
        if (view instanceof Button && !(view instanceof CompoundButton)) {
            ModernLegacyButtons.style((Button)view, true);
        }
        if (view instanceof ImageView && "themeAccent".equals(view.getTag())) {
            ((ImageView)view).setImageTintList(ColorStateList.valueOf(AppThemeState.getCurrentAccentArgb()));
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)view;
            for (int i = 0; i < group.getChildCount(); i++) fixEntriesSpinners(group.getChildAt(i), context);
        }
    }

    private static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    private static GradientDrawable roundedRect(float density, float radiusDp, int fillColor, int strokeColor, float strokeDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setCornerRadius(radiusDp * density);
        drawable.setColor(fillColor);
        if (strokeColor != Color.TRANSPARENT && strokeDp > 0) {
            drawable.setStroke((int)(strokeDp * density), strokeColor);
        }
        return drawable;
    }

    /** Modern dropdown chevron matching the Compose settings fields. */
    private static void applyDropdownArrow(TextView textView, Context context, float density) {
        Drawable arrow = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.icon_spinner_arrow);
        if (arrow == null) return;
        int size = (int)(22 * density);
        arrow.setBounds(0, 0, size, size);
        textView.setCompoundDrawables(null, null, arrow, null);
        textView.setCompoundDrawableTintList(ColorStateList.valueOf(AppThemeState.getCurrentOnSurfaceVariantArgb()));
    }

    /** Spinner is not a TextView, so overlay the chevron in a wrapper frame. */
    private static void wrapSpinnerArrow(Spinner spinner, Context context, float density) {
        ViewGroup parent = (ViewGroup)spinner.getParent();
        if (parent == null) return;
        int index = parent.indexOfChild(spinner);
        android.view.ViewGroup.LayoutParams params = spinner.getLayoutParams();
        if (params == null || index < 0) return;
        parent.removeViewAt(index);

        FrameLayout wrapper = new FrameLayout(context);
        wrapper.setLayoutParams(params);
        spinner.setLayoutParams(new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ImageView arrow = new ImageView(context);
        arrow.setImageResource(R.drawable.icon_spinner_arrow);
        arrow.setImageTintList(ColorStateList.valueOf(AppThemeState.getCurrentOnSurfaceVariantArgb()));
        FrameLayout.LayoutParams arrowParams = new FrameLayout.LayoutParams(
            (int)(22 * density), (int)(22 * density), Gravity.END | Gravity.CENTER_VERTICAL);
        arrowParams.setMarginEnd((int)(12 * density));
        arrow.setLayoutParams(arrowParams);
        arrow.setClickable(false);
        arrow.setFocusable(false);

        wrapper.addView(spinner);
        wrapper.addView(arrow);
        parent.addView(wrapper, index);
    }

    /** ComboBox/EditText surface generated from the live snapshot colours,
     *  mirroring the Compose settings dropdown field (surface fill,
     *  outline-variant border, accent focus ring). */
    private static StateListDrawable createComboBackground(float density) {
        int surface = AppThemeState.getCurrentSurfaceArgb();
        int surfaceVariant = AppThemeState.getCurrentSurfaceVariantArgb();
        int stroke = AppThemeState.getCurrentOutlineVariantArgb();
        int primary = AppThemeState.getCurrentAccentArgb();

        StateListDrawable selector = new StateListDrawable();
        selector.addState(new int[]{android.R.attr.state_pressed},
            roundedRect(density, 6, surfaceVariant, stroke, 1));
        selector.addState(new int[]{android.R.attr.state_focused},
            roundedRect(density, 6, surface, primary, 2));
        selector.addState(new int[]{}, roundedRect(density, 6, surface, stroke, 1));
        return selector;
    }

    private static GradientDrawable createPopupBackground(float density) {
        return roundedRect(density, 4, AppThemeState.getCurrentSurfaceArgb(),
            AppThemeState.getCurrentOutlineVariantArgb(), 1);
    }

    /** Material3-style checkbox button generated from the live snapshot. */
    private static StateListDrawable createCheckboxButtonDrawable(float density) {
        int primary = AppThemeState.getCurrentAccentArgb();
        int strokeColor = AppThemeState.getCurrentOnSurfaceVariantArgb();
        int size = (int)(18 * density);

        GradientDrawable unchecked = roundedRect(density, 2, Color.TRANSPARENT, strokeColor, 2);
        unchecked.setSize(size, size);

        GradientDrawable checkedFill = roundedRect(density, 2, primary, Color.TRANSPARENT, 0);
        checkedFill.setSize(size, size);
        LayerDrawable checked = new LayerDrawable(new Drawable[]{checkedFill, new CheckMarkDrawable(Color.WHITE)});

        StateListDrawable selector = new StateListDrawable();
        selector.addState(new int[]{android.R.attr.state_checked}, checked);
        selector.addState(new int[]{}, unchecked);
        return selector;
    }

    /**
     * Button drawable that reports a wider intrinsic width than its glyph:
     * CompoundButton places the label after the drawable's intrinsic width,
     * so the extra transparent space becomes a guaranteed box-to-text gap
     * regardless of how compound-drawable padding is handled.
     */
    private static class GapButtonDrawable extends Drawable {
        private final Drawable delegate;
        private final int gapPx;

        GapButtonDrawable(Drawable delegate, int gapPx) {
            this.delegate = delegate;
            this.gapPx = gapPx;
            delegate.setCallback(new Callback() {
                @Override public void invalidateDrawable(Drawable who) { invalidateSelf(); }
                @Override public void scheduleDrawable(Drawable who, Runnable what, long when) { scheduleSelf(what, when); }
                @Override public void unscheduleDrawable(Drawable who, Runnable what) { unscheduleSelf(what); }
            });
        }

        @Override
        public void draw(Canvas canvas) {
            android.graphics.Rect bounds = getBounds();
            int glyphRight = Math.max(bounds.left, bounds.right - gapPx);
            delegate.setBounds(bounds.left, bounds.top, glyphRight, bounds.bottom);
            delegate.draw(canvas);
        }

        @Override public void setAlpha(int alpha) { delegate.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter colorFilter) { delegate.setColorFilter(colorFilter); }
        @Override public int getOpacity() { return delegate.getOpacity(); }
        @Override public boolean isStateful() { return delegate.isStateful(); }

        @Override
        protected boolean onStateChange(int[] state) {
            boolean changed = delegate.setState(state);
            if (changed) invalidateSelf();
            return changed;
        }

        @Override public int getIntrinsicWidth() {
            int width = delegate.getIntrinsicWidth();
            return width < 0 ? width : width + gapPx;
        }

        @Override public int getIntrinsicHeight() { return delegate.getIntrinsicHeight(); }
    }

    private static class CheckMarkDrawable extends Drawable {
        private final Path path = PathParser.createPathFromPathData("M9,16.17L4.83,12l-1.42,1.41L9,19 21,7l-1.41,-1.41z");
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        CheckMarkDrawable(int color) {
            paint.setColor(color);
            paint.setStyle(Paint.Style.FILL);
        }

        @Override
        public void draw(Canvas canvas) {
            RectF bounds = new RectF(getBounds());
            float scale = Math.min(bounds.width(), bounds.height()) / 24f;
            if (scale <= 0) return;
            canvas.save();
            canvas.translate(bounds.left + (bounds.width() - 24 * scale) / 2f,
                bounds.top + (bounds.height() - 24 * scale) / 2f);
            canvas.scale(scale, scale);
            canvas.drawPath(path, paint);
            canvas.restore();
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(android.graphics.ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private static void fixEntriesSpinner(Spinner spinner, Context context) {
        SpinnerAdapter adapter = spinner.getAdapter();
        if (adapter == null || adapter.getCount() == 0) return;
        if (!(adapter instanceof ArrayAdapter)) return;
        @SuppressWarnings("unchecked")
        ArrayAdapter<Object> oldAdapter = (ArrayAdapter<Object>)adapter;
        List<Object> items = new ArrayList<>();
        for (int i = 0; i < oldAdapter.getCount(); i++) items.add(oldAdapter.getItem(i));
        int selection = spinner.getSelectedItemPosition();
        ArrayAdapter<Object> newAdapter = new ArrayAdapter<>(context, R.layout.spinner_item, android.R.id.text1, items);
        newAdapter.setDropDownViewResource(R.layout.spinner_dropdown_item);
        spinner.setAdapter(newAdapter);
        if (selection > 0 && selection < items.size()) spinner.setSelection(selection);
    }

    public void setOnConfirmCallback(Runnable onConfirmCallback) {
        this.onConfirmCallback = onConfirmCallback;
        this.onConfirmClickListener = null;
        state.setOnConfirm(onConfirmCallback);
        state.setOnConfirmClickListener(null);
    }

    public void setOnCancelCallback(Runnable onCancelCallback) {
        this.onCancelCallback = onCancelCallback;
        this.onCancelClickListener = null;
        state.setOnCancel(onCancelCallback);
        state.setOnCancelClickListener(null);
    }

    /**
     * Replaces the default confirm behaviour: only this runnable runs on
     * confirm (no auto-dismiss). The runnable dismisses itself if wanted.
     */
    public void setOnConfirmClickListener(Runnable onConfirmClickListener) {
        this.onConfirmClickListener = onConfirmClickListener;
        state.setOnConfirmClickListener(onConfirmClickListener);
    }

    /**
     * Replaces the default cancel behaviour: only this runnable runs on
     * cancel (no auto-dismiss). The runnable dismisses itself if wanted.
     */
    public void setOnCancelClickListener(Runnable onCancelClickListener) {
        this.onCancelClickListener = onCancelClickListener;
        state.setOnCancelClickListener(onCancelClickListener);
    }

    public void setResetCallback(Runnable onResetCallback) {
        this.onResetCallback = onResetCallback;
        state.setOnReset(onResetCallback);
    }

    public void setOnResetCallback(Runnable onResetCallback) {
        setResetCallback(onResetCallback);
    }

    public void setConfirmVisible(boolean visible) {
        state.setShowConfirm(visible);
    }

    public void setCancelVisible(boolean visible) {
        state.setShowCancel(visible);
    }

    public void setResetVisible(boolean visible) {
        state.setShowReset(visible);
    }

    public void setBottomBarVisible(boolean visible) {
        state.setBottomBarVisible(visible);
        if (dividerView != null) dividerView.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    public void setConfirmText(int textResId) {
        state.setConfirmText(getContext().getString(textResId));
    }

    public void setConfirmText(String text) {
        state.setConfirmText(text);
    }

    public void setCancelText(int textResId) {
        state.setCancelText(getContext().getString(textResId));
    }

    public void setCancelText(String text) {
        state.setCancelText(text);
    }

    public void setResetText(int textResId) {
        state.setResetText(getContext().getString(textResId));
    }

    public void setResetText(String text) {
        state.setResetText(text);
    }

    /** Adds an extra outlined button to the footer row (e.g. DebugDialog). */
    public void addBottomBarButton(String text, Runnable action) {
        List<Pair<String, Runnable>> buttons = new ArrayList<>(state.getBottomBarButtons());
        buttons.add(new Pair<>(text, action));
        state.setBottomBarButtons(buttons);
    }

    public void updateBottomBarButtonText(int index, String text) {
        List<Pair<String, Runnable>> buttons = new ArrayList<>(state.getBottomBarButtons());
        if (index < 0 || index >= buttons.size()) return;
        buttons.set(index, new Pair<>(text, buttons.get(index).getSecond()));
        state.setBottomBarButtons(buttons);
    }

    public void setPromptText(String text) {
        state.setPromptText(text != null ? text : "");
    }

    public String getPromptText() {
        String text = state.getPromptText();
        return text != null ? text : "";
    }

    public void setListItems(String[] items, boolean multi) {
        setListItems(items != null ? Arrays.asList(items) : null, multi);
    }

    public void setListItems(List<String> items, boolean multi) {
        state.setListVisible(true);
        state.setListMulti(multi);
        state.setListItems(items != null ? new ArrayList<>(items) : Collections.<String>emptyList());
        state.setListChecked(Collections.<Integer>emptySet());
    }

    public void setOnListItemClickListener(Consumer<Integer> listener) {
        state.setOnListItemClick(listener);
    }

    @Override
    public void setTitle(int titleResId) {
        setTitle(getContext().getString(titleResId));
    }

    public void setIcon(int iconResId) {
        state.setTitleIconRes(iconResId);
    }

    public void setTitle(String title) {
        state.setTitle(title != null && !title.isEmpty() ? title : null);
    }

    public void setBottomBarText(String bottomBarText) {
        state.setBottomBarText(bottomBarText != null && !bottomBarText.isEmpty() ? bottomBarText : null);
    }

    public void setMessage(int msgResId) {
        setMessage(msgResId, 0);
    }

    public void setMessage(int msgResId, int iconResId) {
        setMessage(getContext().getString(msgResId), iconResId);
    }

    public void setMessage(String message) {
        setMessage(message, 0);
    }

    public void setMessage(String message, int iconResId) {
        if (message != null && !message.isEmpty()) {
            state.setMessage(message);
            state.setMessageIconRes(iconResId > 0 ? iconResId : 0);
        }
        else {
            state.setMessage(null);
            state.setMessageIconRes(0);
        }
    }

    public static void alert(Context context, int msgResId, Runnable callback) {
        ContentDialog dialog = new ContentDialog(context);
        dialog.setMessage(msgResId, R.drawable.content_dialog_type_alert);
        dialog.setOnConfirmCallback(callback);
        dialog.setCancelVisible(false);
        dialog.show();
    }

    public static void confirm(Context context, int msgResId, Runnable callback) {
        ContentDialog dialog = new ContentDialog(context);
        dialog.setCancelable(false);
        dialog.setMessage(msgResId, R.drawable.content_dialog_type_confirm);
        dialog.setOnConfirmCallback(callback);
        dialog.show();
    }

    public static void prompt(Context context, int titleResId, String defaultText, Callback<String> callback) {
        ContentDialog dialog = new ContentDialog(context);

        dialog.getState().setPromptVisible(true);
        dialog.getState().setPromptHintRes(R.string.untitled);
        dialog.getState().setPromptText(defaultText != null ? defaultText : "");

        dialog.setTitle(titleResId);
        dialog.setOnConfirmCallback(() -> {
            String text = dialog.getState().getPromptText();
            text = text != null ? text.trim() : "";
            if (!text.isEmpty()) callback.call(text);
        });

        dialog.show();
    }

    public static void showSingleChoiceList(Context context, int titleResId, final String[] items, Callback<Integer> callback) {
        ContentDialog dialog = new ContentDialog(context);
        dialog.setConfirmVisible(false);
        dialog.setListItems(items, false);
        dialog.setOnListItemClickListener(index -> {
            callback.call(index);
            dialog.dismiss();
        });
        dialog.setTitle(titleResId);
        dialog.show();
    }

    public static void showSelectionList(Context context, int titleResId, final String[] items, boolean multiSelection, Callback<ArrayList<Integer>> callback) {
        showSelectionList(context, context.getString(titleResId), items, multiSelection, callback);
    }

    public static void showSelectionList(Context context, String title, final String[] items, boolean multiSelection, Callback<ArrayList<Integer>> callback) {
        ContentDialog dialog = new ContentDialog(context);
        dialog.setListItems(items, multiSelection);
        dialog.setTitle(title);
        dialog.setOnConfirmCallback(() -> {
            ArrayList<Integer> result = new ArrayList<>(dialog.getState().getListChecked());
            Collections.sort(result);
            callback.call(result);
        });
        dialog.show();
    }
}
