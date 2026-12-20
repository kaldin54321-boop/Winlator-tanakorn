package com.winlator.xserver;

import android.util.SparseArray;

import com.winlator.core.Bitmask;
import com.winlator.xconnector.XInputStream;
import com.winlator.xserver.errors.BadIdChoice;
import com.winlator.xserver.errors.BadMatch;
import com.winlator.xserver.errors.BadValue;
import com.winlator.xserver.errors.XRequestError;
import com.winlator.xserver.events.ConfigureNotify;
import com.winlator.xserver.events.ConfigureRequest;
import com.winlator.xserver.events.DestroyNotify;
import com.winlator.xserver.events.Event;
import com.winlator.xserver.events.Expose;
import com.winlator.xserver.events.FocusIn;
import com.winlator.xserver.events.FocusOut;
import com.winlator.xserver.events.MapNotify;
import com.winlator.xserver.events.MapRequest;
import com.winlator.xserver.events.ResizeRequest;
import com.winlator.xserver.events.UnmapNotify;

import java.util.ArrayList;
import java.util.List;

public class WindowManager extends XResourceManager {
    public enum FocusRevertTo {NONE, POINTER_ROOT, PARENT}
    public final Window rootWindow;
    private final SparseArray<Window> windows = new SparseArray<>();
    public final DrawableManager drawableManager;
    private Window focusedWindow;
    private FocusRevertTo focusRevertTo = FocusRevertTo.NONE;
    // Root Y below which desktop application windows cannot extend while the
    // host taskbar is visible. -1 means no reservation (shortcut/fullscreen).
    private volatile int workAreaBottom = -1;
    private final ArrayList<OnWindowModificationListener> onWindowModificationListeners = new ArrayList<>();

    public interface OnWindowModificationListener {
        default void onMapWindow(Window window) {}

        default void onUnmapWindow(Window window) {}

        default void onChangeWindowZOrder(Window window) {}

        default void onUpdateWindowContent(Window window) {}

        default void onUpdateWindowGeometry(Window window, boolean resized) {}

        default void onUpdateWindowAttributes(Window window, Bitmask mask) {}

        default void onModifyWindowProperty(Window window, Property property) {}
    }

    public WindowManager(ScreenInfo screenInfo, DrawableManager drawableManager) {
        this.drawableManager = drawableManager;
        int id = IDGenerator.generate();
        Drawable drawable = drawableManager.createDrawable(id, screenInfo.width, screenInfo.height, drawableManager.getVisual());
        rootWindow = new Window(id, drawable, 0, 0, screenInfo.width, screenInfo.height, null);
        rootWindow.attributes.setMapped(true);
        rootWindow.attributes.setColormap(id);
        windows.put(id, rootWindow);
    }

    public Window getWindow(int id) {
        return windows.get(id);
    }

    public ArrayList<Window> findDialogWindows(int id) {
        ArrayList<Window> result = new ArrayList<>();
        for (int i = 0; i < windows.size(); i++) {
            Window window = windows.valueAt(i);
            if (window != null && window.getTransientFor() == id && window.isDialogBox()) result.add(window);
        }
        return result;
    }

    public Window findWindowWithProcessId(int processId) {
        for (int i = 0; i < windows.size(); i++) {
            Window window = windows.valueAt(i);
            if (window != null && window.getProcessId() == processId) return window;
        }
        return null;
    }

    public void destroyWindow(int id) {
        Window window = getWindow(id);
        if (window != null && rootWindow.id != id) {
            unmapWindow(window);
            removeAllSubwindowsAndWindow(window);
        }
    }

    private void removeAllSubwindowsAndWindow(Window window) {
        List<Window> children = new ArrayList<>(window.getChildren());
        for (Window child : children) removeAllSubwindowsAndWindow(child);

        Window parent = window.getParent();
        window.sendEvent(Event.STRUCTURE_NOTIFY, new DestroyNotify(window, window));
        parent.sendEvent(Event.SUBSTRUCTURE_NOTIFY, new DestroyNotify(parent, window));
        windows.remove(window.id);
        if (window.isInputOutput()) drawableManager.removeDrawable(window.getContent().id);
        triggerOnFreeResourceListener(window);
        if (window == focusedWindow) revertFocus();
        parent.removeChild(window);
    }

    public void mapWindow(Window window) {
        if (!window.attributes.isMapped()) {
            Window parent = window.getParent();
            if (!parent.hasEventListenerFor(Event.SUBSTRUCTURE_REDIRECT) || window.attributes.isOverrideRedirect()) {
                short oldX = window.getX(), oldY = window.getY();
                short oldWidth = window.getWidth(), oldHeight = window.getHeight();
                short[] geometry = changeWindowGeometry(window, oldX, oldY, oldWidth, oldHeight);
                if (geometry[0] != oldX || geometry[1] != oldY
                        || geometry[2] != oldWidth || geometry[3] != oldHeight) {
                    sendConfigureNotify(window, geometry);
                }
                window.attributes.setMapped(true);
                window.sendEvent(Event.STRUCTURE_NOTIFY, new MapNotify(window, window));
                parent.sendEvent(Event.SUBSTRUCTURE_NOTIFY, new MapNotify(parent, window));
                window.sendEvent(Event.EXPOSURE, new Expose(window));
                triggerOnMapWindow(window);
            }
            else parent.sendEvent(Event.SUBSTRUCTURE_REDIRECT, new MapRequest(parent, window));
        }
    }

    public void unmapWindow(Window window) {
        if (rootWindow.id != window.id && window.attributes.isMapped()) {
            window.attributes.setMapped(false);
            Window parent = window.getParent();
            window.sendEvent(Event.STRUCTURE_NOTIFY, new UnmapNotify(window, window));
            parent.sendEvent(Event.SUBSTRUCTURE_NOTIFY, new UnmapNotify(parent, window));
            if (window == focusedWindow) revertFocus();
            triggerOnUnmapWindow(window);
        }
    }

    public void mapSubWindows(Window window) {
        for (Window child : window.getChildren()) mapSubWindows(child);
        mapWindow(window);
    }

    public Window getFocusedWindow() {
        return focusedWindow;
    }

    public void revertFocus() {
        switch (focusRevertTo) {
            case NONE:
                focusedWindow = null;
                break;
            case POINTER_ROOT:
                focusedWindow = rootWindow;
                break;
            case PARENT:
                if (focusedWindow.getParent() != null) focusedWindow = focusedWindow.getParent();
                break;
        }
    }

    public void setFocus(Window focusedWindow, FocusRevertTo focusRevertTo) {
        Window previousWindow = this.focusedWindow;
        this.focusedWindow = focusedWindow;
        this.focusRevertTo = focusRevertTo;

        // X11 delivers FocusOut/FocusIn to clients that selected FocusChange on
        // the old and new focus windows. Wine drives its foreground-window and
        // WM_ACTIVATEAPP logic from these events; without them games that wait
        // for activation never start their render loop.
        if (previousWindow != null && previousWindow != focusedWindow)
            previousWindow.sendEvent(Event.FOCUS_CHANGE, new FocusOut(previousWindow));
        if (focusedWindow != null && focusedWindow != previousWindow)
            focusedWindow.sendEvent(Event.FOCUS_CHANGE, new FocusIn(focusedWindow));
    }

    public FocusRevertTo getFocusRevertTo() {
        return focusRevertTo;
    }

    public Window createWindow(int id, Window parent, short x, short y, short width, short height, WindowAttributes.WindowClass windowClass, Visual visual, byte depth, XClient client) throws XRequestError {
        if (windows.indexOfKey(id) >= 0) throw new BadIdChoice(id);

        boolean isInputOutput = false;
        switch (windowClass) {
            case COPY_FROM_PARENT:
                depth = (depth != 0 || !parent.isInputOutput()) ? depth : parent.getContent().visual.depth;
                isInputOutput = parent.isInputOutput();
                break;
            case INPUT_OUTPUT:
                if (parent.isInputOutput()) {
                    depth = depth == 0 ? parent.getContent().visual.depth : depth;
                    isInputOutput = true;
                } else throw new BadMatch();
                break;
            case INPUT_ONLY:
                isInputOutput = false;
                break;
        }

        if (isInputOutput) {
            visual = visual == null ? parent.getContent().visual : visual;
            if (depth != visual.depth) throw new BadMatch();
        }

        Drawable drawable = null;
        if (isInputOutput) {
            drawable = drawableManager.createDrawable(id, width, height, visual);
            if (drawable == null) throw new BadIdChoice(id);
        }

        final Window window = new Window(id, drawable, x, y, width, height, client);
        window.attributes.setWindowClass(windowClass);
        // Every viewable window needs an installed colormap (see
        // WindowAttributes.colormap). Default to a stable per-window id so
        // GetWindowAttributes never reports None; an explicit COLORMAP value
        // in the CreateWindow/ChangeWindowAttributes mask overwrites this via
        // WindowAttributes.update() right after creation. The id is only ever
        // compared/stored, never dereferenced, so aliasing the window id is
        // collision-free.
        if (drawable != null && window.attributes.getColormap() == 0) window.attributes.setColormap(id);
        if (drawable != null) drawable.setOnDrawListener(() -> triggerOnUpdateWindowContent(window));
        windows.put(id, window);
        parent.addChild(window);
        triggerOnCreateResourceListener(window);
        return window;
    }

    private short[] changeWindowGeometry(Window window, short x, short y, short width, short height) {
        if (workAreaBottom > 0 && isWorkAreaConstrained(window)
                && !isBorderlessFullscreen(window, width, height)) {
            int parentRootY = window.getParent() != null ? window.getParent().getRootY() : 0;
            int rootY = y + parentRootY;
            int maxHeight = Math.max(1, workAreaBottom);
            if (height > maxHeight) height = (short)maxHeight;
            if (rootY + height > workAreaBottom) {
                int targetRootY = Math.max(0, workAreaBottom - height);
                int targetY = targetRootY - parentRootY;
                if (targetY < Short.MIN_VALUE) targetY = Short.MIN_VALUE;
                if (targetY > Short.MAX_VALUE) targetY = Short.MAX_VALUE;
                y = (short)targetY;
            }
        }
        boolean resized = window.getWidth() != width || window.getHeight() != height;
        if (resized && window.hasEventListenerFor(Event.RESIZE_REDIRECT)) {
            window.sendEvent(Event.SUBSTRUCTURE_REDIRECT, new ResizeRequest(window, width, height));
            width = window.getWidth();
            height = window.getHeight();
            resized = false;
        }

        if (resized && window.isInputOutput()) {
            Drawable oldContent = window.getContent();
            drawableManager.removeDrawable(oldContent.id);
            Drawable newContent = drawableManager.createDrawable(oldContent.id, width, height, oldContent.visual);
            newContent.setOffscreenStorage(oldContent.isOffscreenStorage());
            newContent.setOnDrawListener(() -> triggerOnUpdateWindowContent(window));
            window.setContent(newContent);
        }

        if (resized || window.getX() != x || window.getY() != y) {
            window.setX(x);
            window.setY(y);
            window.setWidth(width);
            window.setHeight(height);
            triggerOnUpdateWindowGeometry(window, resized);
        }

        if (resized && window.isInputOutput() && window.attributes.isMapped()) {
            window.sendEvent(new Expose(window));
        }
        return new short[]{x, y, width, height};
    }

    private void changeWindowZOrder(Window.StackMode stackMode, Window window, Window sibling) {
        Window parent = window.getParent();
        switch (stackMode) {
            case ABOVE:
                parent.moveChildAbove(window, sibling);
                break;
            case BELOW:
                parent.moveChildBelow(window, sibling);
                break;
        }
        triggerOnChangeWindowZOrder(window);
    }

    public void resizeWindow(Window window, short width, short height) {
        if (width <= 0 || height <= 0) return;
        changeWindowGeometry(window, window.getX(), window.getY(), width, height);
    }

    /**
     * Reserves the bottom strip of the virtual desktop for the host taskbar.
     * Existing desktop app windows are pulled above the strip immediately and
     * later ConfigureWindow/MapWindow requests are clamped the same way.
     */
    public void setWorkAreaBottom(int bottomY) {
        int rootHeight = rootWindow.getHeight();
        if (bottomY <= 0 || bottomY >= rootHeight) bottomY = -1;
        if (bottomY == workAreaBottom) return;
        workAreaBottom = bottomY;
        if (bottomY < 0) return;

        ArrayList<Window> snapshot = new ArrayList<>(windows.size());
        for (int i = 0; i < windows.size(); i++) {
            Window window = windows.valueAt(i);
            if (window != null && window != rootWindow && window.attributes.isMapped()
                    && isWorkAreaConstrained(window)) {
                snapshot.add(window);
            }
        }
        for (Window window : snapshot) {
            short oldX = window.getX(), oldY = window.getY();
            short oldWidth = window.getWidth(), oldHeight = window.getHeight();
            short[] geometry = changeWindowGeometry(window, oldX, oldY, oldWidth, oldHeight);
            if (geometry[0] != oldX || geometry[1] != oldY
                    || geometry[2] != oldWidth || geometry[3] != oldHeight) {
                sendConfigureNotify(window, geometry);
            }
        }
    }

    public int getWorkAreaBottom() {
        return workAreaBottom;
    }

    private boolean isWorkAreaConstrained(Window window) {
        if (window == null || window == rootWindow || !window.isInputOutput()) return false;
        Window parent = window.getParent();
        if (parent == null) return false;
        boolean topLevel = parent == rootWindow || parent.isDesktopWindow();
        if (!topLevel) return false;
        // Wine's desktop window and its own taskbar stay full/under the host bar.
        if (window.isDesktopWindow()) return false;
        // Popup menus/tooltips must be free to overlay the host taskbar.
        if (window.isPopupWindow()) return false;
        String name = window.getName();
        String className = window.getClassName();
        boolean hasIdentity = (name != null && !name.isEmpty())
            || (className != null && !className.isEmpty());
        return hasIdentity || window.isApplicationWindow();
    }

    private boolean isBorderlessFullscreen(Window window, int width, int height) {
        // Do not clamp a true fullscreen window: the host bar hides itself for
        // that case, so the window can use the whole guest desktop.
        int screenWidth = rootWindow.getWidth();
        int screenHeight = rootWindow.getHeight();
        return screenWidth > 0 && screenHeight > 0
            && width >= screenWidth * 0.99f && height >= screenHeight * 0.99f;
    }

    private void sendConfigureNotify(Window window, short[] geometry) {
        Window parent = window.getParent();
        if (parent == null) return;
        Window previousSibling = window.previousSibling();
        boolean overrideRedirect = window.attributes.isOverrideRedirect();
        short borderWidth = window.getBorderWidth();
        window.sendEvent(Event.STRUCTURE_NOTIFY,
            new ConfigureNotify(window, window, previousSibling,
                geometry[0], geometry[1], geometry[2], geometry[3], borderWidth, overrideRedirect));
        parent.sendEvent(Event.SUBSTRUCTURE_NOTIFY,
            new ConfigureNotify(parent, window, previousSibling,
                geometry[0], geometry[1], geometry[2], geometry[3], borderWidth, overrideRedirect));
    }

    /**
     * True when a mapped popup menu/tooltip currently covers the given root
     * point. The host taskbar uses this to let clicks on guest popups pass
     * through instead of swallowing them.
     */
    public boolean isPopupAt(short rootX, short rootY) {
        // Check mapped popup windows directly by their root bounds: a Wine
        // popup parented to the virtual desktop must still win over the host
        // bar even if it extends below the desktop's normal work-area rect.
        for (int i = windows.size() - 1; i >= 0; i--) {
            Window window = windows.valueAt(i);
            if (window == null || window == rootWindow || !window.attributes.isMapped()
                    || !window.isPopupWindow()) continue;
            int x = window.getRootX();
            int y = window.getRootY();
            if (rootX >= x && rootX < x + window.getWidth()
                    && rootY >= y && rootY < y + window.getHeight()) {
                return true;
            }
        }
        return false;
    }

    public void configureWindow(Window window, Bitmask valueMask, XInputStream inputStream) throws XRequestError {
        short x = window.getX();
        short y = window.getY();
        short width = window.getWidth();
        short height = window.getHeight();
        short borderWidth = window.getBorderWidth();
        Window sibling = null;
        Window.StackMode stackMode = null;

        for (int index : valueMask) {
            switch (index) {
                case Window.FLAG_X:
                    x = (short)inputStream.readInt();
                    break;
                case Window.FLAG_Y:
                    y = (short)inputStream.readInt();
                    break;
                case Window.FLAG_WIDTH:
                    width = (short)inputStream.readInt();
                    break;
                case Window.FLAG_HEIGHT:
                    height = (short)inputStream.readInt();
                    break;
                case Window.FLAG_BORDER_WIDTH:
                    borderWidth = (short)inputStream.readInt();
                    break;
                case Window.FLAG_SIBLING:
                    sibling = getWindow(inputStream.readInt());
                    break;
                case Window.FLAG_STACK_MODE:
                    stackMode = Window.StackMode.values()[inputStream.readInt()];
                    break;
            }
        }

        if (width <= 0) throw new BadValue(width);
        if (height <= 0) throw new BadValue(height);

        Window parent = window.getParent();
        boolean overrideRedirect = window.attributes.isOverrideRedirect();
        if (!parent.hasEventListenerFor(Event.SUBSTRUCTURE_REDIRECT) || overrideRedirect) {
            short[] geometry = changeWindowGeometry(window, x, y, width, height);

            window.setBorderWidth(borderWidth);
            if (stackMode != null) changeWindowZOrder(stackMode, window, sibling);

            sendConfigureNotify(window, geometry);
        }
        else parent.sendEvent(Event.SUBSTRUCTURE_REDIRECT, new ConfigureRequest(parent, window, window.previousSibling(), x, y, width, height, borderWidth, stackMode, valueMask));
    }

    public void reparentWindow(Window window, Window newParent) {
        Window oldParent = window.getParent();
        if (oldParent != null) oldParent.removeChild(window);
        newParent.addChild(window);
    }

    public Window findPointWindow(short rootX, short rootY) {
        return findPointWindow(rootWindow, rootX, rootY, false);
    }

    public Window findPointWindow(short rootX, short rootY, boolean useFullscreenTransformation) {
        return findPointWindow(rootWindow, rootX, rootY, useFullscreenTransformation);
    }

    private Window findPointWindow(Window window, short rootX, short rootY, boolean useFullscreenTransformation) {
        if (!(window.attributes.isMapped() && window.containsPoint(rootX, rootY, useFullscreenTransformation))) return null;
        Window child = window.getChildByCoords(rootX, rootY, useFullscreenTransformation);
        return child != null ? findPointWindow(child, rootX, rootY, useFullscreenTransformation) : window;
    }

    public void addOnWindowModificationListener(OnWindowModificationListener onWindowModificationListener) {
        onWindowModificationListeners.add(onWindowModificationListener);
    }

    public void removeOnWindowModificationListener(OnWindowModificationListener onWindowModificationListener) {
        onWindowModificationListeners.remove(onWindowModificationListener);
    }

    public void triggerOnMapWindow(Window window) {
        for (int i = onWindowModificationListeners.size()-1; i >= 0; i--) {
            onWindowModificationListeners.get(i).onMapWindow(window);
        }
    }

    public void triggerOnUnmapWindow(Window window) {
        for (int i = onWindowModificationListeners.size()-1; i >= 0; i--) {
            onWindowModificationListeners.get(i).onUnmapWindow(window);
        }
    }

    public void triggerOnChangeWindowZOrder(Window window) {
        for (int i = onWindowModificationListeners.size()-1; i >= 0; i--) {
            onWindowModificationListeners.get(i).onChangeWindowZOrder(window);
        }
    }

    public void triggerOnUpdateWindowContent(Window window) {
        for (int i = onWindowModificationListeners.size()-1; i >= 0; i--) {
            onWindowModificationListeners.get(i).onUpdateWindowContent(window);
        }
    }

    public void triggerOnUpdateWindowGeometry(Window window, boolean resized) {
        for (int i = onWindowModificationListeners.size()-1; i >= 0; i--) {
            onWindowModificationListeners.get(i).onUpdateWindowGeometry(window, resized);
        }
    }

    public void triggerOnUpdateWindowAttributes(Window window, Bitmask mask) {
        for (int i = onWindowModificationListeners.size()-1; i >= 0; i--) {
            onWindowModificationListeners.get(i).onUpdateWindowAttributes(window, mask);
        }
    }

    public void triggerOnModifyWindowProperty(Window window, Property property) {
        for (int i = onWindowModificationListeners.size()-1; i >= 0; i--) {
            onWindowModificationListeners.get(i).onModifyWindowProperty(window, property);
        }
    }
}