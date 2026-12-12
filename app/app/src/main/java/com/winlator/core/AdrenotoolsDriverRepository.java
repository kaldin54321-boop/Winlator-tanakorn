package com.winlator.core;

import android.app.Activity;

import com.winlator.R;
import com.winlator.contentdialog.ContentDialog;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Adreno driver feeds used by Bannerlator. The packages are ordinary
 * adrenotools zips; installation deliberately goes through
 * {@link GeneralComponents#installAdrenotoolsDriver} so drivers are stored
 * and loaded the same way as this app's bundled Vortek-wrapper drivers.
 */
public abstract class AdrenotoolsDriverRepository {
    private static final String NIGHTLIES = "https://raw.githubusercontent.com/The412Banner/Nightlies/refs/heads/main";

    private static final class Source {
        final String name;
        final String jsonUrl;
        final String githubOwner;
        final String githubRepo;
        final String assetPattern;

        Source(String name, String jsonUrl, String githubOwner, String githubRepo, String assetPattern) {
            this.name = name;
            this.jsonUrl = jsonUrl;
            this.githubOwner = githubOwner;
            this.githubRepo = githubRepo;
            this.assetPattern = assetPattern;
        }
    }

    private static final class Entry {
        final String displayName;
        final String downloadUrl;

        Entry(String displayName, String downloadUrl) {
            this.displayName = displayName;
            this.downloadUrl = downloadUrl;
        }
    }

    private static final Source[] SOURCES = {
        new Source("Kimchi", NIGHTLIES + "/kimchi_drivers.json", null, null, null),
        new Source("MTR / WinNative Drivers", NIGHTLIES + "/mtr_drivers.json", "WinNative-Emu", "Drivers", null),
        new Source("Banners-Turnip", NIGHTLIES + "/banners-turnip_drivers.json", null, null, null),
        new Source("StevenMXZ", NIGHTLIES + "/stevenmxz_drivers.json", null, null, null),
        new Source("whitebelyash", NIGHTLIES + "/white_drivers.json", null, null, null),
    };

    public static void showDownloadDialog(final Activity activity, final Callback<String> onInstalled) {
        if (activity == null) return;
        final String[] sourceNames = new String[SOURCES.length];
        for (int i = 0; i < SOURCES.length; i++) sourceNames[i] = SOURCES[i].name;

        ContentDialog.showSelectionList(activity, R.string.repository, sourceNames, false, (sourcePositions) -> {
            if (sourcePositions.isEmpty()) return;
            final PreloaderDialog preloaderDialog = new PreloaderDialog(activity);
            preloaderDialog.show(R.string.loading);
            fetchEntries(activity, SOURCES[sourcePositions.get(0)], (entries) -> {
                preloaderDialog.close();
                if (entries.isEmpty()) {
                    AppUtils.showToast(activity, R.string.there_are_no_items_to_download);
                    return;
                }

                String[] names = new String[entries.size()];
                for (int i = 0; i < entries.size(); i++) names[i] = entries.get(i).displayName;

                ContentDialog.showSelectionList(activity, R.string.select_file, names, false, (entryPositions) -> {
                    if (entryPositions.isEmpty()) return;
                    downloadAndInstall(activity, entries.get(entryPositions.get(0)), onInstalled);
                });
            });
        });
    }

    private static void fetchEntries(final Activity activity, final Source source, final Callback<ArrayList<Entry>> callback) {
        final ArrayList<Entry> entries = new ArrayList<>();
        if (source.jsonUrl == null) {
            fetchGithubEntries(activity, source, entries, callback);
            return;
        }
        HttpUtils.download(source.jsonUrl, (content) -> {
            parseJsonEntries(content, entries);
            fetchGithubEntries(activity, source, entries, callback);
        });
    }

    private static void fetchGithubEntries(final Activity activity, final Source source,
                                           final ArrayList<Entry> entries,
                                           final Callback<ArrayList<Entry>> callback) {
        if (source.githubOwner == null) {
            activity.runOnUiThread(() -> callback.call(entries));
            return;
        }
        String url = "https://api.github.com/repos/" + source.githubOwner + "/" + source.githubRepo + "/releases?per_page=100";
        HttpUtils.download(url, (content) -> {
            parseGithubEntries(content, source, entries);
            activity.runOnUiThread(() -> callback.call(entries));
        });
    }

    private static void parseJsonEntries(String content, ArrayList<Entry> entries) {
        if (content == null || content.isEmpty()) return;
        try {
            JSONArray array = new JSONArray(content);
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object == null) continue;
                String remoteUrl = object.optString("remoteUrl", "");
                if (!remoteUrl.toLowerCase(Locale.ENGLISH).endsWith(".zip")) continue;
                String verName = object.optString("verName", "");
                if (verName.isEmpty()) {
                    verName = remoteUrl.substring(remoteUrl.lastIndexOf('/') + 1).replaceAll("(?i)\\.zip$", "");
                }
                addEntry(entries, verName, remoteUrl);
            }
        }
        catch (Exception ignored) {}
    }

    private static void parseGithubEntries(String content, Source source, ArrayList<Entry> entries) {
        if (content == null || content.isEmpty()) return;
        Pattern filter = source.assetPattern != null
            ? Pattern.compile(source.assetPattern, Pattern.CASE_INSENSITIVE) : null;
        try {
            JSONArray releases = new JSONArray(content);
            for (int i = 0; i < releases.length(); i++) {
                JSONObject release = releases.optJSONObject(i);
                if (release == null) continue;
                JSONArray assets = release.optJSONArray("assets");
                if (assets == null) continue;
                for (int j = 0; j < assets.length(); j++) {
                    JSONObject asset = assets.optJSONObject(j);
                    if (asset == null) continue;
                    String name = asset.optString("name", "");
                    if (!name.toLowerCase(Locale.ENGLISH).endsWith(".zip")) continue;
                    if (filter != null && !filter.matcher(name).find()) continue;
                    String downloadUrl = asset.optString("browser_download_url", "");
                    if (downloadUrl.isEmpty()) continue;
                    addEntry(entries, name.substring(0, name.length() - 4), downloadUrl);
                }
            }
        }
        catch (Exception ignored) {}
    }

    private static void addEntry(ArrayList<Entry> entries, String displayName, String downloadUrl) {
        for (Entry entry : entries) {
            if (entry.downloadUrl.equals(downloadUrl)) return;
        }
        entries.add(new Entry(displayName, downloadUrl));
    }

    private static void downloadAndInstall(final Activity activity, final Entry entry, final Callback<String> onInstalled) {
        String safeName = entry.displayName.replaceAll("[^A-Za-z0-9._-]", "_") + ".zip";
        File destination = new File(activity.getCacheDir(),
            "adreno_driver_" + System.currentTimeMillis() + "_" + safeName);
        HttpUtils.download(activity, entry.downloadUrl, destination, (success) -> {
            if (!success) {
                AppUtils.showToast(activity, R.string.a_network_error_occurred);
                return;
            }
            String driverName = GeneralComponents.installAdrenotoolsDriver(activity, destination, safeName);
            FileUtils.delete(destination);
            if (driverName != null) onInstalled.call(driverName);
        });
    }
}
