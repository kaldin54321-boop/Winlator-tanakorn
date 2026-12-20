package com.winlator.win32;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.ArrayAdapter;
import android.widget.Spinner;

import androidx.annotation.NonNull;

import com.winlator.R;
import com.winlator.container.Container;
import com.winlator.core.WineRegistryEditor;

import java.io.File;
import java.util.concurrent.Executors;
import java.util.function.IntConsumer;

public abstract class WinVersions {
    public static final String DEFAULT_VERSION = "win10";

    public static class WinVersion {
        public final String version;
        public final String description;
        public final String currentVersion;
        public final byte majorVersion;
        public final byte minorVersion;
        public final int buildNumber;
        public final String csdVersion;

        public WinVersion(String version, String description, String currentVersion, int majorVersion, int minorVersion, int buildNumber, String csdVersion) {
            this.version = version;
            this.description = description;
            this.currentVersion = currentVersion;
            this.majorVersion = (byte)majorVersion;
            this.minorVersion = (byte)minorVersion;
            this.buildNumber = buildNumber;
            this.csdVersion = csdVersion;
        }

        @NonNull
        @Override
        public String toString() {
            return description;
        }
    }

    public static WinVersion[] getWinVersions() {
        return new WinVersion[]{
            new WinVersion("win11", "Windows 11", "6.3", 10, 0, 22000, ""),
            new WinVersion("win10", "Windows 10", "6.3", 10, 0, 19043, ""),
            new WinVersion("win81", "Windows 8.1", null, 6, 3, 9600, ""),
            new WinVersion("win8", "Windows 8", null, 6, 2, 9200, ""),
            new WinVersion("win2008r2", "Windows 2008 R2", null, 6, 1, 7601, "Service Pack 1"),
            new WinVersion("win7", "Windows 7", null, 6, 1, 7601, "Service Pack 1"),
            new WinVersion("win2008", "Windows 2008", null, 6, 0, 6002, "Service Pack 2"),
            new WinVersion("vista", "Windows Vista", null, 6, 0, 6002, "Service Pack 2"),
            new WinVersion("win2003", "Windows 2003", null, 5, 2, 3790, "Service Pack 2"),
            new WinVersion("winxp64", "Windows XP 64", null, 5, 2, 3790, "Service Pack 2"),
            new WinVersion("winxp", "Windows XP", null, 5, 1, 2600, "Service Pack 3"),
            new WinVersion("win2k", "Windows 2000", null, 5, 0, 2195, "Service Pack 4"),
        };
    }

    public static WinVersion findByKey(String versionKey) {
        if (versionKey == null) return null;
        for (WinVersion version : getWinVersions()) {
            if (version.version.equals(versionKey)) return version;
        }
        return null;
    }

    public static int indexOfKey(String versionKey) {
        if (versionKey == null) return -1;
        WinVersion[] winVersions = getWinVersions();
        for (int i = 0; i < winVersions.length; i++) {
            if (winVersions[i].version.equals(versionKey)) return i;
        }
        return -1;
    }

    private static WinVersion findByDescription(String description) {
        if (description == null) return null;
        String normalized = description.trim();
        for (WinVersion version : getWinVersions()) {
            if (version.description.equalsIgnoreCase(normalized)) return version;
        }
        return null;
    }

    private static WinVersion findByBuildNumber(Integer build) {
        if (build == null) return null;
        for (WinVersion version : getWinVersions()) {
            if (version.buildNumber == build) return version;
        }
        return null;
    }

    /**
     * Reads the container's configured Windows version. The explicit
     * container-settings selection persisted in extraData wins over the Wine
     * registry because Wine/boot-time registry rewrites can otherwise race
     * with (or overwrite) the registry value. Legacy containers without the
     * persisted selection fall back to the registry read below.
     * (Sync; call off the UI thread when the fallback path is taken.)
     */
    public static WinVersion getCurrentVersion(Container container) {
        WinVersion[] winVersions = getWinVersions();
        WinVersion fallback = winVersions[1];
        for (WinVersion version : winVersions) {
            if (version.version.equals(DEFAULT_VERSION)) fallback = version;
        }
        if (container == null) return fallback;

        WinVersion savedVersion = findByKey(container.getExtra("windowsVersion", ""));
        if (savedVersion != null) return savedVersion;

        File systemRegFile = new File(container.getRootDir(), ".wine/system.reg");
        if (!systemRegFile.isFile()) return fallback;

        // Wine rewrites system.reg while booting, and a version switch in
        // container settings is only reflected there; a read racing the
        // boot-time rewrite can transiently see an empty or stale
        // ProductName and silently fall back to the default (Win10) style.
        // Poll for up to ~15s (callers read this off the UI thread) and
        // remember the last build number seen: builds are unique per
        // style family, so they identify the version even when Wine
        // rewrites ProductName itself.
        Integer lastBuild = null;
        for (int attempt = 0; attempt < 30; attempt++) {
            try (WineRegistryEditor registryEditor = new WineRegistryEditor(systemRegFile)) {
                String key = "Software\\Microsoft\\Windows NT\\CurrentVersion";
                String productName = registryEditor.getStringValue(key, "ProductName", "");
                productName = productName.replaceAll("(Microsoft )|( Pro)", "").trim();
                // CurrentBuildNumber is written as a REG_SZ string by
                // WineUtils.setWinVersion (and by Wine itself), so reading it
                // with getDwordValue throws on the quoted string value and
                // caused every version switch to fall back to Windows 10.
                Integer build = null;
                String buildText = registryEditor.getStringValue(key, "CurrentBuildNumber", "");
                if (buildText != null && !buildText.trim().isEmpty()) {
                    try {
                        build = Integer.parseInt(buildText.trim());
                    }
                    catch (NumberFormatException ignored) {}
                }
                if (build == null) {
                    try {
                        build = registryEditor.getDwordValue(key, "CurrentBuildNumber");
                    }
                    catch (Exception ignored) {}
                }
                if (build != null) lastBuild = build;
                if (productName.isEmpty()) {
                    Thread.sleep(500);
                    continue;
                }

                for (WinVersion version : winVersions) {
                    if (version.description.equals(productName)) {
                        // Windows 11 may still report a Windows 10 product name.
                        if ("win10".equals(version.version) && build != null && build >= 22000) {
                            for (WinVersion win11 : winVersions) {
                                if ("win11".equals(win11.version)) return win11;
                            }
                        }
                        return version;
                    }
                }
                // Unrecognized ProductName (mid-rewrite): keep polling,
                // the build-number fallback below decides if it never settles.
                Thread.sleep(500);
            }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            catch (Exception ignored) {
                try { Thread.sleep(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
        }
        if (lastBuild != null) {
            for (WinVersion version : winVersions) {
                if (version.buildNumber == lastBuild) return version;
            }
        }
        return fallback;
    }

    public static void loadSpinner(final Container container, final Spinner sWinVersion) {
        loadSpinner(container, sWinVersion, null);
    }

    public static void loadSpinner(final Container container, final Spinner sWinVersion,
                                   final IntConsumer onLoaded) {
        final Context context = sWinVersion.getContext();
        final WinVersions.WinVersion[] winVersions = WinVersions.getWinVersions();

        byte oldPosition = 0;
        for (int i = 0; i < winVersions.length; i++) {
            if (winVersions[i].version.equals(WinVersions.DEFAULT_VERSION)) {
                oldPosition = (byte)i;
                break;
            }
        }

        sWinVersion.setAdapter(new ArrayAdapter<>(context, R.layout.spinner_dropdown_item, winVersions));
        sWinVersion.setSelection(oldPosition);
        sWinVersion.setTag(oldPosition);

        // Fast path: the explicit container-settings selection persisted by
        // ContainerDetailFragment. Selecting it synchronously avoids the
        // async registry load overwriting a choice made by the user while
        // the (large) system.reg was still being read.
        int savedPosition = container != null
            ? indexOfKey(container.getExtra("windowsVersion", "")) : -1;
        if (savedPosition >= 0) {
            sWinVersion.setSelection(savedPosition);
            sWinVersion.setTag((byte)savedPosition);
            sWinVersion.setEnabled(true);
            if (onLoaded != null) onLoaded.accept(savedPosition);
            return;
        }

        if (container == null) {
            if (onLoaded != null) onLoaded.accept(oldPosition);
            return;
        }

        final File systemRegFile = new File(container.getRootDir(), ".wine/system.reg");
        if (!systemRegFile.isFile()) {
            if (onLoaded != null) onLoaded.accept(oldPosition);
            return;
        }

        final byte expectedPosition = oldPosition;
        sWinVersion.setEnabled(false);
        Executors.newSingleThreadExecutor().execute(() -> {
            int position = expectedPosition;
            try (WineRegistryEditor registryEditor = new WineRegistryEditor(systemRegFile)) {
                String key = "Software\\Microsoft\\Windows NT\\CurrentVersion";
                String productName = registryEditor.getStringValue(key, "ProductName", "");
                productName = productName.replaceAll("(Microsoft )|( Pro)", "").trim();
                WinVersion matched = findByDescription(productName);
                if (matched == null) {
                    Integer build = null;
                    try {
                        String buildText = registryEditor.getStringValue(key, "CurrentBuildNumber", "");
                        if (buildText != null && !buildText.trim().isEmpty()) {
                            build = Integer.parseInt(buildText.trim());
                        }
                    }
                    catch (Exception ignored) {}
                    if (build == null) {
                        try {
                            build = registryEditor.getDwordValue(key, "CurrentBuildNumber");
                        }
                        catch (Exception ignored) {}
                    }
                    matched = findByBuildNumber(build);
                }
                if (matched != null) {
                    int matchedIndex = indexOfKey(matched.version);
                    if (matchedIndex >= 0) position = matchedIndex;
                }
            }
            catch (Exception ignored) {}

            final int newPosition = position;
            // Not sWinVersion.post(...): container-settings spinners are
            // detached data holders that are never attached to a window,
            // so View.post() would queue forever and the loaded callback
            // (which enables the field) would never fire.
            new Handler(Looper.getMainLooper()).post(() -> {
                // Race guard: if the selection changed while the registry was
                // loading, keep the user's choice instead of overwriting it
                // with the loaded registry value.
                int currentPosition = sWinVersion.getSelectedItemPosition();
                int finalPosition = currentPosition != expectedPosition
                    ? currentPosition : newPosition;
                if (finalPosition < 0 || finalPosition >= winVersions.length) {
                    finalPosition = newPosition;
                }
                sWinVersion.setSelection(finalPosition);
                sWinVersion.setTag((byte)finalPosition);
                sWinVersion.setEnabled(true);
                if (onLoaded != null) onLoaded.accept(finalPosition);
            });
        });
    }
}
