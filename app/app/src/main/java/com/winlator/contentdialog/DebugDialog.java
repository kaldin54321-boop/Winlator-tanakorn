package com.winlator.contentdialog;

import android.content.Context;

import androidx.annotation.NonNull;

import com.winlator.MainActivity;
import com.winlator.R;
import com.winlator.core.AppUtils;
import com.winlator.core.Callback;
import com.winlator.core.UnitUtils;
import com.winlator.widget.LogView;

public class DebugDialog extends ContentDialog implements Callback<String> {
    private final LogView logView;
    private boolean paused = false;

    public DebugDialog(@NonNull Context context) {
        super(context, R.layout.debug_dialog);
        setIcon(R.drawable.icon_debug);
        setTitle(context.getString(R.string.logs));
        logView = findViewById(R.id.LogView);
        logView.getLayoutParams().width = (int)UnitUtils.dpToPx(UnitUtils.pxToDp(AppUtils.getScreenWidth()) * 0.7f);

        setCancelVisible(false);

        // Legacy icon toolbar (clear / pause / export) as footer buttons.
        // The pause button keeps its toggle behaviour and label swap.
        Runnable togglePause = () -> {
            paused = !paused;
            updateBottomBarButtonText(1, context.getString(paused ? R.string.play : R.string.pause));
        };
        addBottomBarButton("Clear", () -> logView.clear());
        addBottomBarButton(context.getString(R.string.pause), togglePause);
        addBottomBarButton(context.getString(R.string.export), () -> logView.exportToFile());

        if (MainActivity.DEBUG_MODE && logView.isSaveToFile()) togglePause.run();
    }

    @Override
    public void call(final String line) {
        if (!paused) logView.append(line+"\n");
    }
}
