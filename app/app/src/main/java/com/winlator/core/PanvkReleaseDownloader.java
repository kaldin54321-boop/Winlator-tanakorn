package com.winlator.core;

import android.app.Activity;
import android.widget.Spinner;

import com.winlator.R;
import com.winlator.contentdialog.ContentDialog;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Downloads PanVK driver packages from the FristOneRR GitHub releases.
 * This provider is passed only by the PanVK configuration dialog, so other
 * renderers never see the release-backed download entry.
 */
public abstract class PanvkReleaseDownloader {
    public static final String RELEASES_API_URL =
        "https://api.github.com/repos/FristOneRR/FristOneRR-Panvk-Driver/releases?per_page=100";

    public static class PanvkAsset {
        public final String name;
        public final String downloadUrl;

        public PanvkAsset(String name, String downloadUrl) {
            this.name = name;
            this.downloadUrl = downloadUrl;
        }
    }

    public static class PanvkRelease {
        public final String tagName;
        public final String name;
        public final List<PanvkAsset> assets;

        public PanvkRelease(String tagName, String name, List<PanvkAsset> assets) {
            this.tagName = tagName;
            this.name = name;
            this.assets = assets;
        }

        public String getDisplayName() {
            return name != null && !name.isEmpty() ? name : tagName;
        }
    }

    public interface ReleasesCallback {
        void onReleasesLoaded(List<PanvkRelease> releases);
    }

    public static void fetchReleases(Activity activity, ReleasesCallback callback) {
        PreloaderDialog preloaderDialog = new PreloaderDialog(activity);
        preloaderDialog.show(R.string.loading);
        HttpUtils.download(RELEASES_API_URL, (content) -> activity.runOnUiThread(() -> {
            preloaderDialog.close();
            List<PanvkRelease> releases = new ArrayList<>();
            if (!parseReleases(content, releases) && releases.isEmpty()) {
                AppUtils.showToast(activity, R.string.a_network_error_occurred);
                return;
            }
            callback.onReleasesLoaded(releases);
        }));
    }

    /** Appends releases parsed from one repository response; false on failure. */
    private static boolean parseReleases(String content, List<PanvkRelease> releases) {
        if (content == null || content.isEmpty()) return false;
        try {
            JSONArray jsonArray = new JSONArray(content);
            for (int i = 0; i < jsonArray.length(); i++) {
                JSONObject releaseObj = jsonArray.getJSONObject(i);
                String tagName = releaseObj.optString("tag_name", "");
                String name = releaseObj.optString("name", tagName);
                JSONArray assetsArray = releaseObj.optJSONArray("assets");
                List<PanvkAsset> assets = new ArrayList<>();
                if (assetsArray != null) {
                    for (int j = 0; j < assetsArray.length(); j++) {
                        JSONObject assetObj = assetsArray.getJSONObject(j);
                        String assetName = assetObj.optString("name", "");
                        String downloadUrl = assetObj.optString("browser_download_url", "");
                        assets.add(new PanvkAsset(assetName, downloadUrl));
                    }
                }
                releases.add(new PanvkRelease(tagName, name, assets));
            }
            return true;
        }
        catch (JSONException e) {
            return false;
        }
    }

    public static void showPanvkVersionDownloadDialog(Activity activity, Spinner spinner, String defaultItem, GeneralComponents.ItemFilter filter) {
        showPanvkVersionDownloadDialog(activity, (driverName) -> {
            if (spinner != null) {
                GeneralComponents.loadSpinner(GeneralComponents.Type.ADRENOTOOLS_DRIVER, spinner, driverName, defaultItem, filter);
            }
        });
    }

    /** Downloads and installs a PanVK driver with this app's adrenotools logic. */
    public static void showPanvkVersionDownloadDialog(Activity activity, Callback<String> onInstalled) {
        fetchReleases(activity, (releases) -> {
            if (releases.isEmpty()) {
                AppUtils.showToast(activity, R.string.there_are_no_items_to_download);
                return;
            }

            String[] releaseNames = new String[releases.size()];
            for (int i = 0; i < releases.size(); i++) {
                releaseNames[i] = releases.get(i).getDisplayName();
            }

            ContentDialog.showSelectionList(activity, R.string.select_release, releaseNames, false, (releasePositions) -> {
                if (releasePositions.isEmpty()) return;
                PanvkRelease selectedRelease = releases.get(releasePositions.get(0));

                // Only .zip driver packages are installable; checksum/other
                // release files are ignored entirely.
                List<PanvkAsset> zipAssets = new ArrayList<>();
                for (PanvkAsset asset : selectedRelease.assets) {
                    if (asset.name.toLowerCase(Locale.ENGLISH).endsWith(".zip")) zipAssets.add(asset);
                }

                if (zipAssets.isEmpty()) {
                    AppUtils.showToast(activity, R.string.there_are_no_items_to_download);
                    return;
                }

                String[] fileNames = new String[zipAssets.size()];
                for (int i = 0; i < zipAssets.size(); i++) {
                    fileNames[i] = zipAssets.get(i).name;
                }

                ContentDialog.showSelectionList(activity, R.string.select_file, fileNames, false, (filePositions) -> {
                    if (filePositions.isEmpty()) return;
                    PanvkAsset selectedAsset = zipAssets.get(filePositions.get(0));

                    File destination = new File(activity.getCacheDir(),
                        "panvk_release_" + System.currentTimeMillis() + "_" + selectedAsset.name);
                    if (destination.isFile()) destination.delete();

                    HttpUtils.download(activity, selectedAsset.downloadUrl, destination, (success) -> {
                        if (success) {
                            String driverName = GeneralComponents.installAdrenotoolsDriver(activity, destination,
                                selectedAsset.name);
                            FileUtils.delete(destination);
                            if (driverName != null) onInstalled.call(driverName);
                        }
                        else {
                            AppUtils.showToast(activity, R.string.a_network_error_occurred);
                        }
                    });
                });
            });
        });
    }
}
