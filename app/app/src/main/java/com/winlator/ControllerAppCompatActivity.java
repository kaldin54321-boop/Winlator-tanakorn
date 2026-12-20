package com.winlator;

import android.os.Bundle;
import android.view.KeyEvent;

import androidx.appcompat.app.AppCompatActivity;

import com.winlator.core.ControllerNavigation;

/**
 * AppCompat variant of {@link ControllerActivity}. MainActivity extends this
 * and adds screen-level shortcuts (drawer, toolbar, section switching).
 * No window-level Christmas decoration is attached here, so the app main
 * menu (drawer/toolbar) stays undecorated; the Compose screens inside
 * MainActivity still decorate themselves via WinlatorTheme.
 */
public class ControllerAppCompatActivity extends AppCompatActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ControllerNavigation.attach(getWindow());
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (ControllerNavigation.isEnabledFor(this)) {
            return ControllerNavigation.dispatch(event, getWindow(), super::dispatchKeyEvent);
        }
        return super.dispatchKeyEvent(event);
    }
}
