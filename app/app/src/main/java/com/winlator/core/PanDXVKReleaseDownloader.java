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

/**
 * Downloads panDXVK packages from the isygold/panDXVK GitHub releases. Only
 * .wcp assets are offered; they are stored with the canonical
 * "pandxvk-&lt;identifier&gt;.wcp" name so the component spinner, the remove
 * button and GeneralComponents.extractFile agree on the identifier.
 */
public class PanDXVKReleaseDownloader {
    public static final String RELEASES_API_URL = "https://api.github.com/repos/isygold/panDXVK/releases";

    public static class PanDXVKAsset {
        public final String name;
        public final String downloadUrl;

        public PanDXVKAsset(String name, String downloadUrl) {
            this.name = name;
            this.downloadUrl = downloadUrl;
        }
    }

    public static class PanDXVKRelease {
        public final String tagName;
        public final String name;
        public final List<PanDXVKAsset> assets;

        public PanDXVKRelease(String tagName, String name, List<PanDXVKAsset> assets) {
            this.tagName = tagName;
            this.name = name;
            this.assets = assets;
        }

        public String getDisplayName() {
            return name != null && !name.isEmpty() ? name : tagName;
        }
    }

    public interface ReleasesCallback {
        void onReleasesLoaded(List<PanDXVKRelease> releases);
    }

    public static void fetchReleases(Activity activity, ReleasesCallback callback) {
        PreloaderDialog preloaderDialog = new PreloaderDialog(activity);
        preloaderDialog.show(R.string.loading);
        HttpUtils.download(RELEASES_API_URL, (content) -> activity.runOnUiThread(() -> {
            preloaderDialog.close();
            if (content != null && !content.isEmpty()) {
                try {
                    JSONArray jsonArray = new JSONArray(content);
                    List<PanDXVKRelease> releases = new ArrayList<>();
                    for (int i = 0; i < jsonArray.length(); i++) {
                        JSONObject releaseObj = jsonArray.getJSONObject(i);
                        String tagName = releaseObj.optString("tag_name", "");
                        String name = releaseObj.optString("name", tagName);
                        JSONArray assetsArray = releaseObj.optJSONArray("assets");
                        List<PanDXVKAsset> assets = new ArrayList<>();
                        if (assetsArray != null) {
                            for (int j = 0; j < assetsArray.length(); j++) {
                                JSONObject assetObj = assetsArray.getJSONObject(j);
                                String assetName = assetObj.optString("name", "");
                                String downloadUrl = assetObj.optString("browser_download_url", "");
                                assets.add(new PanDXVKAsset(assetName, downloadUrl));
                            }
                        }
                        releases.add(new PanDXVKRelease(tagName, name, assets));
                    }
                    callback.onReleasesLoaded(releases);
                }
                catch (JSONException e) {
                    AppUtils.showToast(activity, R.string.a_network_error_occurred);
                }
            }
            else {
                AppUtils.showToast(activity, R.string.a_network_error_occurred);
            }
        }));
    }

    public static void showPanDXVKVersionDownloadDialog(Activity activity, Spinner spinner, String defaultItem) {
        showPanDXVKVersionDownloadDialog(activity, (identifier) -> {
            if (spinner != null) {
                GeneralComponents.loadSpinner(GeneralComponents.Type.PANDXVK, spinner, identifier, defaultItem);
            }
        });
    }

    /** Downloads a panDXVK package into the component store; [onInstalled] gets its identifier. */
    public static void showPanDXVKVersionDownloadDialog(Activity activity, Callback<String> onInstalled) {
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
                PanDXVKRelease selectedRelease = releases.get(releasePositions.get(0));

                List<PanDXVKAsset> filteredAssets = new ArrayList<>();
                for (PanDXVKAsset asset : selectedRelease.assets) {
                    if (asset.name.toLowerCase().endsWith(".wcp")) filteredAssets.add(asset);
                }

                if (filteredAssets.isEmpty()) {
                    AppUtils.showToast(activity, R.string.there_are_no_items_to_download);
                    return;
                }

                String[] fileNames = new String[filteredAssets.size()];
                for (int i = 0; i < filteredAssets.size(); i++) {
                    fileNames[i] = filteredAssets.get(i).name;
                }

                ContentDialog.showSelectionList(activity, R.string.select_file, fileNames, false, (filePositions) -> {
                    if (filePositions.isEmpty()) return;
                    PanDXVKAsset selectedAsset = filteredAssets.get(filePositions.get(0));

                    String identifier = GeneralComponents.normalizeComponentIdentifier(GeneralComponents.Type.PANDXVK, selectedAsset.name);
                    if (identifier.isEmpty()) {
                        AppUtils.showToast(activity, R.string.a_network_error_occurred);
                        return;
                    }

                    File destination = new File(GeneralComponents.getComponentDir(GeneralComponents.Type.PANDXVK, activity),
                        "pandxvk-"+identifier+".wcp");
                    if (destination.isFile()) destination.delete();

                    HttpUtils.download(activity, selectedAsset.downloadUrl, destination, (success) -> {
                        if (success) {
                            onInstalled.call(identifier);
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
