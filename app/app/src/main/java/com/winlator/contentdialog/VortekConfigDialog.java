package com.winlator.contentdialog;

import android.content.Context;
import android.text.TextUtils;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.Spinner;
import android.widget.TextView;

import com.winlator.R;
import com.winlator.core.AdrenotoolsDrivers;
import com.winlator.core.AppUtils;
import com.winlator.core.Callback;
import com.winlator.core.EnvVars;
import com.winlator.core.GPUHelper;
import com.winlator.core.GeneralComponents;
import com.winlator.core.KeyValueSet;
import com.winlator.core.PanvkDriver;
import com.winlator.core.StringUtils;
import com.winlator.widget.MultiSelectionComboBox;
import com.winlator.xenvironment.components.VortekRendererComponent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class VortekConfigDialog extends ContentDialog {
    public static final String DEFAULT_VK_MAX_VERSION = GPUHelper.vkVersionMajor(VortekRendererComponent.VK_MAX_VERSION)+"."+GPUHelper.vkVersionMinor(VortekRendererComponent.VK_MAX_VERSION);
    private static final GPUHelper.VkPresentMode DEFAULT_PRESENT_MODE = GPUHelper.VkPresentMode.MAILBOX;

    /**
     * Vortek driver modes. PanVK used to be a standalone Vulkan slot; it now
     * runs through the Vortek renderer (which owns the guest ICD) with a
     * PanVK driver loaded host-side, so both live in one dialog.
     */
    public static final String DRIVER_SYSTEM = "system";
    public static final String DRIVER_ADRENOTOOLS = "adrenotools";
    public static final String DRIVER_PANVK = "panvk";

    public VortekConfigDialog(final View anchor) {
        super(anchor.getContext(), R.layout.vortek_config_dialog);
        Context context = anchor.getContext();
        setIcon(R.drawable.icon_display_settings);
        setTitle("Vortek "+context.getString(R.string.configuration));

        final Spinner sVortekDriver = findViewById(R.id.SVortekDriver);
        final View llAdrenotoolsSection = findViewById(R.id.LLAdrenotoolsSection);
        final View llPanvkSection = findViewById(R.id.LLPanvkSection);
        final Spinner sAdrenotoolsDriver = findViewById(R.id.SAdrenotoolsDriver);
        final Spinner sPanvkDriver = findViewById(R.id.SPanvkDriver);
        final TextView tvPanvkDriverStatus = findViewById(R.id.TVPanvkDriverStatus);
        final Spinner sVkMaxVersion = findViewById(R.id.SVkMaxVersion);
        final Spinner sMaxDeviceMemory = findViewById(R.id.SMaxDeviceMemory);
        final Spinner sPresentMode = findViewById(R.id.SPresentMode);
        final Spinner sImageCacheSize = findViewById(R.id.SImageCacheSize);
        final Spinner sResourceMemoryType = findViewById(R.id.SResourceMemoryType);
        final CheckBox cbTurnipGlitchFix = findViewById(R.id.CBTurnipGlitchFix);
        final Spinner sPanvkHeapMb = findViewById(R.id.SPanvkHeapMb);
        final Spinner sPanvkPolyHeapMb = findViewById(R.id.SPanvkPolyHeapMb);
        final Spinner sPanvkTilerHeapMb = findViewById(R.id.SPanvkTilerHeapMb);
        final CheckBox cbPanvkStencilLate = findViewById(R.id.CBStencilLate);
        final CheckBox cbPanvkTrace = findViewById(R.id.CBTrace);
        final CheckBox cbPanvkAtomStride = findViewById(R.id.CBPanvkAtomStride);
        final CheckBox cbPanvkFristOneWrapper = findViewById(R.id.CBPanvkFristOneWrapper);
        final MultiSelectionComboBox mscbExposedExtensions = findViewById(R.id.MSCBExposedExtensions);
        final MultiSelectionComboBox mscbTuDebug = findViewById(R.id.MSCBTuDebug);

        mscbExposedExtensions.setPopupWindowWidth(360);
        mscbExposedExtensions.setDisplayText(context.getString(R.string.multiselection_combobox_display_text));

        mscbTuDebug.setPopupWindowWidth(300);
        mscbTuDebug.setDisplayText(context.getString(R.string.multiselection_combobox_display_text));

        KeyValueSet config = new KeyValueSet(anchor.getTag());
        final String initialMode = resolveDriverMode(context, config);

        // The custom driver modes follow the GPU vendor: PanVK needs Mali,
        // Adrenotools targets Adreno. System stays universal. Only the
        // vendor's own bundled packages are seeded, before any spinner reads
        // the driver directory.
        final boolean maliGpu = GPUHelper.isMaliGpu(context);
        final boolean adrenoGpu = GPUHelper.isAdrenoGpu(context);
        if (maliGpu) PanvkDriver.ensureBundledDriver(context);
        if (adrenoGpu) AdrenotoolsDrivers.ensureBundledDrivers(context);

        final ArrayList<String> modeIds = new ArrayList<>();
        modeIds.add(DRIVER_SYSTEM);
        if (adrenoGpu) modeIds.add(DRIVER_ADRENOTOOLS);
        if (maliGpu) modeIds.add(DRIVER_PANVK);

        final String[] modeItems = new String[modeIds.size()];
        for (int i = 0; i < modeIds.size(); i++) {
            String mode = modeIds.get(i);
            modeItems[i] = DRIVER_ADRENOTOOLS.equals(mode) ? context.getString(R.string.adrenotools_driver)
                         : DRIVER_PANVK.equals(mode) ? "PanVK"
                         : context.getString(R.string.system);
        }
        sVortekDriver.setAdapter(new ArrayAdapter<>(context, R.layout.spinner_dropdown_item, modeItems));
        int initialModePosition = modeIds.indexOf(initialMode);
        sVortekDriver.setSelection(Math.max(initialModePosition, 0), false);

        // Drivers are imported, downloaded and removed from the Contents Manager;
        // these spinners only select the active package.
        GeneralComponents.loadSpinner(GeneralComponents.Type.ADRENOTOOLS_DRIVER, sAdrenotoolsDriver,
            AdrenotoolsDrivers.resolveDriverName(config.get("adrenotoolsDriver")), AdrenotoolsDrivers.getDefaultDriverName(),
            item -> !item.equalsIgnoreCase("System") && !PanvkDriver.isPanvkDriver(context, item));

        GeneralComponents.loadSpinner(GeneralComponents.Type.ADRENOTOOLS_DRIVER, sPanvkDriver,
            getPanvkDriverName(context, config), PanvkDriver.getDefaultDriver(context),
            item -> PanvkDriver.isPanvkDriver(context, item));

        mscbTuDebug.setItems(getVortekTuDebugOptions(context,
            activeDriverName(initialMode, sAdrenotoolsDriver, sPanvkDriver)));

        String exposedDeviceExtensionsVal = config.get("exposedDeviceExtensions", "all");
        if (exposedDeviceExtensionsVal.contains("|")) exposedDeviceExtensionsVal = "all";
        final String savedExposedExtensionsVal = exposedDeviceExtensionsVal;

        // On a fresh config the GPU-required flags are pre-selected via
        // processVortekTuDebug(). Once customized, the stored selection is
        // shown verbatim (intersected with the offered options) so OK always
        // applies the user's changes; required flags are still re-enforced
        // at launch in setEnvVars().
        String storedTuDebug = config.get("tuDebug", "");
        if (storedTuDebug.isEmpty()) {
            mscbTuDebug.setSelectedItems(processVortekTuDebug(context, "", activeDriverName(initialMode, sAdrenotoolsDriver, sPanvkDriver)).split(":"));
        }
        else {
            java.util.Set<String> allowed = new java.util.HashSet<>(java.util.Arrays.asList(mscbTuDebug.getItems()));
            java.util.ArrayList<String> visible = new java.util.ArrayList<>();
            for (String part : TurnipConfigDialog.parseTuDebugSelection(storedTuDebug)) {
                if (allowed.contains(part)) visible.add(part);
            }
            mscbTuDebug.setSelectedItems(visible.toArray(new String[0]));
        }

        cbTurnipGlitchFix.setChecked(config.getBoolean("turnipGlitchFix"));

        Callback<String> updateExposedExtensions = (driverName) -> {
            String[] availableExtensions = GPUHelper.vkGetDeviceExtensions(context, driverName);
            mscbExposedExtensions.setItems(availableExtensions);

            if (savedExposedExtensionsVal.equals("all")) {
                mscbExposedExtensions.setSelectedItems(availableExtensions);
            }
            else if (!savedExposedExtensionsVal.isEmpty()) {
                String[] selectedItems = savedExposedExtensionsVal.split(":");
                mscbExposedExtensions.setSelectedItems(selectedItems);
            }
        };

        Runnable updateGlitchFixVisibility = () -> {
            String driverName = activeDriverName(currentMode(sVortekDriver, modeIds), sAdrenotoolsDriver, sPanvkDriver);
            String driverNameLower = driverName.toLowerCase(Locale.ROOT);

            if (driverName.equalsIgnoreCase("System") || driverNameLower.contains("qualcomm")) {
                cbTurnipGlitchFix.setVisibility(View.GONE);
            }
            else if (driverNameLower.contains("turnip")) {
                cbTurnipGlitchFix.setVisibility(View.VISIBLE);
            }
            else {
                cbTurnipGlitchFix.setVisibility(View.GONE);
            }
        };

        Runnable updateSections = () -> {
            String mode = currentMode(sVortekDriver, modeIds);
            llAdrenotoolsSection.setVisibility(mode.equals(DRIVER_ADRENOTOOLS) ? View.VISIBLE : View.GONE);
            llPanvkSection.setVisibility(mode.equals(DRIVER_PANVK) ? View.VISIBLE : View.GONE);
            updateGlitchFixVisibility.run();
            updateExposedExtensions.call(activeDriverName(mode, sAdrenotoolsDriver, sPanvkDriver));
            refreshTuDebugOptions(context, mscbTuDebug, activeDriverName(mode, sAdrenotoolsDriver, sPanvkDriver));
            updatePanvkDriverStatus(context, sPanvkDriver, tvPanvkDriverStatus);
        };

        sVortekDriver.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                updateSections.run();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });

        sAdrenotoolsDriver.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (!currentMode(sVortekDriver, modeIds).equals(DRIVER_ADRENOTOOLS)) return;
                String driverName = selectedItem(sAdrenotoolsDriver, "System");
                updateGlitchFixVisibility.run();
                updateExposedExtensions.call(driverName);
                refreshTuDebugOptions(context, mscbTuDebug, driverName);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });

        sPanvkDriver.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                updatePanvkDriverStatus(context, sPanvkDriver, tvPanvkDriverStatus);
                if (!currentMode(sVortekDriver, modeIds).equals(DRIVER_PANVK)) return;
                refreshTuDebugOptions(context, mscbTuDebug, selectedItem(sPanvkDriver, "System"));
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                tvPanvkDriverStatus.setVisibility(View.GONE);
            }
        });

        updateSections.run();

        AppUtils.setSpinnerSelectionFromValue(sVkMaxVersion, config.get("vkMaxVersion", DEFAULT_VK_MAX_VERSION));
        AppUtils.setSpinnerSelectionFromMemorySize(sMaxDeviceMemory, config.get("maxDeviceMemory", "0"));
        sPresentMode.setSelection(config.getInt("presentMode", DEFAULT_PRESENT_MODE.ordinal()), false);
        AppUtils.setSpinnerSelectionFromNumber(sImageCacheSize, config.get("imageCacheSize", String.valueOf(VortekRendererComponent.IMAGE_CACHE_SIZE)));
        sResourceMemoryType.setSelection(config.getInt("resourceMemoryType"));

        // PanVK heap/behavior knobs (host-process environment, applied by
        // PanvkRendererComponent before the driver is opened).
        selectMemorySize(sPanvkHeapMb, config.get("heapMb"));
        selectMemorySize(sPanvkTilerHeapMb, config.get("tilerHeapMb"));
        selectMemorySize(sPanvkPolyHeapMb, config.get("polyHeapMb"));
        cbPanvkStencilLate.setChecked(config.getBoolean("stencilLate"));
        cbPanvkTrace.setChecked(config.getBoolean("trace"));
        cbPanvkAtomStride.setChecked(config.getBoolean("atomStride"));
        cbPanvkFristOneWrapper.setChecked(config.getBoolean("fristoneWrapper"));
        if (!PanvkDriver.hasWrapper(context)) cbPanvkFristOneWrapper.setVisibility(View.GONE);

        setOnConfirmCallback(() -> {
            String mode = currentMode(sVortekDriver, modeIds);

            KeyValueSet newConfig = new KeyValueSet();
            newConfig.put("vortekDriver", mode);
            newConfig.put("adrenotoolsDriver", selectedItem(sAdrenotoolsDriver, ""));
            newConfig.put("panvkDriver", selectedItem(sPanvkDriver, ""));
            newConfig.put("vkMaxVersion", StringUtils.parseNumber(sVkMaxVersion.getSelectedItem(), "0"));
            newConfig.put("maxDeviceMemory", StringUtils.parseMemorySize(sMaxDeviceMemory.getSelectedItem()));
            newConfig.put("presentMode", sPresentMode.getSelectedItemPosition());
            newConfig.put("imageCacheSize", StringUtils.parseNumber(sImageCacheSize.getSelectedItem()));
            newConfig.put("resourceMemoryType", sResourceMemoryType.getSelectedItemPosition());

            String[] selectedItems = mscbExposedExtensions.getSelectedItems();
            String[] currentAvailable = mscbExposedExtensions.getItems();
            if (selectedItems.length > 0) {
                if (currentAvailable != null && selectedItems.length == currentAvailable.length) {
                    newConfig.put("exposedDeviceExtensions", "all");
                }
                else newConfig.put("exposedDeviceExtensions", String.join(":", selectedItems));
            }

            // Store the raw user selection verbatim so OK always applies.
            // GPU-required flags are (re-)applied in setEnvVars() instead.
            String[] selectedTuDebug = mscbTuDebug.getSelectedItems();
            newConfig.put("tuDebug", String.join(":", selectedTuDebug));

            if (cbTurnipGlitchFix.getVisibility() == View.VISIBLE) {
                newConfig.put("turnipGlitchFix", cbTurnipGlitchFix.isChecked() ? "1" : "0");
            }

            newConfig.put("heapMb", StringUtils.parseNumber(sPanvkHeapMb.getSelectedItem(), ""));
            newConfig.put("tilerHeapMb", StringUtils.parseNumber(sPanvkTilerHeapMb.getSelectedItem(), ""));
            newConfig.put("polyHeapMb", StringUtils.parseNumber(sPanvkPolyHeapMb.getSelectedItem(), ""));
            newConfig.put("stencilLate", cbPanvkStencilLate.isChecked() ? "1" : "0");
            newConfig.put("trace", cbPanvkTrace.isChecked() ? "1" : "0");
            newConfig.put("atomStride", cbPanvkAtomStride.isChecked() ? "1" : "0");
            newConfig.put("fristoneWrapper", cbPanvkFristOneWrapper.isChecked() ? "1" : "0");

            anchor.setTag(newConfig.toString());
        });
    }

    private static String selectedItem(Spinner spinner, String fallback) {
        Object selected = spinner.getSelectedItem();
        return selected != null ? selected.toString() : fallback;
    }

    private static String currentMode(Spinner sVortekDriver, List<String> modeIds) {
        int position = sVortekDriver.getSelectedItemPosition();
        return position >= 0 && position < modeIds.size() ? modeIds.get(position) : DRIVER_SYSTEM;
    }

    private static String activeDriverName(String mode, Spinner sAdrenotoolsDriver, Spinner sPanvkDriver) {
        if (DRIVER_PANVK.equals(mode)) return selectedItem(sPanvkDriver, "System");
        if (DRIVER_ADRENOTOOLS.equals(mode)) return selectedItem(sAdrenotoolsDriver, "System");
        return "System";
    }

    /**
     * Which driver mode a stored config selects. Configs written before the
     * PanVK merge have no {@code vortekDriver} key: they used
     * {@code adrenotoolsDriver} directly, and a PanVK package there means the
     * container ran on the old PanVK slot.
     */
    public static String resolveDriverMode(Context context, KeyValueSet config) {
        if (config == null) return DRIVER_SYSTEM;
        String mode = config.get("vortekDriver", "");
        if (mode.equals(DRIVER_ADRENOTOOLS) || mode.equals(DRIVER_PANVK) || mode.equals(DRIVER_SYSTEM)) return mode;

        String driver = config.get("adrenotoolsDriver", "");
        if (!driver.isEmpty() && !driver.equalsIgnoreCase("System")) {
            return PanvkDriver.isPanvkDriver(context, driver) ? DRIVER_PANVK : DRIVER_ADRENOTOOLS;
        }
        return DRIVER_SYSTEM;
    }

    /** Selected PanVK package, including legacy configs that stored it under adrenotoolsDriver. */
    public static String getPanvkDriverName(Context context, KeyValueSet config) {
        if (config == null) return "";
        String driver = config.get("panvkDriver", "");
        if (!driver.isEmpty()) return driver;
        String legacy = config.get("adrenotoolsDriver", "");
        return PanvkDriver.isPanvkDriver(context, legacy) ? legacy : "";
    }

    private static void selectMemorySize(Spinner spinner, String value) {
        if (value == null || value.isEmpty() || !AppUtils.setSpinnerSelectionFromNumber(spinner, value)) {
            spinner.setSelection(0, false);
        }
    }

    private static void updatePanvkDriverStatus(Context context, Spinner spinner, TextView status) {
        Object selected = spinner.getSelectedItem();
        String driver = selected != null ? selected.toString() : "";
        if (driver.isEmpty()) {
            status.setVisibility(View.GONE);
            return;
        }

        if (PanvkDriver.getLibraryPath(context, driver) == null) {
            status.setText(context.getString(R.string.panvk_driver_library_missing, driver));
            status.setVisibility(View.VISIBLE);
            return;
        }

        List<String> missing = PanvkDriver.getMissingLibraries(context, driver);
        if (!missing.isEmpty()) {
            status.setText(context.getString(R.string.panvk_driver_status_unloadable, TextUtils.join(", ", missing)));
            status.setVisibility(View.VISIBLE);
            return;
        }

        status.setVisibility(View.GONE);
    }

    public static void setEnvVars(Context context, KeyValueSet config, EnvVars envVars) {
        int presentModeIdx = config.getInt("presentMode", DEFAULT_PRESENT_MODE.ordinal());
        GPUHelper.VkPresentMode[] modes = GPUHelper.VkPresentMode.values();
        if (presentModeIdx < 0 || presentModeIdx >= modes.length) presentModeIdx = DEFAULT_PRESENT_MODE.ordinal();
        String presentMode = modes[presentModeIdx].value();
        envVars.put("MESA_VK_WSI_PRESENT_MODE", presentMode);

        String mode = resolveDriverMode(context, config);
        String activeDriver = DRIVER_PANVK.equals(mode)
            ? getPanvkDriverName(context, config)
            : AdrenotoolsDrivers.resolveDriverName(config.get("adrenotoolsDriver", "System"));

        if (config.getBoolean("turnipGlitchFix")) {
            String fdDevFeatures = envVars.get("FD_DEV_FEATURES");
            if (!fdDevFeatures.contains("enable_tp_ubwc_flag_hint=1")) {
                envVars.put("FD_DEV_FEATURES", (!fdDevFeatures.isEmpty() ? fdDevFeatures + "," : "") + "enable_tp_ubwc_flag_hint=1");
            }
        }

        String rawTuDebug = config.get("tuDebug", "");
        String tuDebug = processVortekTuDebug(context, rawTuDebug, activeDriver).replace(":", ",");
        envVars.put("TU_DEBUG", tuDebug);
    }

    /**
     * Vortek-specific TU_DEBUG rules (Turnip's {@code processTuDebug} is left
     * untouched so the Turnip dialog keeps its existing behavior).
     * <ul>
     *   <li>Non-Adreno GPUs (Mali, PowerVR, Xclipse, …): both {@code sysmem}
     *       and {@code gmem} are stripped — they are Turnip/Adreno-only flags.</li>
     *   <li>Adreno 6xx/7xx/8xx + System/Qualcomm driver: {@code sysmem} is
     *       enforced, {@code gmem} is stripped.</li>
     *   <li>Adreno 710/720/732 + imported Turnip (Adrenotools) driver:
     *       {@code gmem} is enforced, {@code sysmem} is stripped.</li>
     *   <li>Other Adreno + Turnip driver, or Adreno + any other driver:
     *       falls back to {@code sysmem} (safe default, mirrors Turnip).</li>
     * </ul>
     */
    public static String processVortekTuDebug(Context context, String tuDebugVal, String adrenotoolsDriver) {
        androidx.collection.ArraySet<String> items = new androidx.collection.ArraySet<>();
        if (tuDebugVal != null && !tuDebugVal.isEmpty()) {
            String[] split = tuDebugVal.contains(":") ? tuDebugVal.split(":") : tuDebugVal.split(",");
            for (String item : split) {
                String trimmed = item.trim();
                if (!trimmed.isEmpty()) items.add(trimmed);
            }
        }

        items.add("noconform");

        if (!isVortekAdreno(context)) {
            items.remove("sysmem");
            items.remove("gmem");
        }
        else if (isVortekTurnipDriver(adrenotoolsDriver) && isVortekGmemDevice(context)) {
            items.remove("sysmem");
            items.add("gmem");
        }
        else {
            // Covers: Adreno + System/Qualcomm -> sysmem; Adreno non-GMEM +
            // Turnip -> sysmem; Adreno + unknown driver -> sysmem (safe).
            items.remove("gmem");
            items.add("sysmem");
        }

        return String.join(":", items);
    }

    /**
     * TU_DEBUG choices offered in the Vortek dialog for the given driver.
     * Options that {@link #processVortekTuDebug} would strip are not offered,
     * so they appear disabled/unselectable for that GPU + driver combo.
     */
    public static String[] getVortekTuDebugOptions(Context context, String adrenotoolsDriver) {
        boolean isAdreno = isVortekAdreno(context);
        boolean gmemAllowed = isAdreno && isVortekTurnipDriver(adrenotoolsDriver) && isVortekGmemDevice(context);
        boolean sysmemAllowed = isAdreno && !gmemAllowed;
        if (!isAdreno) {
            return filterTuDebugOptions(false, false);
        }
        return filterTuDebugOptions(sysmemAllowed, gmemAllowed);
    }

    private static String[] filterTuDebugOptions(boolean sysmemAllowed, boolean gmemAllowed) {
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        for (String opt : TurnipConfigDialog.TU_DEBUG_OPTIONS) {
            if (!sysmemAllowed && opt.equals("sysmem")) continue;
            if (!gmemAllowed && opt.equals("gmem")) continue;
            out.add(opt);
        }
        return out.toArray(new String[0]);
    }

    private static void refreshTuDebugOptions(Context context, MultiSelectionComboBox mscbTuDebug, String driverName) {
        if (mscbTuDebug == null) return;
        String[] currentSelected = mscbTuDebug.getSelectedItems();
        mscbTuDebug.setItems(getVortekTuDebugOptions(context, driverName));
        // Re-apply the surviving selection through the Vortek rules so a
        // switch from e.g. Turnip->System (or Adreno->Mali) immediately drops
        // the now-invalid sysmem/gmem flag instead of keeping it invisibly.
        // (setSelectedItems() replaces, so stale flags cannot accumulate.)
        String repruned = processVortekTuDebug(context, String.join(":", currentSelected), driverName);
        java.util.ArrayList<String> keep = new java.util.ArrayList<>();
        java.util.Set<String> allowed = new java.util.HashSet<>(java.util.Arrays.asList(mscbTuDebug.getItems()));
        for (String part : repruned.split(":")) {
            if (!part.isEmpty() && allowed.contains(part)) keep.add(part);
        }
        mscbTuDebug.setSelectedItems(keep.toArray(new String[0]));
    }

    private static boolean isVortekAdreno(Context context) {
        short modelId = GPUHelper.getAdrenoModelId(context);
        return modelId >= 600 && modelId <= 899;
    }

    private static boolean isVortekGmemDevice(Context context) {
        short modelId = GPUHelper.getAdrenoModelId(context);
        return modelId == 710 || modelId == 720 || modelId == 732;
    }

    private static boolean isVortekTurnipDriver(String adrenotoolsDriver) {
        if (adrenotoolsDriver == null) return false;
        return adrenotoolsDriver.toLowerCase(Locale.ROOT).contains("turnip");
    }

    public static boolean isRequireRestart(String oldGraphicsDriverConfig, String newGraphicsDriverConfig) {
        if (!oldGraphicsDriverConfig.equals(newGraphicsDriverConfig)) {
            KeyValueSet oldConfig = new KeyValueSet(oldGraphicsDriverConfig);
            KeyValueSet newConfig = new KeyValueSet(newGraphicsDriverConfig);
            String oldMode = oldConfig.get("vortekDriver", DRIVER_SYSTEM);
            String newMode = newConfig.get("vortekDriver", DRIVER_SYSTEM);
            if (!oldMode.equals(newMode)) return true;
            String oldDriver = DRIVER_PANVK.equals(oldMode) ? oldConfig.get("panvkDriver") : oldConfig.get("adrenotoolsDriver");
            String newDriver = DRIVER_PANVK.equals(newMode) ? newConfig.get("panvkDriver") : newConfig.get("adrenotoolsDriver");
            return !oldDriver.isEmpty() && !newDriver.isEmpty() && !newDriver.equals(oldDriver);
        }
        else return false;
    }
}
