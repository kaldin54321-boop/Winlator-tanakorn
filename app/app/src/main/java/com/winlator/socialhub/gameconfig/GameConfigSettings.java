package com.winlator.socialhub.gameconfig;

import android.content.Context;

import androidx.preference.PreferenceManager;

import com.winlator.container.AudioDrivers;
import com.winlator.container.Container;
import com.winlator.container.DXWrappers;
import com.winlator.container.GraphicsDrivers;
import com.winlator.container.Shortcut;
import com.winlator.core.DefaultVersion;
import com.winlator.core.KeyValueSet;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

public final class GameConfigSettings {
    private static final Set<String> KEYS = new HashSet<>(Arrays.asList(
        "graphicsDriver", "graphicsDriverConfig", "dxwrapper", "dxwrapperConfig",
        "audioDriver", "audioDriverConfig", "wincomponents", "box64Version",
        "box64Preset", "box64RcEnabled"
    ));

    private GameConfigSettings() {}

    public static JSONObject capture(Context context, Shortcut shortcut) throws JSONException {
        Container container = shortcut.container;
        String graphicsDriver = shortcut.getExtra("graphicsDriver", container.getGraphicsDriver());
        String graphicsConfigValue = shortcut.getExtra("graphicsDriverConfig", container.getGraphicsDriverConfig());
        String[] drivers = GraphicsDrivers.parseIdentifiers(graphicsDriver);
        KeyValueSet[] graphicsConfigs = GraphicsDrivers.parseConfigs(graphicsDriver, graphicsConfigValue);

        if (!shortcut.getExtra("communityConfigComplete").equals("1")) {
            String[] containerDrivers = GraphicsDrivers.parseIdentifiers(container.getGraphicsDriver());
            KeyValueSet[] containerConfigs = GraphicsDrivers.parseConfigs(container.getGraphicsDriver(), container.getGraphicsDriverConfig());
            for (int i = 0; i < 2; i++) {
                if (!drivers[i].equals(containerDrivers[i])) continue;
                KeyValueSet merged = new KeyValueSet(containerConfigs[i].toString());
                for (String[] kv : graphicsConfigs[i]) {
                    if (kv[0] == null || kv[0].isEmpty()) continue;
                    if (kv[0].equals("version") && (kv[1].equals(DefaultVersion.VIRGL) || kv[1].equals(DefaultVersion.TURNIP))) continue;
                    merged.put(kv[0], kv[1]);
                }
                graphicsConfigs[i] = merged;
            }
        }

        String dxwrapper = DXWrappers.parseIdentifier(shortcut.getExtra("dxwrapper", container.getDXWrapper()));
        KeyValueSet[] dxConfigs = DXWrappers.parseConfigs(dxwrapper,
            shortcut.getExtra("dxwrapperConfig", container.getDXWrapperConfig()));
        String containerBox64Version = container.getBox64Version() != null ? container.getBox64Version()
            : PreferenceManager.getDefaultSharedPreferences(context).getString("box64_version", DefaultVersion.BOX64);
        int rcFileId = com.winlator.box64.rc.RCManager.parseRCFileId(
            shortcut.getExtra("rcfileId", String.valueOf(container.getRCFileId())), container.getRCFileId());

        JSONObject settings = new JSONObject();
        settings.put("graphicsDriver", drivers[0] + "," + drivers[1]);
        settings.put("graphicsDriverConfig", graphicsConfigs[0] + "|" + graphicsConfigs[1]);
        settings.put("dxwrapper", dxwrapper);
        settings.put("dxwrapperConfig", dxConfigs[0] + "|" + dxConfigs[1]);
        settings.put("audioDriver", shortcut.getExtra("audioDriver", container.getAudioDriver()));
        settings.put("audioDriverConfig", shortcut.getExtra("audioDriverConfig", container.getAudioDriverConfig()));
        settings.put("wincomponents", shortcut.getExtra("wincomponents", container.getWinComponents()));
        settings.put("box64Version", shortcut.getExtra("box64Version", containerBox64Version));
        settings.put("box64Preset", shortcut.getExtra("box64Preset", container.getBox64Preset()));
        settings.put("box64RcEnabled", rcFileId > 0);
        return settings;
    }

    public static void validate(JSONObject settings) throws JSONException {
        if (settings == null) throw new JSONException("Missing settings");
        for (Iterator<String> it = settings.keys(); it.hasNext(); ) {
            if (!KEYS.contains(it.next())) throw new JSONException("Unsupported setting");
        }
        for (String key : KEYS) {
            if (!settings.has(key)) throw new JSONException("Missing " + key);
            if (key.equals("box64RcEnabled")) {
                if (!(settings.get(key) instanceof Boolean)) throw new JSONException("Invalid box64rc state");
            }
            else {
                String value = settings.getString(key);
                if (value.length() > 16384 || containsControl(value)) throw new JSONException("Invalid " + key);
            }
        }

        String[] graphics = GraphicsDrivers.parseIdentifiers(settings.getString("graphicsDriver"));
        if (graphics.length != 2 || !GraphicsDrivers.isVulkanDriver(graphics[0]) || !GraphicsDrivers.isOpenGLDriver(graphics[1])) {
            throw new JSONException("Invalid graphics drivers");
        }
        String dxwrapper = settings.getString("dxwrapper");
        if (!dxwrapper.equals(DXWrappers.DXVK) && !dxwrapper.equals(DXWrappers.WINED3D) && !dxwrapper.equals(DXWrappers.VEGAS) && !dxwrapper.equals(DXWrappers.PANDXVK)) {
            throw new JSONException("Invalid Direct3D wrapper");
        }
        String audio = settings.getString("audioDriver");
        if (!AudioDrivers.isAlsa(audio) && !AudioDrivers.isPulseAudio(audio)) {
            throw new JSONException("Invalid audio driver");
        }
        String preset = settings.getString("box64Preset");
        if (!preset.equals(com.winlator.box64.Box64Preset.CUSTOM)
            && !preset.matches("^(STABILITY|CONSERVATIVE|INTERMEDIATE|PERFORMANCE|PERFORMANCE_MALI|EXTREME|UNITY|UNITY_MONO_BLEEDING_EDGE|DENUVO)$")) {
            throw new JSONException("Invalid Box64 preset");
        }
        KeyValueSet wincomponents = new KeyValueSet(settings.getString("wincomponents"));
        KeyValueSet defaults = new KeyValueSet(Container.DEFAULT_WINCOMPONENTS);
        for (String[] item : wincomponents) {
            if (!defaults.contains(item[0]) || !(item[1].equals("0") || item[1].equals("1"))) {
                throw new JSONException("Invalid Windows components");
            }
        }
        for (String[] item : defaults) {
            if (!wincomponents.contains(item[0])) throw new JSONException("Incomplete Windows components");
        }
        KeyValueSet d3d = DXWrappers.parseConfigs(dxwrapper, settings.getString("dxwrapperConfig"))[0];
        if (d3d.contains("configFile")) throw new JSONException("Local config paths are not portable");
    }

    public static void apply(Shortcut shortcut, JSONObject settings, Map<String, String> componentIds,
                             String customPresetId, int rcFileId, String vegasConfigPath) throws JSONException {
        validate(settings);
        String graphicsDriver = settings.getString("graphicsDriver");
        KeyValueSet[] graphics = GraphicsDrivers.parseConfigs(graphicsDriver, settings.getString("graphicsDriverConfig"));
        if (componentIds.containsKey("vulkan")) graphics[0].put("version", componentIds.get("vulkan"));
        if (componentIds.containsKey("opengl")) graphics[1].put("version", componentIds.get("opengl"));
        if (componentIds.containsKey("adrenotools")) graphics[0].put("adrenotoolsDriver", componentIds.get("adrenotools"));

        String dxwrapper = settings.getString("dxwrapper");
        KeyValueSet[] dx = DXWrappers.parseConfigs(dxwrapper, settings.getString("dxwrapperConfig"));
        if (componentIds.containsKey("direct3d")) dx[0].put("version", componentIds.get("direct3d"));
        if (componentIds.containsKey("dx12")) dx[1].put("version", componentIds.get("dx12"));
        if (dxwrapper.equals(DXWrappers.VEGAS)) {
            dx[0].put("configFile", vegasConfigPath != null ? vegasConfigPath : "");
        }

        shortcut.putExtra("graphicsDriver", graphicsDriver);
        shortcut.putExtra("graphicsDriverConfig", graphics[0] + "|" + graphics[1]);
        shortcut.putExtra("dxwrapper", dxwrapper);
        shortcut.putExtra("dxwrapperConfig", dx[0] + "|" + dx[1]);
        shortcut.putExtra("audioDriver", settings.getString("audioDriver"));
        shortcut.putExtra("audioDriverConfig", settings.getString("audioDriverConfig"));
        shortcut.putExtra("wincomponents", settings.getString("wincomponents"));
        shortcut.putExtra("box64Version", componentIds.getOrDefault("box64", settings.getString("box64Version")));
        shortcut.putExtra("box64Preset", customPresetId != null ? customPresetId : settings.getString("box64Preset"));
        shortcut.putExtra("rcfileId", String.valueOf(rcFileId));
        shortcut.putExtra("communityConfigComplete", "1");
        shortcut.saveData();
    }

    public static String graphicsSummary(JSONObject settings) {
        String[] drivers = GraphicsDrivers.parseIdentifiers(settings.optString("graphicsDriver"));
        return GraphicsDrivers.getName(drivers[0]) + " / " + GraphicsDrivers.getName(drivers[1]);
    }

    public static String dxSummary(JSONObject settings) {
        return DXWrappers.getName(DXWrappers.parseIdentifier(settings.optString("dxwrapper"))) + " + VKD3D";
    }

    private static boolean containsControl(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) return true;
        }
        return false;
    }
}
