package com.winlator.box64;

import android.content.Context;

import com.winlator.core.ArrayUtils;
import com.winlator.core.StreamUtils;
import com.winlator.xenvironment.RootFS;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

public abstract class Box64Utils {
    /**
     * Single source of truth for Box64 version identity.
     * Extracts the first {@code X.Y[.Z]} number from any label the UI,
     * prefs, containers or shortcuts may carry ("0.3.8", "Box64 0.3.8",
     * "box64-0.4.0", "v0.4.4", "BOX64_V0.4.0", ...). Returns "" if none
     * found so callers can fall back to the default version.
     * Using a regex (instead of naive replace("box64-","").replace("v",""))
     * guarantees every selection maps 1:1 to its own asset and can never
     * rotate (0.3.8->0.4.0 etc.) or mis-handle "Box64 0.3.8" (space vs '-').
     */
    public static String normalizeBox64Version(String raw) {
        if (raw == null) return "";
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d+\\.\\d+(?:\\.\\d+)?)")
                .matcher(raw);
            if (m.find()) return m.group(1).trim();
        }
        catch (Exception ignored) {}
        return "";
    }

    /**
     * Minimum Box64 build that handles Wine 11's 64KiB allocation
     * granularity. 0.4.5 retries a Wine mmap whose result is not 64KiB
     * aligned; earlier builds return such an address, Wine 11 then calls
     * set_mem_area_state() with an unaligned size and aborts on
     * {@code Assertion '!(size & granularity_mask)' failed}.
     */
    public static final String MIN_BOX64_FOR_WINE11 = "0.4.5";

    /**
     * Resolves the Box64 version a session will actually run. Wine 11.x
     * needs 0.4.5 or newer; older per-container/global selections are
     * transparently upgraded for such sessions. Wine 10.x and older keep
     * the requested version untouched.
     *
     * @param requestedVersion the resolved Box64 version, any label form.
     * @param wineMajorVersion the container Wine's major version, or -1.
     * @return the normalized version to install and run.
     */
    public static String resolveWineCompatibleBox64Version(String requestedVersion, int wineMajorVersion) {
        String requested = normalizeBox64Version(requestedVersion);
        if (requested.isEmpty()) requested = com.winlator.core.DefaultVersion.BOX64;
        if (wineMajorVersion >= 11 && compareBox64Versions(requested, MIN_BOX64_FOR_WINE11) < 0) {
            android.util.Log.w("WinlatorBox64", "Box64 " + requested + " predates the Wine 11 memory-granularity fix; using "
                + MIN_BOX64_FOR_WINE11 + " for this session");
            return MIN_BOX64_FOR_WINE11;
        }
        return requested;
    }

    private static int compareBox64Versions(String a, String b) {
        int[] va = parse(a);
        int[] vb = parse(b);
        for (int i = 0; i < 3; i++) {
            if (va[i] != vb[i]) return Integer.compare(va[i], vb[i]);
        }
        return 0;
    }

    private static int[] parse(String version) {
        int[] out = {0, 0, 0};
        String norm = normalizeBox64Version(version);
        if (norm.isEmpty()) return out;
        String[] parts = norm.split("\\.");
        for (int i = 0; i < Math.min(3, parts.length); i++) {
            try {
                out[i] = Integer.parseInt(parts[i]);
            }
            catch (NumberFormatException ignored) {}
        }
        return out;
    }

    public static String extractBinVersion(Context context) {
        File binFile = new File(RootFS.find(context).getRootDir(), "/usr/local/bin/box64");
        try (BufferedInputStream inStream = new BufferedInputStream(new FileInputStream(binFile), StreamUtils.BUFFER_SIZE)) {
            int bytesRead;
            byte[] buffer = new byte[4096];
            final byte[] str = {'B','o','x','6','4',' ','a','r','m','6','4',' ','v'};
            // Keep the trailing bytes between reads so a "Box64 arm64 vX.Y.Z"
            // marker split across two 4K chunks is still found. The old code
            // searched each chunk independently and could miss/truncate it.
            byte[] carry = new byte[0];
            while ((bytesRead = inStream.read(buffer)) != -1) {
                byte[] window;
                if (carry.length > 0) {
                    window = new byte[carry.length + bytesRead];
                    System.arraycopy(carry, 0, window, 0, carry.length);
                    System.arraycopy(buffer, 0, window, carry.length, bytesRead);
                }
                else {
                    window = new byte[bytesRead];
                    System.arraycopy(buffer, 0, window, 0, bytesRead);
                }
                int windowLen = window.length;
                int index = ArrayUtils.indexOf(window, 0, windowLen, str);
                if (index != ArrayUtils.INDEX_NOT_FOUND) {
                    int start = index + str.length;
                    // Version may run past this window; scan forward across
                    // subsequent chunks until the terminating space (or a
                    // non-version byte) instead of truncating at the edge.
                    StringBuilder ver = new StringBuilder();
                    int pos = start;
                    boolean terminated = false;
                    while (true) {
                        while (pos < windowLen) {
                            byte b = window[pos++];
                            if (b == (byte)' ') { terminated = true; break; }
                            if ((b >= '0' && b <= '9') || b == '.' || b == '-' || b == '+'
                                || (b >= 'a' && b <= 'z') || (b >= 'A' && b <= 'Z')) {
                                ver.append((char) b);
                            }
                            else { terminated = true; break; }
                            if (ver.length() > 32) { terminated = true; break; }
                        }
                        if (terminated || ver.length() == 0) break;
                        // Ran off the end without a terminator: pull more.
                        int more = inStream.read(buffer);
                        if (more == -1) break;
                        window = new byte[more];
                        System.arraycopy(buffer, 0, window, 0, more);
                        windowLen = more;
                        pos = 0;
                    }
                    String raw = ver.toString();
                    String norm = normalizeBox64Version(raw);
                    return !norm.isEmpty() ? norm : raw;
                }
                // Preserve overlap for the next iteration.
                int keep = Math.min(windowLen, str.length + 32);
                carry = new byte[keep];
                System.arraycopy(window, windowLen - keep, carry, 0, keep);
            }
        }
        catch (IOException e) {}
        return "";
    }
}
