package com.winlator.core;

import android.content.Context;
import android.util.Log;

import com.winlator.core.GeneralComponents.Type;

import java.io.File;

/**
 * Adrenotools driver packages bundled in the apk (the same assets Winlator
 * Bionic ships under graphics_driver/adrenotools-*.tzst). They are seeded into
 * the regular ADRENOTOOLS_DRIVER component directory so the Adrenotools
 * selection always offers a known-good driver and the bundled entries cannot
 * be deleted. Both packages target Adreno GPUs and use the bionic/Android
 * driver ABI, which is what the Vortek host process loads them with.
 */
public abstract class AdrenotoolsDrivers {
    public static final String V863_NAME = "v863";
    public static final String TURNIP_NAME = "Turnip 26.2.0";

    private static final String MARKER = ".asset-version";

    private static final class Bundled {
        final String name;
        final String asset;
        final String version;

        Bundled(String name, String asset, String version) {
            this.name = name;
            this.asset = asset;
            this.version = version;
        }
    }

    private static final Bundled V863 = new Bundled(
        V863_NAME, "graphics_driver/adrenotools-v863.tzst", "v863-1");
    private static final Bundled TURNIP = new Bundled(
        TURNIP_NAME, "graphics_driver/adrenotools-turnip26.2.0.tzst", "turnip26.2.0-1");

    private static final Bundled[] BUNDLED = {V863, TURNIP};

    // Packages this apk seeded in an earlier release. They are deleted on
    // upgrade only when the marker proves they came from the apk, so a
    // user-imported package that happens to share the directory name stays.
    private static final Bundled[] RETIRED = {
        new Bundled("v819", null, "v819-1"),
        new Bundled("Turnip 25.1.0", null, "turnip25.1.0-1")
    };
    private static final Object LOCK = new Object();

    /** Seeds every bundled package once per asset version. */
    public static void ensureBundledDrivers(Context context) {
        if (context == null) return;
        synchronized (LOCK) {
            for (Bundled retired : RETIRED) removeRetired(context, retired);
            for (Bundled bundled : BUNDLED) seed(context, bundled);
        }
    }

    private static void removeRetired(Context context, Bundled retired) {
        File driverDir = new File(GeneralComponents.getComponentDir(Type.ADRENOTOOLS_DRIVER, context), retired.name);
        File marker = new File(driverDir, MARKER);
        if (!marker.isFile()) return;
        try {
            if (!retired.version.equals(FileUtils.readString(marker).trim())) return;
        }
        catch (Exception ignored) {
            return;
        }
        FileUtils.delete(driverDir);
        Log.i("Adrenotools", "Removed retired bundled driver " + retired.name);
    }

    /** Maps a package seeded under an older name to its bundled replacement. */
    public static String resolveDriverName(String driverName) {
        if (driverName == null) return null;
        String name = driverName.trim();
        if (name.equals("v819")) return V863_NAME;
        if (name.equals("Turnip 25.1.0")) return TURNIP_NAME;
        return driverName;
    }

    private static void seed(Context context, Bundled bundled) {
        File componentDir = GeneralComponents.getComponentDir(Type.ADRENOTOOLS_DRIVER, context);
        File driverDir = new File(componentDir, bundled.name);
        File marker = new File(driverDir, MARKER);
        if (marker.isFile()) {
            try {
                if (bundled.version.equals(FileUtils.readString(marker).trim())) return;
            }
            catch (Exception ignored) {}
        }

        File tempDir = new File(context.getCacheDir(), "adrenotools_bundled_" + System.currentTimeMillis());
        FileUtils.delete(tempDir);
        if (!tempDir.mkdirs()) return;

        boolean extracted = TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD,
            context, bundled.asset, tempDir);
        if (!extracted || !new File(tempDir, "meta.json").isFile() || findLibrary(tempDir) == null) {
            Log.e("Adrenotools", "Bundled driver asset missing or invalid: " + bundled.asset);
            FileUtils.delete(tempDir);
            return;
        }

        if (driverDir.exists() && !marker.isFile()) {
            // A user-imported package already owns this name; keep it.
            Log.w("Adrenotools", "Not seeding bundled driver, user package exists: " + driverDir);
            FileUtils.delete(tempDir);
            return;
        }

        File staging = new File(componentDir, bundled.name + ".staging");
        FileUtils.delete(staging);
        if (!tempDir.renameTo(staging)) {
            FileUtils.copy(tempDir, staging);
            FileUtils.delete(tempDir);
        }
        FileUtils.writeString(new File(staging, MARKER), bundled.version);

        if (driverDir.exists()) FileUtils.delete(driverDir);
        if (!staging.renameTo(driverDir)) {
            FileUtils.copy(staging, driverDir);
            FileUtils.delete(staging);
        }
        Log.i("Adrenotools", "Seeded bundled driver " + bundled.name + " (" + bundled.version + ")");
    }

    private static File findLibrary(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return null;
        for (File file : files) if (file.isFile() && file.getName().endsWith(".so")) return file;
        return null;
    }

    /** True for the apk-seeded packages (not removable). */
    public static boolean isBundledName(String driverName) {
        for (Bundled bundled : BUNDLED) if (bundled.name.equals(driverName)) return true;
        return false;
    }

    /** Preferred package for a fresh Adrenotools selection. */
    public static String getDefaultDriverName() {
        return TURNIP_NAME;
    }
}
