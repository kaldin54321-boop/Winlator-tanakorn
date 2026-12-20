package com.winlator.box64;

import android.content.Context;
import android.widget.EditText;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;

import com.winlator.R;
import com.winlator.contentdialog.ContentDialog;
import com.winlator.core.AppUtils;
import com.winlator.ui.theme.AppThemeState;
import com.winlator.core.ArrayUtils;
import com.winlator.core.EnvVars;
import com.winlator.core.FileUtils;
import com.winlator.core.StringUtils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

public class Box64EditPresetDialog extends ContentDialog {
    private final Context context;
    private final Box64Preset preset;
    private final boolean readonly;
    private Runnable onConfirmCallback;
    private Box64PresetEnvVarsView envVarsListView;

    public Box64EditPresetDialog(@NonNull Context context, String presetId) {
        super(context, R.layout.box64_edit_preset_dialog);
        AppThemeState.init(context.getApplicationContext());
        this.context = context;
        preset = presetId != null ? Box64PresetManager.getPreset(context, presetId) : null;
        readonly = preset != null && !preset.isCustom();
        setTitle(StringUtils.getString(context, "box64_preset"));
        setIcon(R.drawable.icon_env_var);

        final EditText etName = findViewById(R.id.ETName);
        etName.getLayoutParams().width = AppUtils.getPreferredDialogWidth(context);
        etName.setEnabled(!readonly);
        if (preset != null) {
            etName.setText(preset.name);
        }
        else etName.setText(context.getString(R.string.preset)+"-"+ Box64PresetManager.getNextPresetId(context));
        loadEnvVarsList();

        super.setOnConfirmCallback(() -> {
            String name = etName.getText().toString().trim();
            if (name.isEmpty()) return;
            name = name.replaceAll("[,\\|]+", "");
            Box64PresetManager.editPreset(context, preset != null ? preset.id : null, name, getEnvVars());
            if (onConfirmCallback != null) onConfirmCallback.run();
        });
    }

    @Override
    public void setOnConfirmCallback(Runnable onConfirmCallback) {
        this.onConfirmCallback = onConfirmCallback;
    }

    private EnvVars getEnvVars() {
        return envVarsListView != null ? envVarsListView.getEnvVars() : new EnvVars();
    }

    private void loadEnvVarsList() {
        try {
            LinearLayout parent = findViewById(R.id.LLContent);
            JSONArray data = new JSONArray(FileUtils.readString(context, "box64/env_vars.json"));
            EnvVars envVars = preset != null ? Box64PresetManager.getEnvVars(context, preset.id) : null;

            // Modern Compose rows (switch / single-choice dropdown per variable)
            // replace the legacy Spinner/ToggleButton list items.
            java.util.ArrayList<Box64PresetEnvVarsView.Item> items = new java.util.ArrayList<>();
            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.getJSONObject(i);
                final String name = item.getString("name");
                String suffix = name.replace("BOX64_", "").toLowerCase(Locale.ENGLISH);
                String helpText = StringUtils.getString(context, "box64_env_var_help__"+suffix);
                if (helpText == null || helpText.isEmpty()) helpText = context.getString(R.string.box64_env_var_no_help);
                String[] values = ArrayUtils.toStringArray(item.getJSONArray("values"));
                String value = envVars != null && envVars.has(name) ? envVars.get(name) : item.getString("defaultValue");
                items.add(new Box64PresetEnvVarsView.Item(
                    name, java.util.Arrays.asList(values), value,
                    item.optBoolean("toggleSwitch", false), readonly, helpText));
            }

            envVarsListView = new Box64PresetEnvVarsView(context);
            envVarsListView.setItems(items);
            parent.removeAllViews();
            parent.addView(envVarsListView, new LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        catch (JSONException e) {}
    }
}
