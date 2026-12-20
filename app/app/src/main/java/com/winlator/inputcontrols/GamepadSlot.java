package com.winlator.inputcontrols;

import android.content.Context;

public interface GamepadSlot {
    String getName();

    short getVendorId();

    short getProductId();

    GamepadState getGamepadState();

    GamepadVibration getGamepadVibration(Context context);
}
