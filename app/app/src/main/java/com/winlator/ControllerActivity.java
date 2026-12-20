package com.winlator;

import android.app.Activity;
import android.os.Bundle;
import android.view.KeyEvent;

import com.winlator.core.ControllerNavigation;
import com.winlator.widget.ChristmasDecorationView;

/**
 * Activity base for screens that should be navigable with a physical gamepad /
 * handheld built-in controller.
 *
 * D-pad focus movement is left to the platform; the base class only installs
 * the focus ring and remaps A/B/X/L2/R2 into standard navigation keys.
 */
public class ControllerActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ControllerNavigation.attach(getWindow());
        ChristmasDecorationView.attachToActivity(this);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (ControllerNavigation.isEnabledFor(this)) {
            return ControllerNavigation.dispatch(event, getWindow(), super::dispatchKeyEvent);
        }
        return super.dispatchKeyEvent(event);
    }
}
