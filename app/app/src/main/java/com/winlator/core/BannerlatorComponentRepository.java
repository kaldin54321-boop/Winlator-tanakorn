package com.winlator.core;

import android.app.Activity;

import com.winlator.R;
import com.winlator.contentdialog.ContentDialog;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Locale;

/**
 * Bannerlator-style wrapper catalogs. Only DXVK, VKD3D and WineD3D entries are
 * offered; Wine/Proton/FEXCore/Box64 packages are deliberately ignored because
 * they target Bannerlator's Bionic runtime. Downloaded .wcp files are stored in
 * this app's component directory and applied by the normal glibc pipeline.
 */
public abstract class BannerlatorComponentRepository {
    private static final class Source {
        final String name;
        final String catalogUrl;

        Source(String name, String catalogUrl) {
            this.name = name;
            this.catalogUrl = catalogUrl;
        }
    }

    private static final class Entry {
        final GeneralComponents.Type type;
        final String displayName;
        final String downloadUrl;

        Entry(GeneralComponents.Type type, String displayName, String downloadUrl) {
            this.type = type;
            this.displayName = displayName;
            this.downloadUrl = downloadUrl;
        }
    }

    private static final Source[] SOURCES = {
        new Source("Official", "https://raw.githubusercontent.com/The412Banner/winlator-contents/main/contents.json"),
        new Source("StevenMXZ", "https://raw.githubusercontent.com/StevenMXZ/Winlator-Contents/main/contents.json"),
        new Source("Arihany WCPHub", "https://raw.githubusercontent.com/Arihany/WinlatorWCPHub/refs/heads/main/pack.json"),
        new Source("Nightlies by The412Banner", "https://raw.githubusercontent.com/The412Banner/Nightlies/refs/heads/main/nightlies_components.json"),
    };

    private static final GeneralComponents.Type[] TYPES = {
        GeneralComponents.Type.DXVK,
        GeneralComponents.Type.VKD3D,
        GeneralComponents.Type.WINED3D,
    };

    public static void showDownloadDialog(final Activity activity, final Callback<String> onInstalled) {
        if (activity == null) return;
        final String[] sourceNames = new String[SOURCES.length];
        for (int i = 0; i < SOURCES.length; i++) sourceNames[i] = SOURCES[i].name;

        ContentDialog.showSelectionList(activity, R.string.repository, sourceNames, false, (sourcePositions) -> {
            if (sourcePositions.isEmpty()) return;
            final PreloaderDialog preloaderDialog = new PreloaderDialog(activity);
            preloaderDialog.show(R.string.loading);
            HttpUtils.download(SOURCES[sourcePositions.get(0)].catalogUrl, (content) -> activity.runOnUiThread(() -> {
                preloaderDialog.close();
                ArrayList<Entry> entries = parseCatalog(content);
                if (entries.isEmpty()) {
                    AppUtils.showToast(activity, R.string.there_are_no_items_to_download);
                    return;
                }
                showTypePicker(activity, entries, onInstalled);
            }));
        });
    }

    private static void showTypePicker(final Activity activity, final ArrayList<Entry> entries,
                                       final Callback<String> onInstalled) {
        final ArrayList<GeneralComponents.Type> availableTypes = new ArrayList<>();
        final ArrayList<String> typeNames = new ArrayList<>();
        for (GeneralComponents.Type type : TYPES) {
            int count = 0;
            for (Entry entry : entries) if (entry.type == type) count++;
            if (count == 0) continue;
            availableTypes.add(type);
            typeNames.add(type.title() + " (" + count + ")");
        }

        if (availableTypes.isEmpty()) {
            AppUtils.showToast(activity, R.string.there_are_no_items_to_download);
            return;
        }

        ContentDialog.showSelectionList(activity, R.string.select_component_type,
            typeNames.toArray(new String[0]), false, (typePositions) -> {
                if (typePositions.isEmpty()) return;
                final GeneralComponents.Type type = availableTypes.get(typePositions.get(0));
                final ArrayList<Entry> filtered = new ArrayList<>();
                for (Entry entry : entries) if (entry.type == type) filtered.add(entry);
                if (filtered.isEmpty()) {
                    AppUtils.showToast(activity, R.string.there_are_no_items_to_download);
                    return;
                }

                String[] entryNames = new String[filtered.size()];
                for (int i = 0; i < filtered.size(); i++) entryNames[i] = filtered.get(i).displayName;

                ContentDialog.showSelectionList(activity, R.string.select_file, entryNames, false, (entryPositions) -> {
                    if (entryPositions.isEmpty()) return;
                    downloadAndInstall(activity, filtered.get(entryPositions.get(0)), onInstalled);
                });
            });
    }

    private static ArrayList<Entry> parseCatalog(String content) {
        ArrayList<Entry> entries = new ArrayList<>();
        if (content == null || content.isEmpty()) return entries;
        try {
            JSONArray array = new JSONArray(content);
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object == null) continue;
                GeneralComponents.Type type = matchType(object.optString("type", ""));
                if (type == null) continue;
                String downloadUrl = object.optString("remoteUrl", "");
                if (!downloadUrl.toLowerCase(Locale.ENGLISH).endsWith(".wcp")) continue;
                String displayName = object.optString("verName", "");
                if (displayName.isEmpty()) {
                    displayName = downloadUrl.substring(downloadUrl.lastIndexOf('/') + 1)
                        .replaceAll("(?i)\\.wcp$", "");
                }
                addEntry(entries, type, displayName, downloadUrl);
            }
        }
        catch (Exception ignored) {}
        return entries;
    }

    private static GeneralComponents.Type matchType(String rawType) {
        String type = rawType == null ? "" : rawType.trim().toLowerCase(Locale.ENGLISH)
            .replace("-", "").replace("_", "");
        if (type.equals("dxvk")) return GeneralComponents.Type.DXVK;
        if (type.equals("vkd3d")) return GeneralComponents.Type.VKD3D;
        if (type.equals("wined3d")) return GeneralComponents.Type.WINED3D;
        return null;
    }

    private static void addEntry(ArrayList<Entry> entries, GeneralComponents.Type type,
                                 String displayName, String downloadUrl) {
        for (Entry entry : entries) {
            if (entry.type == type && entry.downloadUrl.equals(downloadUrl)) return;
        }
        entries.add(new Entry(type, displayName, downloadUrl));
    }

    private static void downloadAndInstall(final Activity activity, final Entry entry,
                                           final Callback<String> onInstalled) {
        String identifier = GeneralComponents.normalizeComponentIdentifier(entry.type, entry.displayName);
        if (identifier.isEmpty()) {
            String fileName = entry.downloadUrl.substring(entry.downloadUrl.lastIndexOf('/') + 1);
            identifier = GeneralComponents.normalizeComponentIdentifier(entry.type, fileName);
        }
        identifier = identifier.replaceAll("[^A-Za-z0-9._ -]", "_").trim();
        if (identifier.isEmpty()) identifier = "component-" + System.currentTimeMillis();

        String typeName = entry.type.name().toLowerCase(Locale.ENGLISH);
        final String installedIdentifier = identifier;
        File destination = new File(GeneralComponents.getComponentDir(entry.type, activity),
            typeName + "-" + identifier + ".wcp");
        if (destination.isFile()) destination.delete();

        HttpUtils.download(activity, entry.downloadUrl, destination, (success) -> {
            if (success) onInstalled.call(installedIdentifier);
            else AppUtils.showToast(activity, R.string.a_network_error_occurred);
        });
    }
}
