package com.winlator.socialhub.gameconfig;

import android.content.Context;

import com.winlator.box64.Box64Preset;
import com.winlator.box64.Box64PresetManager;
import com.winlator.box64.rc.RCFile;
import com.winlator.box64.rc.RCManager;
import com.winlator.container.DXWrappers;
import com.winlator.container.GraphicsDrivers;
import com.winlator.container.Shortcut;
import com.winlator.core.DefaultVersion;
import com.winlator.core.EnvVars;
import com.winlator.core.FileUtils;
import com.winlator.core.GeneralComponents;
import com.winlator.core.KeyValueSet;
import com.winlator.core.TarCompressorUtils;
import com.winlator.core.WineUtils;
import com.winlator.core.ZipUtils;
import com.winlator.xenvironment.RootFS;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public final class GameConfigPackage {
    public static final int SCHEMA_VERSION = 1;
    public static final long MAX_PACKAGE_BYTES = 96L * 1024 * 1024;
    private static final long MAX_UNCOMPRESSED_BYTES = 512L * 1024 * 1024;
    private static final int MAX_ENTRIES = 1024;
    private static final int MAX_MANIFEST_BYTES = 2 * 1024 * 1024;
    private static final String DRIVER_HASH_FILE = ".community-sha256";
    private static final Set<String> ROLES = new HashSet<>(Arrays.asList(
        "vulkan", "opengl", "adrenotools", "direct3d", "dx12", "box64"
    ));

    private GameConfigPackage() {}

    public static final class ExportResult {
        public final File file;
        public final JSONObject metadata;
        public final String sha256;
        public final String deleteToken;

        private ExportResult(File file, JSONObject metadata, String sha256, String deleteToken) {
            this.file = file;
            this.metadata = metadata;
            this.sha256 = sha256;
            this.deleteToken = deleteToken;
        }
    }

    public static final class InstalledConfig {
        public final JSONObject manifest;
        public final JSONObject settings;
        public final Map<String, String> componentIds;
        public final String customPresetId;
        public final int rcFileId;
        public final String vegasConfigPath;
        public final int installedComponents;

        private InstalledConfig(JSONObject manifest, JSONObject settings, Map<String, String> componentIds,
                                String customPresetId, int rcFileId, String vegasConfigPath, int installedComponents) {
            this.manifest = manifest;
            this.settings = settings;
            this.componentIds = componentIds;
            this.customPresetId = customPresetId;
            this.rcFileId = rcFileId;
            this.vegasConfigPath = vegasConfigPath;
            this.installedComponents = installedComponents;
        }

        public String executableName() {
            return manifest.optString("executable");
        }

        public String gameName() {
            return manifest.optString("gameName");
        }
    }

    private static final class Payload {
        final String name;
        final File source;
        final String sha256;
        final long size;

        Payload(String name, File source, String sha256, long size) {
            this.name = name;
            this.source = source;
            this.sha256 = sha256;
            this.size = size;
        }
    }

    public static ExportResult export(Context context, Shortcut shortcut, String gameName, String title,
                                      String author, String notes) throws Exception {
        File executable = ExecutableLocator.getExecutableFile(shortcut);
        if (executable == null || !executable.isFile() || !executable.getName().toLowerCase(Locale.ENGLISH).endsWith(".exe")) {
            throw new IOException("The shortcut's game EXE could not be found");
        }
        gameName = cleanText(gameName, 120, "Game name");
        title = cleanText(title, 120, "Configuration title");
        author = cleanOptionalText(author, 60);
        notes = cleanOptionalText(notes, 2000);

        JSONObject settings = GameConfigSettings.capture(context, shortcut);
        String id = UUID.randomUUID().toString();
        String deleteToken = generateDeleteToken();
        File exportDir = new File(context.getCacheDir(), "community-config-upload-" + id);
        if (!exportDir.mkdirs()) throw new IOException("Unable to create the upload workspace");
        List<Payload> payloads = new ArrayList<>();

        try {
            String presetId = settings.getString("box64Preset");
            if (presetId.startsWith(Box64Preset.CUSTOM)) {
                Box64Preset preset = Box64PresetManager.getPreset(context, presetId);
                if (preset == null) throw new IOException("The selected custom Box64 preset is missing");
                EnvVars envVars = Box64PresetManager.getEnvVars(context, presetId);
                JSONObject vars = new JSONObject();
                for (String name : envVars) vars.put(name, envVars.get(name));
                JSONObject presetData = new JSONObject();
                presetData.put("name", cleanText(preset.name, 80, "Box64 preset name"));
                presetData.put("vars", vars);
                settings.put("box64Preset", "CUSTOM");
            }

            if (settings.getBoolean("box64RcEnabled")) {
                int rcId = RCManager.parseRCFileId(shortcut.getExtra("rcfileId", String.valueOf(shortcut.container.getRCFileId())), shortcut.container.getRCFileId());
                RCFile rcFile = new RCManager(context).getRcfile(rcId);
                if (rcFile == null) throw new IOException("The selected box64rc profile is missing");
                JSONObject rcData = rcFile.toJson();
                rcData.put("id", 0);
                settings.put("box64RcEnabled", true);
            }

            JSONArray components = collectComponents(context, settings, exportDir, payloads);
            JSONObject vegasConfig = collectVegasConfig(shortcut.container, settings, exportDir, payloads);
            GameConfigSettings.validate(settings);

            JSONObject manifest = new JSONObject();
            manifest.put("schemaVersion", SCHEMA_VERSION);
            manifest.put("id", id);
            manifest.put("gameName", gameName);
            manifest.put("title", title);
            manifest.put("author", author);
            manifest.put("notes", notes);
            manifest.put("createdAt", System.currentTimeMillis());
            manifest.put("executable", executable.getName());
            manifest.put("settings", settings);
            manifest.put("components", components);
            if (presetId.startsWith(Box64Preset.CUSTOM)) {
                Box64Preset preset = Box64PresetManager.getPreset(context, presetId);
                EnvVars envVars = Box64PresetManager.getEnvVars(context, presetId);
                JSONObject vars = new JSONObject();
                for (String name : envVars) vars.put(name, envVars.get(name));
                JSONObject presetData = new JSONObject();
                presetData.put("name", preset.name);
                presetData.put("vars", vars);
                manifest.put("box64PresetData", presetData);
            }
            if (settings.getBoolean("box64RcEnabled")) {
                int rcId = RCManager.parseRCFileId(shortcut.getExtra("rcfileId", String.valueOf(shortcut.container.getRCFileId())), shortcut.container.getRCFileId());
                RCFile rcFile = new RCManager(context).getRcfile(rcId);
                JSONObject rcData = rcFile.toJson();
                rcData.put("id", 0);
                manifest.put("box64Rc", rcData);
            }
            if (vegasConfig != null) manifest.put("vegasConfig", vegasConfig);
            validateManifest(manifest);

            File packageFile = new File(exportDir, "game-config.wgc");
            writePackage(packageFile, manifest, payloads);
            if (packageFile.length() > MAX_PACKAGE_BYTES) throw new IOException("The component bundle is too large to upload");
            String packageHash = sha256(packageFile);

            JSONObject metadata = new JSONObject();
            metadata.put("schemaVersion", SCHEMA_VERSION);
            metadata.put("id", id);
            metadata.put("gameName", gameName);
            metadata.put("title", title);
            metadata.put("author", author);
            metadata.put("notes", notes);
            metadata.put("createdAt", manifest.getLong("createdAt"));
            metadata.put("executable", executable.getName());
            metadata.put("graphicsSummary", GameConfigSettings.graphicsSummary(settings));
            metadata.put("dxSummary", GameConfigSettings.dxSummary(settings));
            metadata.put("componentCount", components.length());
            metadata.put("size", packageFile.length());
            metadata.put("sha256", packageHash);
            return new ExportResult(packageFile, metadata, packageHash, deleteToken);
        }
        catch (Exception e) {
            FileUtils.delete(exportDir);
            throw e;
        }
    }

    private static JSONArray collectComponents(Context context, JSONObject settings, File exportDir,
                                               List<Payload> payloads) throws Exception {
        JSONArray components = new JSONArray();
        String[] graphicsDrivers = GraphicsDrivers.parseIdentifiers(settings.getString("graphicsDriver"));
        KeyValueSet[] graphics = GraphicsDrivers.parseConfigs(settings.getString("graphicsDriver"), settings.getString("graphicsDriverConfig"));
        int[] payloadIndex = {0};

        if (graphicsDrivers[0].equals(GraphicsDrivers.TURNIP)) {
            addArchiveComponent(context, components, payloads, payloadIndex, "vulkan", GeneralComponents.Type.TURNIP,
                graphics[0].get("version", DefaultVersion.TURNIP));
        }
        else if (graphicsDrivers[0].equals(GraphicsDrivers.VORTEK) || graphicsDrivers[0].equals(GraphicsDrivers.PANVK)) {
            addDriverComponent(context, components, payloads, payloadIndex, exportDir,
                graphics[0].get("adrenotoolsDriver", "System"));
        }
        if (graphicsDrivers[1].equals(GraphicsDrivers.VIRGL)) {
            addArchiveComponent(context, components, payloads, payloadIndex, "opengl", GeneralComponents.Type.VIRGL,
                graphics[1].get("version", DefaultVersion.VIRGL));
        }

        String dxwrapper = settings.getString("dxwrapper");
        KeyValueSet[] dx = DXWrappers.parseConfigs(dxwrapper, settings.getString("dxwrapperConfig"));
        GeneralComponents.Type d3dType;
        String d3dDefault;
        if (dxwrapper.equals(DXWrappers.WINED3D)) {
            d3dType = GeneralComponents.Type.WINED3D;
            d3dDefault = DefaultVersion.WINED3D;
        }
        else if (dxwrapper.equals(DXWrappers.VEGAS)) {
            d3dType = GeneralComponents.Type.VEGAS;
            d3dDefault = DefaultVersion.VEGAS();
        }
        else if (dxwrapper.equals(DXWrappers.PANDXVK)) {
            d3dType = GeneralComponents.Type.PANDXVK;
            d3dDefault = DefaultVersion.PANDXVK();
        }
        else {
            d3dType = GeneralComponents.Type.DXVK;
            d3dDefault = DefaultVersion.DXVK(context, graphicsDrivers[0]);
        }
        addArchiveComponent(context, components, payloads, payloadIndex, "direct3d", d3dType, dx[0].get("version", d3dDefault));
        addArchiveComponent(context, components, payloads, payloadIndex, "dx12", GeneralComponents.Type.VKD3D,
            dx[1].get("version", DefaultVersion.VKD3D));
        addArchiveComponent(context, components, payloads, payloadIndex, "box64", GeneralComponents.Type.BOX64,
            settings.getString("box64Version"));
        return components;
    }

    private static void addArchiveComponent(Context context, JSONArray components, List<Payload> payloads, int[] payloadIndex,
                                            String role, GeneralComponents.Type type, String identifier) throws Exception {
        identifier = GeneralComponents.normalizeComponentIdentifier(type, identifier);
        validateIdentifier(identifier);
        JSONObject component = baseComponent(role, type, identifier);
        if (GeneralComponents.isBuiltinComponent(type, identifier)) {
            component.put("builtIn", true);
            components.put(component);
            return;
        }

        File source = GeneralComponents.getComponentSource(context, type, identifier);
        if (!source.isFile()) throw new IOException(type.name() + " " + identifier + " is not installed");
        String format = source.getName().toLowerCase(Locale.ENGLISH).endsWith(".wcp") ? "wcp" : "tzst";
        Payload payload = new Payload("payloads/component-" + (payloadIndex[0]++) + "." + format,
            source, sha256(source), source.length());
        payloads.add(payload);
        component.put("builtIn", false);
        putPayload(component, payload, format);
        components.put(component);
    }

    private static void addDriverComponent(Context context, JSONArray components, List<Payload> payloads, int[] payloadIndex,
                                           File exportDir, String identifier) throws Exception {
        validateIdentifier(identifier);
        JSONObject component = baseComponent("adrenotools", GeneralComponents.Type.ADRENOTOOLS_DRIVER, identifier);
        if (GeneralComponents.isBuiltinComponent(GeneralComponents.Type.ADRENOTOOLS_DRIVER, identifier)) {
            component.put("builtIn", true);
            components.put(component);
            return;
        }

        File source = GeneralComponents.getComponentSource(context, GeneralComponents.Type.ADRENOTOOLS_DRIVER, identifier);
        if (!source.isDirectory()) throw new IOException("Vortek driver " + identifier + " is not installed");
        File driverZip = new File(exportDir, "driver-" + (payloadIndex[0]++) + ".zip");
        zipDirectory(source, driverZip);
        Payload payload = new Payload("payloads/" + driverZip.getName(), driverZip, sha256(driverZip), driverZip.length());
        payloads.add(payload);
        component.put("builtIn", false);
        putPayload(component, payload, "driver-zip");
        components.put(component);
    }

    private static JSONObject baseComponent(String role, GeneralComponents.Type type, String identifier) throws JSONException {
        JSONObject component = new JSONObject();
        component.put("role", role);
        component.put("type", type.name());
        component.put("identifier", identifier);
        return component;
    }

    private static JSONObject collectVegasConfig(com.winlator.container.Container container, JSONObject settings,
                                                 File exportDir, List<Payload> payloads) throws Exception {
        if (!settings.getString("dxwrapper").equals(DXWrappers.VEGAS)) return null;
        KeyValueSet[] dx = DXWrappers.parseConfigs(DXWrappers.VEGAS, settings.getString("dxwrapperConfig"));
        String path = dx[0].get("configFile");
        JSONObject result = null;
        if (!path.isEmpty()) {
            File source = path.startsWith("/") ? new File(path) : new File(WineUtils.dosToUnixPath(path, container));
            if (source.isFile()) {
                if (source.length() > 1024 * 1024) throw new IOException("The Vegas config file is too large");
                File staged = new File(exportDir, "vegas-dxvk.conf");
                if (!FileUtils.copy(source, staged)) throw new IOException("Unable to read the Vegas config file");
                Payload payload = new Payload("payloads/vegas-dxvk.conf", staged, sha256(staged), staged.length());
                payloads.add(payload);
                result = new JSONObject();
                putPayload(result, payload, "text");
            }
            else if (!path.equals("/storage/emulated/0/dxvk.conf")) {
                throw new IOException("The selected Vegas config file is missing");
            }
        }
        dx[0] = withoutKey(dx[0], "configFile");
        settings.put("dxwrapperConfig", dx[0] + "|" + dx[1]);
        return result;
    }

    private static KeyValueSet withoutKey(KeyValueSet source, String excluded) {
        KeyValueSet result = new KeyValueSet();
        for (String[] item : source) if (!item[0].equals(excluded)) result.put(item[0], item[1]);
        return result;
    }

    private static void putPayload(JSONObject target, Payload payload, String format) throws JSONException {
        target.put("payload", payload.name);
        target.put("format", format);
        target.put("size", payload.size);
        target.put("sha256", payload.sha256);
    }

    public static InstalledConfig install(Context context, File packageFile, String expectedPackageHash) throws Exception {
        if (!packageFile.isFile() || packageFile.length() > MAX_PACKAGE_BYTES) throw new IOException("Invalid package size");
        if (expectedPackageHash != null && !expectedPackageHash.isEmpty() && !sha256(packageFile).equalsIgnoreCase(expectedPackageHash)) {
            throw new IOException("The downloaded package hash does not match");
        }
        File staging = new File(context.getCacheDir(), "community-config-import-" + UUID.randomUUID());
        if (!staging.mkdirs()) throw new IOException("Unable to create the import workspace");
        try {
            JSONObject manifest = readAndStagePackage(packageFile, staging);
            JSONObject settings = manifest.getJSONObject("settings");
            GameConfigSettings.validate(settings);
            validateNestedComponents(manifest, staging);
            Map<String, String> bindings = new HashMap<>();
            int[] installedCount = {0};
            JSONArray components = manifest.getJSONArray("components");
            for (int i = 0; i < components.length(); i++) {
                JSONObject component = components.getJSONObject(i);
                if (component.getBoolean("builtIn")) {
                    GeneralComponents.Type type = GeneralComponents.Type.valueOf(component.getString("type"));
                    if (!GeneralComponents.isBuiltinComponent(type, component.getString("identifier"))) {
                        throw new IOException("This package requires " + type.name() + " " + component.getString("identifier")
                            + ", which is not included in this app version");
                    }
                }
            }
            for (int i = 0; i < components.length(); i++) {
                installComponent(context, components.getJSONObject(i), staging, bindings, installedCount);
            }

            String customPresetId = null;
            if (settings.getString("box64Preset").equals("CUSTOM")) {
                JSONObject data = manifest.getJSONObject("box64PresetData");
                EnvVars vars = new EnvVars();
                JSONObject varsJson = data.getJSONObject("vars");
                for (Iterator<String> it = varsJson.keys(); it.hasNext(); ) {
                    String name = it.next();
                    if (!name.startsWith("BOX64_")) throw new JSONException("Invalid Box64 preset variable");
                    vars.put(name, varsJson.getString(name));
                }
                customPresetId = Box64PresetManager.importPreset(context, data.getString("name"), vars);
            }

            int rcFileId = -1;
            if (settings.getBoolean("box64RcEnabled")) {
                RCFile imported = new RCManager(context).importRCFile(manifest.getJSONObject("box64Rc"));
                if (imported == null) throw new IOException("Unable to import the box64rc profile");
                rcFileId = imported.id;
            }

            String vegasPath = null;
            if (manifest.has("vegasConfig")) {
                JSONObject descriptor = manifest.getJSONObject("vegasConfig");
                File source = requireStagedPayload(staging, descriptor);
                File dir = new File(RootFS.find(context).getRootDir(),
                    RootFS.USER_CONFIG_PATH + "/community_game_configs/" + manifest.getString("id"));
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Unable to store the Vegas config");
                File destination = new File(dir, "dxvk.conf");
                if (!destination.isFile() || !sha256(destination).equalsIgnoreCase(descriptor.getString("sha256"))) {
                    copyAtomic(source, destination);
                }
                vegasPath = RootFS.getDosUserConfigPath() + "\\community_game_configs\\"
                    + manifest.getString("id") + "\\dxvk.conf";
            }
            return new InstalledConfig(manifest, settings, bindings, customPresetId, rcFileId, vegasPath, installedCount[0]);
        }
        finally {
            FileUtils.delete(staging);
        }
    }

    private static JSONObject readAndStagePackage(File packageFile, File staging) throws Exception {
        Set<String> entryNames = new HashSet<>();
        long totalSize = 0;
        int count = 0;
        try (ZipFile zip = new ZipFile(packageFile)) {
            java.util.Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                String name = entry.getName();
                validateArchiveName(name);
                if (!entryNames.add(name.toLowerCase(Locale.ENGLISH))) throw new IOException("Duplicate package entry");
                if (++count > MAX_ENTRIES) throw new IOException("Too many package entries");
                if (entry.getSize() >= 0) {
                    totalSize += entry.getSize();
                    if (totalSize > MAX_UNCOMPRESSED_BYTES) throw new IOException("Package expands beyond the allowed size");
                }
            }
            ZipEntry manifestEntry = zip.getEntry("manifest.json");
            if (manifestEntry == null || manifestEntry.getSize() > MAX_MANIFEST_BYTES) throw new IOException("Missing package manifest");
            JSONObject manifest;
            try (InputStream in = zip.getInputStream(manifestEntry)) {
                manifest = new JSONObject(readBounded(in, MAX_MANIFEST_BYTES));
            }
            validateManifest(manifest);

            Set<String> declared = declaredPayloads(manifest);
            for (String name : entryNames) {
                if (!name.equals("manifest.json") && !declared.contains(name)) throw new IOException("Undeclared package payload");
            }
            for (String name : declared) {
                ZipEntry entry = zip.getEntry(name);
                if (entry == null) throw new IOException("Missing package payload");
                JSONObject descriptor = findPayloadDescriptor(manifest, name);
                File target = new File(staging, name.replace('/', '_'));
                if (target.exists()) throw new IOException("Conflicting package payload paths");
                try (InputStream in = zip.getInputStream(entry)) {
                    copyVerified(in, target, descriptor.getLong("size"), descriptor.getString("sha256"));
                }
            }
            return manifest;
        }
    }

    private static void validateManifest(JSONObject manifest) throws Exception {
        if (manifest.getInt("schemaVersion") != SCHEMA_VERSION) throw new JSONException("Unsupported package version");
        validateId(manifest.getString("id"));
        cleanText(manifest.getString("gameName"), 120, "Game name");
        cleanText(manifest.getString("title"), 120, "Configuration title");
        cleanOptionalText(manifest.optString("author"), 60);
        cleanOptionalText(manifest.optString("notes"), 2000);
        String executable = manifest.getString("executable");
        if (!executable.matches("(?i)^[^\\\\/:*?\"<>|\\r\\n]{1,180}\\.exe$")) throw new JSONException("Invalid executable name");
        if (manifest.getLong("createdAt") <= 0) throw new JSONException("Invalid creation time");
        GameConfigSettings.validate(manifest.getJSONObject("settings"));
        JSONArray components = manifest.getJSONArray("components");
        if (components.length() > 16) throw new JSONException("Too many components");
        Set<String> roles = new HashSet<>();
        for (int i = 0; i < components.length(); i++) {
            JSONObject component = components.getJSONObject(i);
            String role = component.getString("role");
            if (!ROLES.contains(role) || !roles.add(role)) throw new JSONException("Invalid component role");
            GeneralComponents.Type type = GeneralComponents.Type.valueOf(component.getString("type"));
            if (type == GeneralComponents.Type.SOUNDFONT) throw new JSONException("Unsupported component type");
            validateIdentifier(component.getString("identifier"));
            boolean builtIn = component.getBoolean("builtIn");
            if (builtIn == component.has("payload")) throw new JSONException("Invalid component payload state");
            if (!builtIn) validatePayloadDescriptor(component);
        }
        JSONObject settings = manifest.getJSONObject("settings");
        String[] graphicsDrivers = GraphicsDrivers.parseIdentifiers(settings.getString("graphicsDriver"));
        if (!roles.contains("direct3d") || !roles.contains("dx12") || !roles.contains("box64")) {
            throw new JSONException("Required components are missing");
        }
        if (graphicsDrivers[0].equals(GraphicsDrivers.TURNIP) && !roles.contains("vulkan")) throw new JSONException("Turnip payload is missing");
        if ((graphicsDrivers[0].equals(GraphicsDrivers.VORTEK) || graphicsDrivers[0].equals(GraphicsDrivers.PANVK)) && !roles.contains("adrenotools")) {
            throw new JSONException("Vortek driver payload is missing");
        }
        if (graphicsDrivers[1].equals(GraphicsDrivers.VIRGL) && !roles.contains("opengl")) throw new JSONException("VirGL payload is missing");
        for (int i = 0; i < components.length(); i++) validateComponentRole(components.getJSONObject(i), settings);

        if (settings.getString("box64Preset").equals("CUSTOM") != manifest.has("box64PresetData")) {
            throw new JSONException("Invalid custom preset state");
        }
        if (manifest.has("box64PresetData")) {
            JSONObject data = manifest.getJSONObject("box64PresetData");
            cleanText(data.getString("name"), 80, "Box64 preset name");
            JSONObject vars = data.getJSONObject("vars");
            if (vars.length() > 256) throw new JSONException("Too many Box64 preset values");
            for (Iterator<String> it = vars.keys(); it.hasNext(); ) {
                String name = it.next();
                String value = vars.getString(name);
                if (!name.matches("^BOX64_[A-Z0-9_]+$") || value.length() > 512 || containsControl(value)
                    || value.contains("|") || value.contains(",")) throw new JSONException("Invalid Box64 preset value");
            }
        }
        if (settings.getBoolean("box64RcEnabled") != manifest.has("box64Rc")) throw new JSONException("Invalid box64rc state");
        if (manifest.has("vegasConfig")) {
            if (!settings.getString("dxwrapper").equals(DXWrappers.VEGAS)) throw new JSONException("Unexpected Vegas config");
            validatePayloadDescriptor(manifest.getJSONObject("vegasConfig"));
            if (!manifest.getJSONObject("vegasConfig").getString("format").equals("text")) throw new JSONException("Invalid Vegas config format");
        }
    }

    private static void validateComponentRole(JSONObject component, JSONObject settings) throws JSONException {
        String role = component.getString("role");
        GeneralComponents.Type type = GeneralComponents.Type.valueOf(component.getString("type"));
        boolean valid;
        switch (role) {
            case "vulkan": valid = type == GeneralComponents.Type.TURNIP; break;
            case "opengl": valid = type == GeneralComponents.Type.VIRGL; break;
            case "adrenotools": valid = type == GeneralComponents.Type.ADRENOTOOLS_DRIVER; break;
            case "dx12": valid = type == GeneralComponents.Type.VKD3D; break;
            case "box64": valid = type == GeneralComponents.Type.BOX64; break;
            case "direct3d":
                String wrapper = settings.getString("dxwrapper");
                valid = (wrapper.equals(DXWrappers.DXVK) && type == GeneralComponents.Type.DXVK)
                    || (wrapper.equals(DXWrappers.WINED3D) && type == GeneralComponents.Type.WINED3D)
                    || (wrapper.equals(DXWrappers.VEGAS) && type == GeneralComponents.Type.VEGAS)
                    || (wrapper.equals(DXWrappers.PANDXVK) && type == GeneralComponents.Type.PANDXVK);
                break;
            default: valid = false;
        }
        if (!valid) throw new JSONException("Component type does not match its role");
        if (!component.getBoolean("builtIn")) {
            String format = component.getString("format");
            boolean formatValid = type == GeneralComponents.Type.ADRENOTOOLS_DRIVER
                ? format.equals("driver-zip") : format.equals("wcp") || format.equals("tzst");
            if (!formatValid) throw new JSONException("Invalid component format");
        }
    }

    private static Set<String> declaredPayloads(JSONObject manifest) throws JSONException {
        Set<String> result = new HashSet<>();
        JSONArray components = manifest.getJSONArray("components");
        for (int i = 0; i < components.length(); i++) {
            JSONObject component = components.getJSONObject(i);
            if (component.has("payload")) addDeclaredPayload(result, component);
        }
        if (manifest.has("vegasConfig")) addDeclaredPayload(result, manifest.getJSONObject("vegasConfig"));
        return result;
    }

    private static void addDeclaredPayload(Set<String> result, JSONObject descriptor) throws JSONException {
        String name = descriptor.getString("payload");
        validateArchiveName(name);
        if (!name.startsWith("payloads/") || !result.add(name)) throw new JSONException("Invalid payload name");
    }

    private static JSONObject findPayloadDescriptor(JSONObject manifest, String name) throws JSONException {
        JSONArray components = manifest.getJSONArray("components");
        for (int i = 0; i < components.length(); i++) {
            JSONObject component = components.getJSONObject(i);
            if (name.equals(component.optString("payload"))) return component;
        }
        JSONObject vegas = manifest.optJSONObject("vegasConfig");
        if (vegas != null && name.equals(vegas.optString("payload"))) return vegas;
        throw new JSONException("Payload descriptor not found");
    }

    private static void validatePayloadDescriptor(JSONObject descriptor) throws JSONException {
        validateArchiveName(descriptor.getString("payload"));
        if (descriptor.getLong("size") < 0 || descriptor.getLong("size") > MAX_UNCOMPRESSED_BYTES) {
            throw new JSONException("Invalid payload size");
        }
        if (!descriptor.getString("sha256").matches("(?i)^[0-9a-f]{64}$")) throw new JSONException("Invalid payload hash");
    }

    private static void validateNestedComponents(JSONObject manifest, File staging) throws Exception {
        JSONArray components = manifest.getJSONArray("components");
        long totalExpanded = 0;
        for (int i = 0; i < components.length(); i++) {
            JSONObject component = components.getJSONObject(i);
            if (component.getBoolean("builtIn") || component.getString("type").equals("ADRENOTOOLS_DRIVER")) continue;
            File source = requireStagedPayload(staging, component);
            File checkDir = new File(staging, "validate-" + i);
            boolean extracted;
            if (component.getString("format").equals("tzst")) {
                extracted = TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, source, checkDir,
                    null, 1024L * 1024 * 1024, 4096);
            }
            else {
                extracted = ZipUtils.extract(source, checkDir);
                if (!extracted) {
                    FileUtils.delete(checkDir);
                    extracted = TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, source, checkDir,
                        null, 1024L * 1024 * 1024, 4096);
                }
                if (!extracted) {
                    FileUtils.delete(checkDir);
                    extracted = TarCompressorUtils.extract(TarCompressorUtils.Type.XZ, source, checkDir,
                        null, 1024L * 1024 * 1024, 4096);
                }
            }
            long expanded = extracted ? directorySize(checkDir, new HashSet<>()) : 0;
            FileUtils.delete(checkDir);
            if (!extracted || expanded <= 0) throw new IOException("The " + component.getString("identifier")
                + " component archive is invalid or exceeds the expansion limit");
            totalExpanded += expanded;
            if (totalExpanded > 2L * 1024 * 1024 * 1024) throw new IOException("Component archives expand beyond the total limit");
        }
    }

    private static long directorySize(File dir, Set<String> visited) throws IOException {
        String canonical = dir.getCanonicalPath();
        if (!visited.add(canonical) || FileUtils.isSymlink(dir)) return 0;
        File[] files = dir.listFiles();
        if (files == null) return 0;
        long total = 0;
        for (File file : files) {
            if (FileUtils.isSymlink(file)) continue;
            total += file.isDirectory() ? directorySize(file, visited) : file.length();
        }
        return total;
    }

    private static void installComponent(Context context, JSONObject component, File staging,
                                         Map<String, String> bindings, int[] installedCount) throws Exception {
        String role = component.getString("role");
        String originalId = component.getString("identifier");
        if (component.getBoolean("builtIn")) {
            bindings.put(role, originalId);
            return;
        }
        GeneralComponents.Type type = GeneralComponents.Type.valueOf(component.getString("type"));
        File source = requireStagedPayload(staging, component);
        String desiredId = GeneralComponents.normalizeComponentIdentifier(type, originalId);
        validateIdentifier(desiredId);
        String localId = desiredId;
        if (type == GeneralComponents.Type.ADRENOTOOLS_DRIVER) {
            File extracted = new File(staging, "driver-" + role);
            safeExtractZip(source, extracted);
            if (!containsFileType(extracted, ".so") || !containsFileType(extracted, ".json")) {
                throw new IOException("The Vortek driver package is incomplete");
            }
            File dir = GeneralComponents.getComponentDir(type, context);
            File destination = new File(dir, localId);
            byte[] markerData = FileUtils.read(new File(destination, DRIVER_HASH_FILE));
            String marker = markerData != null ? new String(markerData, StandardCharsets.UTF_8) : "";
            if (destination.exists() && !component.getString("sha256").equals(marker)) {
                localId = availableCommunityId(type, dir, desiredId, component.getString("sha256"), null);
                destination = new File(dir, localId);
            }
            if (!destination.exists()) {
                File temp = new File(dir, ".installing-" + UUID.randomUUID());
                if (!FileUtils.copy(extracted, temp)) throw new IOException("Unable to install the Vortek driver");
                FileUtils.writeString(new File(temp, DRIVER_HASH_FILE), component.getString("sha256"));
                if (!temp.renameTo(destination)) {
                    FileUtils.delete(temp);
                    throw new IOException("Unable to finish Vortek driver installation");
                }
                installedCount[0]++;
            }
        }
        else {
            String extension = component.getString("format").equals("wcp") ? ".wcp" : ".tzst";
            File dir = GeneralComponents.getComponentDir(type, context);
            File destination = new File(dir, type.name().toLowerCase(Locale.ENGLISH) + "-" + localId + extension);
            File existing = GeneralComponents.getComponentSource(context, type, desiredId);
            if (existing.isFile()) {
                if (sha256(existing).equalsIgnoreCase(component.getString("sha256"))) destination = existing;
                else {
                    localId = availableCommunityId(type, dir, desiredId, component.getString("sha256"), extension);
                    destination = new File(dir, type.name().toLowerCase(Locale.ENGLISH) + "-" + localId + extension);
                }
            }
            if (!destination.exists()) {
                File samePayload = GeneralComponents.getComponentSource(context, type, localId);
                if (samePayload.isFile() && sha256(samePayload).equalsIgnoreCase(component.getString("sha256"))) {
                    destination = samePayload;
                }
                else {
                    copyAtomic(source, destination);
                    installedCount[0]++;
                }
            }
        }
        bindings.put(role, localId);
    }

    private static String availableCommunityId(GeneralComponents.Type type, File dir, String desiredId,
                                               String hash, String extension) throws Exception {
        String suffix = "-community-" + hash.substring(0, 8).toLowerCase(Locale.ENGLISH);
        String candidate = desiredId + suffix;
        int index = 2;
        while (communityTargetExists(type, dir, candidate, extension)) {
            if (communityTargetMatches(type, dir, candidate, extension, hash)) return candidate;
            candidate = desiredId + suffix + "-" + index++;
        }
        return candidate;
    }

    private static boolean communityTargetMatches(GeneralComponents.Type type, File dir, String identifier,
                                                  String extension, String hash) throws Exception {
        if (type == GeneralComponents.Type.ADRENOTOOLS_DRIVER) {
            byte[] data = FileUtils.read(new File(new File(dir, identifier), DRIVER_HASH_FILE));
            return data != null && hash.equals(new String(data, StandardCharsets.UTF_8));
        }
        String prefix = type.name().toLowerCase(Locale.ENGLISH) + "-" + identifier;
        for (String candidateExtension : new String[]{".wcp", ".tzst"}) {
            File target = new File(dir, prefix + candidateExtension);
            if (target.isFile() && sha256(target).equalsIgnoreCase(hash)) return true;
        }
        return false;
    }

    private static boolean communityTargetExists(GeneralComponents.Type type, File dir, String identifier, String extension) {
        if (type == GeneralComponents.Type.ADRENOTOOLS_DRIVER) return new File(dir, identifier).exists();
        String prefix = type.name().toLowerCase(Locale.ENGLISH) + "-" + identifier;
        return new File(dir, prefix + ".wcp").exists() || new File(dir, prefix + ".tzst").exists();
    }

    private static File requireStagedPayload(File staging, JSONObject descriptor) throws Exception {
        validatePayloadDescriptor(descriptor);
        File file = new File(staging, descriptor.getString("payload").replace('/', '_'));
        if (!file.isFile()) throw new IOException("Staged payload is missing");
        return file;
    }

    public static void apply(InstalledConfig config, Shortcut shortcut) throws Exception {
        GameConfigSettings.apply(shortcut, config.settings, config.componentIds,
            config.customPresetId, config.rcFileId, config.vegasConfigPath);
    }

    private static void writePackage(File destination, JSONObject manifest, List<Payload> payloads) throws Exception {
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(destination)))) {
            zip.setLevel(0);
            zip.putNextEntry(entry("manifest.json"));
            zip.write(manifest.toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            for (Payload payload : payloads) {
                zip.putNextEntry(entry(payload.name));
                try (InputStream in = new BufferedInputStream(new FileInputStream(payload.source))) {
                    copy(in, zip);
                }
                zip.closeEntry();
            }
        }
    }

    private static ZipEntry entry(String name) {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(0);
        return entry;
    }

    private static void zipDirectory(File source, File destination) throws Exception {
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(destination)))) {
            zip.setLevel(0);
            addDirectoryToZip(source, "", zip);
        }
    }

    private static void addDirectoryToZip(File dir, String prefix, ZipOutputStream zip) throws Exception {
        File[] files = dir.listFiles();
        if (files == null) throw new IOException("Unable to read driver files");
        Arrays.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File file : files) {
            if (FileUtils.isSymlink(file) || file.getName().equals(DRIVER_HASH_FILE)) continue;
            String name = prefix + file.getName();
            validateArchiveName(name);
            if (file.isDirectory()) addDirectoryToZip(file, name + "/", zip);
            else {
                zip.putNextEntry(entry(name));
                try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
                    copy(in, zip);
                }
                zip.closeEntry();
            }
        }
    }

    private static void safeExtractZip(File source, File destination) throws Exception {
        if (!destination.mkdirs()) throw new IOException("Unable to stage the driver");
        Set<String> names = new HashSet<>();
        long total = 0;
        int count = 0;
        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(new FileInputStream(source)))) {
            ZipEntry entry;
            byte[] buffer = new byte[64 * 1024];
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                validateArchiveName(name);
                if (!names.add(name.toLowerCase(Locale.ENGLISH))) throw new IOException("Duplicate driver entry");
                if (++count > MAX_ENTRIES) throw new IOException("Too many driver files");
                File target = new File(destination, name);
                if (entry.isDirectory()) {
                    if (!target.isDirectory() && !target.mkdirs()) throw new IOException("Invalid driver directory");
                    continue;
                }
                File parent = target.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("Invalid driver path");
                try (OutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
                    int read;
                    while ((read = zip.read(buffer)) != -1) {
                        total += read;
                        if (total > MAX_UNCOMPRESSED_BYTES) throw new IOException("Driver expands beyond the allowed size");
                        out.write(buffer, 0, read);
                    }
                }
            }
        }
    }

    private static boolean containsFileType(File dir, String suffix) {
        File[] files = dir.listFiles();
        if (files == null) return false;
        for (File file : files) {
            if (file.isDirectory() && containsFileType(file, suffix)) return true;
            if (file.isFile() && file.getName().toLowerCase(Locale.ENGLISH).endsWith(suffix)) return true;
        }
        return false;
    }

    private static void copyAtomic(File source, File destination) throws IOException {
        File parent = destination.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("Unable to create component directory");
        File temp = new File(parent, ".installing-" + UUID.randomUUID());
        try {
            if (!FileUtils.copy(source, temp)) throw new IOException("Unable to install component files");
            if (!temp.renameTo(destination)) throw new IOException("Unable to finish component installation");
        }
        finally {
            FileUtils.delete(temp);
        }
    }

    private static void copyVerified(InputStream in, File destination, long expectedSize, String expectedHash) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        long total = 0;
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(destination))) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > expectedSize || total > MAX_UNCOMPRESSED_BYTES) throw new IOException("Payload size mismatch");
                digest.update(buffer, 0, read);
                out.write(buffer, 0, read);
            }
        }
        if (total != expectedSize || !hex(digest.digest()).equalsIgnoreCase(expectedHash)) {
            FileUtils.delete(destination);
            throw new IOException("Payload integrity check failed");
        }
    }

    public static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) digest.update(buffer, 0, read);
        }
        return hex(digest.digest());
    }

    private static String readBounded(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > limit) throw new IOException("Manifest is too large");
            out.write(buffer, 0, read);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        int read;
        while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
    }

    private static String hex(byte[] data) {
        StringBuilder result = new StringBuilder(data.length * 2);
        for (byte b : data) result.append(String.format(Locale.ENGLISH, "%02x", b & 0xff));
        return result.toString();
    }

    private static String generateDeleteToken() {
        byte[] token = new byte[32];
        new SecureRandom().nextBytes(token);
        return hex(token);
    }

    private static String cleanText(String value, int maxLength, String label) throws JSONException {
        String result = value != null ? value.trim() : "";
        if (result.isEmpty() || result.length() > maxLength || containsControl(result)) throw new JSONException("Invalid " + label);
        return result;
    }

    private static String cleanOptionalText(String value, int maxLength) throws JSONException {
        String result = value != null ? value.trim() : "";
        if (result.length() > maxLength) throw new JSONException("Invalid public metadata");
        for (int i = 0; i < result.length(); i++) {
            char c = result.charAt(i);
            if (Character.isISOControl(c) && c != '\n' && c != '\t') throw new JSONException("Invalid public metadata");
        }
        return result;
    }

    private static boolean containsControl(String value) {
        for (int i = 0; i < value.length(); i++) if (Character.isISOControl(value.charAt(i))) return true;
        return false;
    }

    private static void validateIdentifier(String identifier) throws JSONException {
        if (identifier == null || identifier.isEmpty() || identifier.length() > 160 || identifier.equals(".") || identifier.equals("..")
            || identifier.contains("/") || identifier.contains("\\") || containsControl(identifier)) {
            throw new JSONException("Invalid component identifier");
        }
    }

    private static void validateId(String id) throws JSONException {
        if (id == null || !id.matches("^[0-9a-fA-F-]{32,36}$")) throw new JSONException("Invalid package ID");
    }

    private static void validateArchiveName(String name) throws JSONException {
        if (name == null || name.isEmpty() || name.length() > 512 || name.startsWith("/") || name.contains("\\")
            || name.contains(":") || containsControl(name)) throw new JSONException("Unsafe archive path");
        String[] parts = name.split("/");
        for (String part : parts) if (part.equals("..") || part.equals(".")) throw new JSONException("Unsafe archive path");
    }
}
