package com.winlator.contentdialog;

import android.content.Context;
import android.view.View;
import android.widget.AdapterView;
import android.widget.CheckBox;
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
import java.util.Locale;

public class DXVKConfigDialog extends ContentDialog {
    public static final int DXVK_TYPE_NONE = 0;
    public static final int DXVK_TYPE_ASYNC = 1;
    public static final int DXVK_TYPE_GPLASYNC = 2;

    /** Classifies a DXVK version identifier by its async patch flavor. */
    public static int getDXVKType(String version) {
        if (version == null) return DXVK_TYPE_NONE;
        String v = version.toLowerCase(Locale.ENGLISH);
        if (v.contains("gplasync")) return DXVK_TYPE_GPLASYNC;
        if (v.contains("async")) return DXVK_TYPE_ASYNC;
        return DXVK_TYPE_NONE;
    }
    public static final String[] DXVK_HUD_OPTIONS = {"devinfo", "fps", "frametimes", "submissions", "drawcalls", "pipelines", "descriptors", "memory", "gpuload", "version", "api", "cs", "compiler", "samplers", "scale=0.5", "scale=0.7", "scale=1.0"};

    public DXVKConfigDialog(String graphicsDriver, final View anchor) {
        super(anchor.getContext(), R.layout.dxvk_config_dialog);
        setIcon(R.drawable.icon_display_settings);
        Context context = anchor.getContext();
        setTitle("DXVK "+context.getString(R.string.configuration));

        final Spinner sVersion = findViewById(R.id.SVersion);
        final CheckBox cbAsync = findViewById(R.id.CBAsync);
        final CheckBox cbAsyncCache = findViewById(R.id.CBAsyncCache);
        final Spinner sFramerate = findViewById(R.id.SFramerate);
        final Spinner sMaxDeviceMemory = findViewById(R.id.SMaxDeviceMemory);
        final Spinner sCustomDevice = findViewById(R.id.SCustomDevice);
        final Spinner sDDrawWrapper = findViewById(R.id.SDDrawWrapper);
        final MultiSelectionComboBox mscbDxvkHud = findViewById(R.id.MSCBDxvkHud);

        mscbDxvkHud.setPopupWindowWidth(300);
        mscbDxvkHud.setDisplayText(context.getString(R.string.multiselection_combobox_display_text));
        mscbDxvkHud.setItems(DXVK_HUD_OPTIONS);

        KeyValueSet config = new KeyValueSet(anchor.getTag());
        AppUtils.setSpinnerSelectionFromIdentifier(sFramerate, config.get("framerate", "0"));
        AppUtils.setSpinnerSelectionFromMemorySize(sMaxDeviceMemory, config.get("maxDeviceMemory", "0"));
        AppUtils.setSpinnerSelectionFromIdentifier(sDDrawWrapper, config.get("ddrawWrapper", DXWrappers.WINED3D));

        String dxvkHudVal = config.get("dxvkHud", "");
        if (!dxvkHudVal.isEmpty()) mscbDxvkHud.setSelectedItems(dxvkHudVal.contains(":") ? dxvkHudVal.split(":") : dxvkHudVal.split(","));

        String version = config.get("version");
        String defaultVersion = DefaultVersion.DXVK(context, graphicsDriver);
        GeneralComponents.loadSpinner(GeneralComponents.Type.DXVK, sVersion, version, defaultVersion);

        Object selectedVersion = sVersion.getSelectedItem();
        int initialDxvkType = getDXVKType(selectedVersion != null ? selectedVersion.toString() : version);
        // Async builds used to get DXVK_ASYNC unconditionally (version name
        // match in setEnvVars); keep that as the default for configs saved
        // before this checkbox existed, an explicit async=0 still wins.
        cbAsync.setChecked(config.getBoolean("async", initialDxvkType != DXVK_TYPE_NONE));
        cbAsyncCache.setChecked(config.getBoolean("asyncCache"));
        updateAsyncVisibility(cbAsync, cbAsyncCache, initialDxvkType);

        sVersion.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                Object item = parent.getItemAtPosition(position);
                updateAsyncVisibility(cbAsync, cbAsyncCache, getDXVKType(item != null ? item.toString() : null));
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                updateAsyncVisibility(cbAsync, cbAsyncCache, DXVK_TYPE_NONE);
            }
        });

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

            newConfig.put("async", cbAsync.isChecked() && cbAsync.getVisibility() == View.VISIBLE ? "1" : "0");
            newConfig.put("asyncCache", cbAsyncCache.isChecked() && cbAsyncCache.getVisibility() == View.VISIBLE ? "1" : "0");

            anchor.setTag(newConfig.toString());
        });
    }

    private static void updateAsyncVisibility(CheckBox cbAsync, CheckBox cbAsyncCache, int dxvkType) {
        cbAsync.setVisibility(dxvkType == DXVK_TYPE_NONE ? View.GONE : View.VISIBLE);
        cbAsyncCache.setVisibility(dxvkType == DXVK_TYPE_GPLASYNC ? View.VISIBLE : View.GONE);
    }

    public static void setEnvVars(Context context, KeyValueSet config, EnvVars envVars) {
        int dxvkType = getDXVKType(config.get("version"));
        // Legacy configs without an "async" key keep the old behavior of
        // async being on for async/gplasync builds.
        if (dxvkType != DXVK_TYPE_NONE && config.getBoolean("async", true))
            envVars.put("DXVK_ASYNC", "1");
        if (dxvkType == DXVK_TYPE_GPLASYNC && config.getBoolean("asyncCache"))
            envVars.put("DXVK_GPLASYNCCACHE", "1");
        envVars.put("DXVK_STATE_CACHE_PATH", RootFS.getDosUserCachePath());
        envVars.put("DXVK_LOG_LEVEL", "none");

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

        // Range-check validation costs CPU on every constant buffer update and is
        // disabled by default in DXVK; keep it opt-out because a bad buffer range
        // can fault the GPU on some drivers.
        if (!config.get("constantBufferRangeCheck", "1").equals("0")) {
            content += "d3d11.constantBufferRangeCheck = \"True\"\n\n";
        }

        String cachedDynamicResources = config.get("cachedDynamicResources", "");
        if (!cachedDynamicResources.isEmpty()) {
            content += "d3d11.cachedDynamicResources = "+cachedDynamicResources+"\n";
        }

        String numBackBuffers = config.get("numBackBuffers", "");
        if (!numBackBuffers.isEmpty()) {
            content += "dxgi.numBackBuffers = "+numBackBuffers+"\n";
        }

        content += "[GTA5.exe]\n";
        content += "dxgi.maxDeviceMemory = 512\n";
        content += "dxgi.maxSharedMemory = 512\n";
        return content;
    }
}