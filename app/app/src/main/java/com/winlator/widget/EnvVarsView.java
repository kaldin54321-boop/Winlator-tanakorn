package com.winlator.widget;

import android.content.Context;
import android.text.InputType;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.ToggleButton;

import androidx.annotation.Nullable;

import com.winlator.R;
import com.winlator.core.AppUtils;
import com.winlator.core.EnvVars;
import com.winlator.core.UnitUtils;
import com.winlator.ui.ModernSpinner;
import com.winlator.ui.theme.AppThemeState;

import java.util.Arrays;

public class EnvVarsView extends FrameLayout {
    public static final String[][] knownEnvVars = {
        {"ZINK_DESCRIPTORS", "SELECT", "auto", "lazy", "cached", "notemplates", "db"},
        {"ZINK_DEBUG", "SELECT_MULTIPLE", "nir", "spirv", "tgsi", "validation", "sync", "compact", "noreorder", "fasttex", "gpl", "rp", "norp", "flushsync", "noshobj", "optimal_keys", "noopt", "nobgc", "mem", "fastclears", "memtrace", "memleak", "fast", "nofence", "shaders"},
        {"ZINK_CONTEXT_THREADED", "CHECKBOX", "0", "1"},
        {"WINEESYNC", "CHECKBOX", "0", "1"},
        {"WINEDLLOVERRIDES", "TEXT"},
        {"DXVK_LOG_LEVEL", "SELECT", "none", "error", "warn", "info", "debug"},
        {"DXVK_ASYNC", "CHECKBOX", "0", "1"},
        {"GALLIUM_HUD", "TEXT"},
        {"MESA_SHADER_CACHE_DISABLE", "CHECKBOX", "false", "true"},
        {"mesa_glthread", "CHECKBOX", "false", "true"},
        {"MESA_EXTENSION_MAX_YEAR", "NUMBER"},
        {"MESA_GL_VERSION_OVERRIDE", "TEXT"},
        {"PULSE_LATENCY_MSEC", "NUMBER"},
        {"WINE_DO_NOT_CREATE_DXGI_DEVICE_MANAGER", "CHECKBOX", "0", "1"},
        {"ZINK_CONTEXT_MODE", "SELECT", "base", "auto", "threaded"},
        {"MESA_SHADER_CACHE_MAX_SIZE", "SELECT", "512MB", "1024MB", "2048MB", "4096MB"},
        {"MESA_VK_WSI_DEBUG", "SELECT", "sw"},
        {"LIBGL_ALWAYS_SOFTWARE", "CHECKBOX", "0", "1"},
        {"DRAW_USE_LLVM", "CHECKBOX", "0", "1"},
        {"vblank_mode", "CHECKBOX", "0", "1"},
        {"WINE_DISABLE_FULLSCREEN_HACK", "CHECKBOX", "0", "1"},
        {"WINE_NEW_MEDIASOURCE", "CHECKBOX", "0", "1"},
        {"IR3_SHADER_DEBUG", "SELECT_MULTIPLE", "nouboopt", "nopreamble", "noearlypreamble"},
    };
    private final LinearLayout container;
    private final TextView emptyTextView;
    private final LayoutInflater inflater;

    private interface GetValueCallback {
        String call();
    }

    public EnvVarsView(Context context) {
        this(context, null);
    }

    public EnvVarsView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public EnvVarsView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        this(context, attrs, defStyleAttr, 0);
    }

    public EnvVarsView(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        AppThemeState.init(context.getApplicationContext());
        inflater = LayoutInflater.from(context);
        container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addView(container);

        emptyTextView = new TextView(context);
        emptyTextView.setText(R.string.no_items_to_display);
        emptyTextView.setTextColor(AppUtils.getThemeColor(context, R.attr.colorPrimaryText));
        emptyTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        emptyTextView.setGravity(Gravity.CENTER);
        int padding = (int)UnitUtils.dpToPx(16);
        emptyTextView.setPadding(padding, padding, padding, padding);
        addView(emptyTextView);
    }

    private String[] findKnownEnvVar(String name) {
        for (String[] values : knownEnvVars) if (values[0].equals(name)) return values;
        return null;
    }

    public String getEnvVars() {
        EnvVars envVars = new EnvVars();
        for (int i = 0; i < container.getChildCount(); i++) {
            View child = container.getChildAt(i);
            GetValueCallback getValueCallback = (GetValueCallback)child.getTag();
            String name = ((TextView)child.findViewById(R.id.TextView)).getText().toString();
            String value = getValueCallback.call().trim().replace(" ", "");
            if (!value.isEmpty()) envVars.put(name, value);
        }
        return envVars.toString();
    }

    public boolean containsName(String name) {
        for (int i = 0; i < container.getChildCount(); i++) {
            View child = container.getChildAt(i);
            String text = ((TextView)child.findViewById(R.id.TextView)).getText().toString();
            if (name.equals(text)) return true;
        }
        return false;
    }

    public void add(String name, String value) {
        final Context context = getContext();
        final View itemView = inflater.inflate(R.layout.env_vars_list_item, container, false);
        TextView nameView = itemView.findViewById(R.id.TextView);
        nameView.setText(name);
        nameView.setTextColor(AppThemeState.getCurrentOnSurfaceArgb());

        String[] knownEnvVar = findKnownEnvVar(name);
        GetValueCallback getValueCallback;

        String type = knownEnvVar != null ? knownEnvVar[1] : "TEXT";

        switch (type) {
            case "CHECKBOX":
                final ToggleButton toggleButton = itemView.findViewById(R.id.ToggleButton);
                toggleButton.setBackground(com.winlator.ui.ModernLegacyButtons.createToggleBackground(
                    context.getResources().getDisplayMetrics().density, 52, 28));
                toggleButton.setVisibility(VISIBLE);
                toggleButton.setChecked(value.equals("1") || value.equals("true"));
                getValueCallback = () -> toggleButton.isChecked() ? knownEnvVar[3] : knownEnvVar[2];
                break;
            case "SELECT":
                String[] items = Arrays.copyOfRange(knownEnvVar, 2, knownEnvVar.length);
                final Spinner spinner = itemView.findViewById(R.id.Spinner);
                spinner.setAdapter(new ArrayAdapter<>(context, R.layout.spinner_dropdown_item, items));
                AppUtils.setSpinnerSelectionFromValue(spinner, value);
                ModernSpinner.style(spinner);
                spinner.setVisibility(VISIBLE);
                getValueCallback = () -> spinner.getSelectedItem().toString();
                break;
            case "SELECT_MULTIPLE":
                final MultiSelectionComboBox comboBox = itemView.findViewById(R.id.MultiSelectionComboBox);
                comboBox.setItems(Arrays.copyOfRange(knownEnvVar, 2, knownEnvVar.length));
                comboBox.setSelectedItems(value.split(","));
                comboBox.setBackground(ModernSpinner.createComboBackground(
                    context.getResources().getDisplayMetrics().density));
                comboBox.setTextColor(AppThemeState.getCurrentOnSurfaceArgb());
                ModernSpinner.applyDropdownArrow(comboBox, context,
                    context.getResources().getDisplayMetrics().density);
                comboBox.setVisibility(VISIBLE);
                getValueCallback = comboBox::getSelectedItemsAsString;
                break;
            case "TEXT":
            case "NUMBER":
            default:
                final EditText editText = itemView.findViewById(R.id.EditText);
                editText.setTextColor(AppThemeState.getCurrentOnSurfaceArgb());
                editText.setHintTextColor(AppThemeState.getCurrentOnSurfaceVariantArgb());
                editText.setVisibility(VISIBLE);
                editText.setText(value);
                if (type.equals("NUMBER")) editText.setInputType(InputType.TYPE_CLASS_NUMBER);
                getValueCallback = () -> editText.getText().toString();
                break;
        }

        itemView.setTag(getValueCallback);
        android.widget.ImageButton removeButton = itemView.findViewById(R.id.BTRemove);
        removeButton.setImageTintList(android.content.res.ColorStateList.valueOf(
            AppThemeState.getCurrentOnSurfaceVariantArgb()));
        removeButton.setOnClickListener((v) -> {
            container.removeView(itemView);
            if (container.getChildCount() == 0) emptyTextView.setVisibility(View.VISIBLE);
        });
        container.addView(itemView);
        emptyTextView.setVisibility(View.GONE);
    }

    public void setEnvVars(EnvVars envVars) {
        container.removeAllViews();
        for (String name : envVars) add(name, envVars.get(name));
    }
}
