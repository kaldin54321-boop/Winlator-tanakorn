package com.winlator.contentdialog;

import android.content.Context;
import android.view.View;
import android.widget.Spinner;

import com.winlator.R;
import com.winlator.container.DXWrappers;
import com.winlator.core.AppUtils;
import com.winlator.core.DefaultVersion;
import com.winlator.core.EnvVars;
import com.winlator.core.FileUtils;
import com.winlator.core.GeneralComponents;
import com.winlator.core.KeyValueSet;
import com.winlator.core.StringUtils;
import com.winlator.widget.GPUCardAdapter;
import com.winlator.widget.MultiSelectionComboBox;
import com.winlator.xenvironment.RootFS;

import java.io.File;

/**
 * panDXVK uses the DXVK configuration surface unchanged; only the version
 * package type differs (downloadable .wcp packages from isygold/panDXVK).
 */
public class PanDXVKConfigDialog extends ContentDialog {
    public PanDXVKConfigDialog(String graphicsDriver, final View anchor) {
        super(anchor.getContext(), R.layout.pandxvk_config_dialog);
        setIcon(R.drawable.icon_display_settings);
        Context context = anchor.getContext();
        setTitle("panDXVK "+context.getString(R.string.configuration));

        final Spinner sVersion = findViewById(R.id.SVersion);
        final Spinner sFramerate = findViewById(R.id.SFramerate);
        final Spinner sMaxDeviceMemory = findViewById(R.id.SMaxDeviceMemory);
        final Spinner sCustomDevice = findViewById(R.id.SCustomDevice);
        final Spinner sDDrawWrapper = findViewById(R.id.SDDrawWrapper);
        final MultiSelectionComboBox mscbDxvkHud = findViewById(R.id.MSCBDxvkHud);
        final android.widget.CheckBox cbForceTranscode = findViewById(R.id.CBForceTranscode);

        mscbDxvkHud.setPopupWindowWidth(300);
        mscbDxvkHud.setDisplayText(context.getString(R.string.multiselection_combobox_display_text));
        mscbDxvkHud.setItems(DXVKConfigDialog.DXVK_HUD_OPTIONS);

        KeyValueSet config = new KeyValueSet(anchor.getTag());
        AppUtils.setSpinnerSelectionFromIdentifier(sFramerate, config.get("framerate", "0"));
        AppUtils.setSpinnerSelectionFromMemorySize(sMaxDeviceMemory, config.get("maxDeviceMemory", "0"));
        AppUtils.setSpinnerSelectionFromIdentifier(sDDrawWrapper, config.get("ddrawWrapper", DXWrappers.WINED3D));

        String dxvkHudVal = config.get("dxvkHud", "");
        if (!dxvkHudVal.isEmpty()) mscbDxvkHud.setSelectedItems(dxvkHudVal.contains(":") ? dxvkHudVal.split(":") : dxvkHudVal.split(","));
        cbForceTranscode.setChecked(config.getBoolean("forceTranscode"));

        String version = config.get("version");
        String defaultVersion = DefaultVersion.PANDXVK();
        GeneralComponents.loadSpinner(GeneralComponents.Type.PANDXVK, sVersion, version, defaultVersion);

        GPUCardAdapter adapter = new GPUCardAdapter(context, R.layout.spinner_dropdown_item, R.string.none);
        sCustomDevice.setAdapter(adapter);

        String customDevice = config.get("customDevice");
        if (customDevice.contains(":")) {
            try {
                int deviceId = Integer.parseInt(customDevice.split(":")[0], 16);
                sCustomDevice.setSelection(adapter.getPositionByDeviceId(deviceId));
            }
            catch (NumberFormatException e) {}
        }

        setOnConfirmCallback(() -> {
            KeyValueSet newConfig = new KeyValueSet();
            newConfig.put("version", sVersion.getSelectedItem().toString());
            newConfig.put("framerate", StringUtils.parseNumber(sFramerate.getSelectedItem()));
            newConfig.put("maxDeviceMemory", StringUtils.parseMemorySize(sMaxDeviceMemory.getSelectedItem()));

            String ddrawWrapper = StringUtils.parseIdentifier(sDDrawWrapper.getSelectedItem());
            if (!ddrawWrapper.equals(DXWrappers.WINED3D)) newConfig.put("ddrawWrapper", ddrawWrapper);

            GPUCardAdapter.GPUCard gpuCard = (GPUCardAdapter.GPUCard)sCustomDevice.getSelectedItem();
            if (gpuCard.deviceId > 0) {
                newConfig.put("customDevice", String.format("%04x", gpuCard.deviceId)+":"+String.format("%04x", gpuCard.vendorId)+":"+gpuCard.name);
            }

            String[] selectedDxvkHud = mscbDxvkHud.getSelectedItems();
            if (selectedDxvkHud.length > 0) newConfig.put("dxvkHud", String.join(":", selectedDxvkHud));

            newConfig.put("forceTranscode", cbForceTranscode.isChecked() ? "1" : "0");

            anchor.setTag(newConfig.toString());
        });
    }

    public static void setEnvVars(Context context, KeyValueSet config, EnvVars envVars) {
        envVars.put("DXVK_STATE_CACHE_PATH", RootFS.getDosUserCachePath());
        envVars.put("DXVK_LOG_LEVEL", "none");

        if (config.getBoolean("forceTranscode")) envVars.put("PANDXVK_FORCE_TRANSCODE", "1");

        String dxvkHud = config.get("dxvkHud", "").replace(":", ",");
        if (!dxvkHud.isEmpty()) envVars.put("DXVK_HUD", dxvkHud);

        File rootDir = RootFS.find(context).getRootDir();
        File dxvkConfigFile = new File(rootDir, RootFS.USER_CONFIG_PATH+"/dxvk.conf");

        FileUtils.delete(dxvkConfigFile);
        String content = getDXVKConfigContent(config);
        if (FileUtils.writeString(dxvkConfigFile, content)) {
            envVars.put("DXVK_CONFIG_FILE", RootFS.getDosUserConfigPath()+"\\dxvk.conf");
        }
    }

    private static String getDXVKConfigContent(KeyValueSet config) {
        String content = "";

        String maxDeviceMemory = config.get("maxDeviceMemory");
        if (!maxDeviceMemory.isEmpty() && !maxDeviceMemory.equals("0")) {
            content += "dxgi.maxDeviceMemory = "+maxDeviceMemory+"\n";
            content += "dxgi.maxSharedMemory = "+maxDeviceMemory+"\n";
        }

        String framerate = config.get("framerate");
        if (!framerate.isEmpty() && !framerate.equals("0")) {
            content += "dxgi.maxFrameRate = "+framerate+"\n";
            content += "d3d9.maxFrameRate = "+framerate+"\n";
        }

        String customDevice = config.get("customDevice");
        if (customDevice.contains(":")) {
            String[] parts = customDevice.split(":");
            content += "dxgi.customDeviceId = "+parts[0]+"\n";
            content += "dxgi.customVendorId = "+parts[1]+"\n";

            content += "d3d9.customDeviceId = "+parts[0]+"\n";
            content += "d3d9.customVendorId = "+parts[1]+"\n";

            content += "dxgi.customDeviceDesc = \""+parts[2]+"\"\n";
            content += "d3d9.customDeviceDesc = \""+parts[2]+"\"\n";
        }

        content += "d3d11.constantBufferRangeCheck = \"True\"\n\n";

        content += "[GTA5.exe]\n";
        content += "dxgi.maxDeviceMemory = 512\n";
        content += "dxgi.maxSharedMemory = 512\n";
        return content;
    }
}
