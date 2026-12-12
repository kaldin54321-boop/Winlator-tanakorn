package com.winlator.core;

import android.content.Context;
import android.system.Os;

import com.winlator.box64.Box64Utils;
import com.winlator.container.Container;
import com.winlator.xenvironment.RootFS;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Makes stock Linux Wine builds (e.g. Kron4ek) bootable on Android.
 *
 * <p>Upstream wineserver computes its server dir as {@code /tmp/.wine-<uid>}
 * unless compiled with {@code __ANDROID__} (Winlator@Frost's own builds instead
 * hardcode a rootfs path). Desktop builds like Kron4ek therefore die
 * instantly on Android ({@code wineserver: mkdir /tmp/.wine-UID: Permission
 * denied}) and the container drops back to the main menu. The path is baked
 * into two binaries that must agree with each other: {@code bin/wineserver}
 * (creates the dir, literal {@code /tmp/.wine-%u}) and the client's
 * {@code lib/wine/<arch>-unix/ntdll.so} (locates it, literal
 * {@code /tmp/.wine-%u/server-%llx-%llx}).
 *
 * <p>This patcher retargets both literals (each referenced by RIP-relative
 * LEAs) to {@code <rootfs>/tmp/...} computed at runtime for this device.
 * The longer replacement is appended at EOF and mapped by extending the
 * identity-mapped first PT_LOAD (file offset == virtual address, which also
 * keeps the appended bytes out of the BSS); each LEA's disp32 is rewritten
 * so no instruction changes size. Patched (Android-aware) builds contain
 * neither literal and are never touched. Stock files are backed up once as
 * {@code *.winlator-stock}; every step is verified before anything is
 * written, the written files are re-verified afterwards, and files are
 * replaced atomically, so an unsupported build is simply left alone. After
 * patching, both binaries must pass a standalone {@code --version} smoke
 * test under box64; otherwise the stock files are restored and the build is
 * marked revoked ({@code .winlator-serverdir-revoked-v2}) so it is never
 * patched again.
 *
 * <p>Earlier versions of this patcher extended the <em>last</em> PT_LOAD to
 * cover the appended string. For Wine 10.20+/Kron4ek that LOAD is the RW
 * segment whose original file range stops at {@code .bss}; extending it
 * over {@code .comment/.symtab/.strtab} mapped file data over the BSS and
 * corrupted statics such as {@code debug_options}, so Wine crashed in
 * {@code dbg_init()} before printing anything. v2 detects that layout,
 * restores the {@code .winlator-stock} backup on first use, and patches
 * through the identity LOAD instead.
 */
public abstract class WineServerDirPatcher {
    private static final String TAG = "WineServerDir";
    private static final int MAX_BINARY_SIZE = 64 * 1024 * 1024;
    private static final int EM_X86_64 = 62;
    private static final int PT_LOAD = 1;
    private static final int PF_R = 4;
    private static final int SHT_NOBITS = 8;
    private static final long SHF_ALLOC = 0x2;
    private static final String BACKUP_SUFFIX = ".winlator-stock";
    private static final String TMP_SUFFIX = ".winlator-tmp";
    private static final String PATCH_MARKER = ".winlator-serverdir-v2";
    private static final String LEGACY_REVOKE_MARKER = ".winlator-serverdir-revoked";
    private static final String REVOKE_MARKER = ".winlator-serverdir-revoked-v2";
    /** Wine 11's default 47-bit address-space limit and our 39-bit, 64K-aligned one. */
    private static final long WINE11_ADDRESS_LIMIT_OLD = 0x7fffffff0000L;
    private static final long WINE11_ADDRESS_LIMIT_NEW = 0x7fffff0000L;
    /** Wine 11.22 wineserver EXE randomization range and our box64-safe one. */
    private static final long WINE1122_EXE_BASE_OLD_START = 0x7ff600000000L;
    private static final long WINE1122_EXE_BASE_OLD_RANGE = 0x200000000L;
    private static final long WINE1122_EXE_BASE_NEW_START = 0x7f00000000L;
    private static final long WINE1122_EXE_BASE_NEW_RANGE = 0x80000000L;

    private static class LoadSegment {
        int phdrOffset;
        int flags;
        long fileOffset;
        long vaddr;
        long fileSize;
        long memSize;
    }

    private static class Section {
        int type;
        long flags;
        long addr;
        long offset;
        long size;
    }

    private static class LeaRef {
        int insnOffset;
        long targetOffset;
    }

    /**
     * Patches a custom Wine install in place so its wineserver and clients
     * use a writable server dir. No-op for the main Wine version and for
     * builds that do not carry the upstream {@code /tmp} literals.
     *
     * @return true if any file was changed.
     */
    public static boolean ensurePatched(Context context, Container container) {
        if (context == null || container == null || WineInfo.isMainWineVersion(container.getWineVersion())) return false;
        try {
            WineInfo wineInfo = WineInfo.fromIdentifier(context, container.getWineVersion());
            String winePath = wineInfo.path;
            if (winePath == null) return false;
            File wineRoot = new File(winePath);
            // Only stock Linux builds need (and are safe with) these binary
            // patches. Android-aware .whp builds carry neither literal and are
            // left exactly as their author built them.
            boolean stockBuild = WineInstaller.isStockLinuxWine(wineRoot);
            File revokeMarker = new File(wineRoot, REVOKE_MARKER);
            if (revokeMarker.isFile()) {
                android.util.Log.i(TAG, "Patch revoked for " + container.getWineVersion() + ", skipping");
                return false;
            }
            File patchMarker = new File(wineRoot, PATCH_MARKER);
            if (!patchMarker.isFile()) {
                // Migrate from the v1 patcher, which extended the last LOAD and
                // could map file data over the BSS. Restore the stock files it
                // backed up, ignore its (buggy) revoke marker, and patch fresh.
                new File(wineRoot, LEGACY_REVOKE_MARKER).delete();
                boolean restored = restoreKnownBackups(wineRoot);
                android.util.Log.i(TAG, "Migrating server-dir patch for "
                    + container.getWineVersion() + " (restoredStock=" + restored + ")");
            }

            String serverBase = RootFS.find(context).getRootDir().getPath() + "/tmp";
            boolean changed = false;
            List<File> attempted = new ArrayList<>();

            File serverBin = new File(wineRoot, "bin/wineserver");
            byte[] serverOriginal = ascii("/tmp/.wine-%u\0");
            byte[] serverReplacement = ascii(serverBase + "/.wine-%u\0");
            if (serverBin.isFile()) {
                attempted.add(serverBin);
                if (patchOne(serverBin, serverOriginal, serverReplacement)) changed = true;
            }

            final String[] clientPaths = {
                "lib/wine/x86_64-unix/ntdll.so",
                "lib64/wine/x86_64-unix/ntdll.so",
                "lib/wine/i386-unix/ntdll.so"
            };
            byte[] clientOriginal = ascii("/tmp/.wine-%u/server-%llx-%llx\0");
            byte[] clientReplacement = ascii(serverBase + "/.wine-%u/server-%llx-%llx\0");
            for (int i = 0; i < clientPaths.length; i++) {
                File client = new File(wineRoot, clientPaths[i]);
                if (i > 0 && !client.isFile()) continue;
                if (client.isFile()) attempted.add(client);
                if (patchOne(client, clientOriginal, clientReplacement)) changed = true;
            }

            // Wine 11 assumes a 47-bit host address space and 64KiB memory-area
            // granularity. Under box64 the guest is limited to 39 bits and the
            // host mmap granularity is 4K, so the first-thread allocation fails
            // and the memory-area asserts abort before any output. Clamp the
            // limits to a 64KiB-aligned 39-bit address and relax only those two
            // granularity sanity branches. Wine 10 and older are untouched.
            if (stockBuild && WineInstaller.wineMajorVersion(wineInfo.version) >= 11) {
                final String[] wine11NtdllPaths = {
                    "lib/wine/x86_64-unix/ntdll.so",
                    "lib64/wine/x86_64-unix/ntdll.so"
                };
                for (String path : wine11NtdllPaths) {
                    File ntdll = new File(wineRoot, path);
                    if (ntdll.isFile() && patchWine11Ntdll(ntdll)) changed = true;
                }
            }

            // Wine 11.22 randomizes every 64-bit main image in
            // [0x7ff600000000, 0x7ff800000000). That range is far above
            // box64's 39-bit guest limit, so services/winedevice/explorer
            // fault on execute at their image base. Retarget the range to
            // just below the limit. The sequence is unique to 11.22+ and
            // the check makes this idempotent; other builds are untouched.
            if (WineInstaller.wineMajorVersion(wineInfo.version) >= 11
                    && patchWine1122ExeBase(serverBin)) changed = true;
            android.util.Log.i(TAG, "ensurePatched " + container.getWineVersion() + " changed=" + changed);
            if (changed && !smokeTest(context, container, wineRoot)) {
                android.util.Log.e(TAG, "Smoke test failed for " + container.getWineVersion()
                    + ", restoring stock files and revoking future patches");
                for (File file : attempted) restoreBackup(file);
                restoreKnownBackups(wineRoot);
                try {
                    FileUtils.writeString(revokeMarker, "1\n");
                }
                catch (Exception ignored) {}
                return true;
            }
            if (changed) {
                try {
                    FileUtils.writeString(patchMarker, "1\n");
                }
                catch (Exception ignored) {}
            }
            return changed;
        }
        catch (Exception e) {
            return false;
        }
    }

    private static List<File> patchTargets(File wineRoot) {
        List<File> targets = new ArrayList<>();
        targets.add(new File(wineRoot, "bin/wineserver"));
        targets.add(new File(wineRoot, "lib/wine/x86_64-unix/ntdll.so"));
        targets.add(new File(wineRoot, "lib64/wine/x86_64-unix/ntdll.so"));
        targets.add(new File(wineRoot, "lib/wine/i386-unix/ntdll.so"));
        return targets;
    }

    /** Restores every stock backup left by this or the previous patcher. */
    private static boolean restoreKnownBackups(File wineRoot) {
        boolean restored = false;
        for (File target : patchTargets(wineRoot)) {
            File backup = new File(target.getPath() + BACKUP_SUFFIX);
            if (backup.isFile()) {
                restoreBackup(target);
                restored = true;
            }
            FileUtils.delete(new File(target.getPath() + TMP_SUFFIX));
        }
        return restored;
    }

    private static void restoreBackup(File target) {
        try {
            File backup = new File(target.getPath() + BACKUP_SUFFIX);
            if (!backup.isFile()) return;
            File tmp = new File(target.getPath() + ".winlator-restore-tmp");
            FileUtils.delete(tmp);
            if (!FileUtils.copy(backup, tmp)) return;
            int mode = 0644;
            try {
                mode = Os.stat(backup.getAbsolutePath()).st_mode & 0777;
            }
            catch (Exception ignored) {}
            FileUtils.chmod(tmp, mode);
            if (tmp.renameTo(target)) {
                android.util.Log.i(TAG, "Restored stock " + target.getName());
            }
            else {
                FileUtils.delete(tmp);
            }
        }
        catch (Exception ignored) {}
    }

    /**
     * Runs the patched binaries standalone (--version exits before any
     * prefix work). x86_64 ELFs cannot execute directly on ARM Android, so
     * both go through box64 exactly like a real container boot.
     */
    private static boolean smokeTest(Context context, Container container, File wineRoot) {
        try {
            // Use the CONTAINER's effective Box64 version, not the global pref.
            // The old code always extracted the global version here, clobbering
            // a per-container choice (e.g. container=0.3.8, global=0.4.4) and
            // producing the "mixed/inconsistent version" reports.
            String effectiveBox64 = container != null ? container.getBox64Version() : null;
            if (effectiveBox64 == null || effectiveBox64.isEmpty()) {
                try {
                    effectiveBox64 = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)
                        .getString("box64_version", DefaultVersion.BOX64);
                }
                catch (Exception ignored) { effectiveBox64 = DefaultVersion.BOX64; }
            }
            effectiveBox64 = Box64Utils.normalizeBox64Version(effectiveBox64);
            if (effectiveBox64.isEmpty()) effectiveBox64 = DefaultVersion.BOX64;
            // Probe the version the session will actually run, including the
            // Wine 11 minimum (0.4.5), so the smoke test never passes on a
            // binary that will not be used for the real launch.
            int smokeWineMajor = -1;
            try {
                WineInfo smokeWineInfo = container != null
                    ? WineInfo.fromIdentifier(context, container.getWineVersion()) : null;
                smokeWineMajor = WineInstaller.wineMajorVersion(smokeWineInfo != null ? smokeWineInfo.version : null);
            }
            catch (Exception ignored) {}
            effectiveBox64 = Box64Utils.resolveWineCompatibleBox64Version(effectiveBox64, smokeWineMajor);
            // On the first boot after a fresh install box64 has not been
            // extracted yet (that happens in the launcher afterwards), so make
            // sure it is in place instead of skipping the test when it matters
            // most. This only touches files, never the UI.
            com.winlator.xenvironment.components.GuestProgramLauncherComponent.ensureBox64Extracted(context, effectiveBox64);
            RootFS rootFS = RootFS.find(context);
            File rootDir = rootFS.getRootDir();
            File box64Bin = new File(rootDir, "usr/local/bin/box64");
            if (!box64Bin.isFile()) {
                android.util.Log.i(TAG, "box64 not installed yet, skipping smoke test");
                return true;
            }
            EnvVars envVars = new EnvVars();
            envVars.put("PATH", new File(wineRoot, "bin").getPath() + ":/usr/bin:/bin");
            envVars.put("TMPDIR", rootDir.getPath() + "/tmp");
            envVars.put("HOME", rootDir.getPath() + RootFS.HOME_PATH);
            envVars.put("USER", RootFS.USER);
            // Point at a throwaway prefix so the probes can never touch a
            // real container even if a future wine version does more work
            // for --version than just printing.
            envVars.put("WINEPREFIX", rootDir.getPath() + "/tmp/wine-smoke-test");
            envVars.put("LD_LIBRARY_PATH", rootFS.getLibDir().getPath());
            envVars.put("BOX64_LD_LIBRARY_PATH", rootDir.getPath() + "/lib/x86_64-linux-gnu");
            envVars.put("BOX64_NOBANNER", "1");
            String box64 = box64Bin.getPath();
            File serverBin = new File(wineRoot, "bin/wineserver");
            if (!runAndWait(rootDir, envVars, box64 + " " + serverBin.getPath() + " --version", 30)) {
                android.util.Log.e(TAG, "wineserver smoke test failed");
                return false;
            }
            // Probe the loader box64 can actually execute: classic non-WoW64
            // builds ship a 32-bit bin/wine that box64 cannot run, so test
            // bin/wine64 there instead of failing a healthy install.
            File wineBin = new File(wineRoot, "bin/wine");
            File wineBin64 = new File(wineRoot, "bin/wine64");
            File probeBin = wineBin;
            try {
                String loader = WineInstaller.getWineLoaderExecutable(wineRoot, wineRoot.getName());
                if (loader.equals("wine64") && wineBin64.isFile()) probeBin = wineBin64;
            }
            catch (Exception ignored) {}
            if (probeBin.isFile() && !runAndWait(rootDir, envVars, box64 + " " + probeBin.getPath() + " --version", 60)) {
                android.util.Log.e(TAG, "wine smoke test failed");
                return false;
            }
            android.util.Log.i(TAG, "Smoke test passed");
            return true;
        }
        catch (Exception e) {
            return false;
        }
    }

    private static boolean runAndWait(File workDir, EnvVars envVars, String command, int timeoutSec) {
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        final int[] code = {Integer.MIN_VALUE};
        int pid = -1;
        try {
            pid = ProcessHelper.exec(command, envVars, workDir, (status) -> {
                code[0] = status;
                latch.countDown();
            });
        }
        catch (Exception e) {
            return false;
        }
        try {
            if (!latch.await(timeoutSec, java.util.concurrent.TimeUnit.SECONDS)) {
                if (pid != -1) {
                    try {
                        android.os.Process.killProcess(pid);
                    }
                    catch (Exception ignored) {}
                }
                return false;
            }
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return code[0] == 0;
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] readAll(File file) throws Exception {
        long length = file.length();
        if (length <= 0 || length > MAX_BINARY_SIZE) throw new Exception("bad size");
        try (InputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream((int) length)) {
            byte[] buf = new byte[65536];
            int read;
            while ((read = in.read(buf)) != -1) out.write(buf, 0, read);
            return out.toByteArray();
        }
    }

    private static List<Integer> indexOfAll(byte[] data, byte[] needle) {
        List<Integer> hits = new ArrayList<>();
        outer:
        for (int i = 0; i <= data.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (data[i + j] != needle[j]) continue outer;
            }
            hits.add(i);
        }
        return hits;
    }

    private static class ElfMap {
        final List<LoadSegment> loads = new ArrayList<>();
        long phoff;
        int phentsize;
        int phnum;
    }

    private static ElfMap parseElf(byte[] data) throws Exception {
        if (data.length < 64 || data[0] != 0x7F || data[1] != 'E' || data[2] != 'L' || data[3] != 'F') {
            throw new Exception("not ELF");
        }
        if (data[4] != 2 || data[5] != 1) throw new Exception("not 64-bit LE");
        ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        if (buf.getShort(18) != EM_X86_64) throw new Exception("not x86_64");
        ElfMap map = new ElfMap();
        map.phoff = buf.getLong(0x20);
        map.phentsize = buf.getShort(0x36) & 0xFFFF;
        map.phnum = buf.getShort(0x38) & 0xFFFF;
        if (map.phoff <= 0 || map.phoff >= data.length || map.phentsize < 56 || map.phnum <= 0 || map.phnum > 64) {
            throw new Exception("bad PHDR table");
        }
        for (int i = 0; i < map.phnum; i++) {
            int o = (int) (map.phoff + (long) i * map.phentsize);
            if (o + 56 > data.length) throw new Exception("PHDR overflow");
            if (buf.getInt(o) != PT_LOAD) continue;
            LoadSegment seg = new LoadSegment();
            seg.phdrOffset = o;
            seg.flags = buf.getInt(o + 4);
            seg.fileOffset = buf.getLong(o + 8);
            seg.vaddr = buf.getLong(o + 16);
            seg.fileSize = buf.getLong(o + 32);
            seg.memSize = buf.getLong(o + 40);
            if (seg.fileOffset < 0 || seg.fileSize < 0 || seg.memSize < 0
                    || seg.fileOffset + seg.fileSize < 0 || seg.fileOffset + seg.fileSize > data.length) {
                throw new Exception("bad LOAD range");
            }
            map.loads.add(seg);
        }
        if (map.loads.isEmpty()) throw new Exception("no LOAD segments");
        return map;
    }

    private static List<Section> parseSections(byte[] data) {
        List<Section> sections = new ArrayList<>();
        try {
            ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
            long shoff = buf.getLong(0x28);
            int shentsize = buf.getShort(0x3A) & 0xFFFF;
            int shnum = buf.getShort(0x3C) & 0xFFFF;
            if (shoff <= 0 || shoff >= data.length || shentsize < 64 || shnum <= 0 || shnum > 4096) return sections;
            for (int i = 0; i < shnum; i++) {
                long o = shoff + (long) i * shentsize;
                if (o < 0 || o + 64 > data.length) break;
                Section s = new Section();
                s.type = buf.getInt((int) o + 4);
                s.flags = buf.getLong((int) o + 8);
                s.addr = buf.getLong((int) o + 16);
                s.offset = buf.getLong((int) o + 24);
                s.size = buf.getLong((int) o + 32);
                if (s.offset < 0 || s.size < 0 || s.offset + s.size < 0) continue;
                sections.add(s);
            }
        }
        catch (Exception ignored) {}
        return sections;
    }

    /**
     * Repairs the v1 patcher's corruption: it extended the last PT_LOAD over
     * .comment/.symtab/.strtab so a NOBITS section (.bss) became file-backed.
     * Recomputes that LOAD's sizes from the section table. Returns true if a
     * PHDR was rewritten (the caller must re-parse the map).
     */
    private static boolean repairLoadsCoveringBss(byte[] data, ElfMap map) {
        List<Section> sections = parseSections(data);
        if (sections.isEmpty()) return false;
        ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        boolean repaired = false;
        for (LoadSegment seg : map.loads) {
            long segVEnd = seg.vaddr + seg.memSize;
            boolean coversNobits = false;
            for (Section s : sections) {
                if ((s.flags & SHF_ALLOC) == 0 || s.type != SHT_NOBITS) continue;
                if (s.addr < seg.vaddr || s.addr >= segVEnd) continue;
                if (s.offset >= seg.fileOffset && s.offset < seg.fileOffset + seg.fileSize) {
                    coversNobits = true;
                    break;
                }
            }
            if (!coversNobits) continue;
            long fileEnd = 0;
            long memEnd = 0;
            for (Section s : sections) {
                if ((s.flags & SHF_ALLOC) == 0) continue;
                if (s.addr < seg.vaddr || s.addr >= segVEnd) continue;
                if (s.type != SHT_NOBITS) fileEnd = Math.max(fileEnd, s.offset + s.size);
                memEnd = Math.max(memEnd, s.addr + s.size);
            }
            long newFileSize = fileEnd - seg.fileOffset;
            long newMemSize = memEnd - seg.vaddr;
            if (fileEnd <= 0 || memEnd <= 0 || newFileSize <= 0 || newMemSize < newFileSize) continue;
            buf.putLong(seg.phdrOffset + 32, newFileSize);
            buf.putLong(seg.phdrOffset + 40, newMemSize);
            android.util.Log.w(TAG, "Repairing LOAD at vaddr 0x" + Long.toHexString(seg.vaddr)
                + ": filesz 0x" + Long.toHexString(seg.fileSize) + " -> 0x" + Long.toHexString(newFileSize)
                + ", memsz 0x" + Long.toHexString(seg.memSize) + " -> 0x" + Long.toHexString(newMemSize));
            seg.fileSize = newFileSize;
            seg.memSize = newMemSize;
            repaired = true;
        }
        return repaired;
    }

    private static Long offsetToVaddr(ElfMap map, long offset) {
        for (LoadSegment seg : map.loads) {
            if (offset >= seg.fileOffset && offset < seg.fileOffset + seg.fileSize) {
                return seg.vaddr + (offset - seg.fileOffset);
            }
        }
        return null;
    }

    private static Long vaddrToOffset(ElfMap map, long vaddr) {
        for (LoadSegment seg : map.loads) {
            if (vaddr >= seg.vaddr && vaddr < seg.vaddr + seg.fileSize) {
                return seg.fileOffset + (vaddr - seg.vaddr);
            }
        }
        return null;
    }

    /** Finds RIP-relative LEA instructions (REX + 0x8D + modrm(r/m=101)) resolving to targetOffset. */
    private static List<LeaRef> findLeaRefs(byte[] data, ElfMap map, long targetOffset) {
        List<LeaRef> refs = new ArrayList<>();
        for (int i = 0; i + 7 <= data.length; i++) {
            int rex = data[i] & 0xFF;
            if (rex < 0x40 || rex > 0x4F || (data[i + 1] & 0xFF) != 0x8D) continue;
            if (((data[i + 2] & 0xFF) & 0xC7) != 0x05) continue;
            int disp = ByteBuffer.wrap(data, i + 3, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            Long insnVaddr = offsetToVaddr(map, i);
            if (insnVaddr == null) continue;
            Long resolved = vaddrToOffset(map, insnVaddr + 7L + disp);
            if (resolved != null && resolved == targetOffset) {
                LeaRef ref = new LeaRef();
                ref.insnOffset = i;
                ref.targetOffset = targetOffset;
                refs.add(ref);
            }
        }
        return refs;
    }

    /** True when [off, off+len) is backed by the identity-mapped first LOAD. */
    private static boolean isMappedByIdentityLoad(ElfMap map, long off, int len) {
        for (LoadSegment seg : map.loads) {
            if (seg.fileOffset != 0 || seg.vaddr != 0) continue;
            if (off >= 0 && off + len <= seg.fileSize) return true;
        }
        return false;
    }

    /**
     * Finds the identity-mapped LOAD (offset == vaddr == 0) that can be
     * extended to newFileSize without overlapping any other segment's
     * memory range. Appended bytes then live at VA == file offset, within
     * the gap between the RX and RW segments, never over the BSS.
     */
    private static LoadSegment findSafeIdentityLoad(ElfMap map, long newFileSize) {
        for (LoadSegment seg : map.loads) {
            if (seg.fileOffset != 0 || seg.vaddr != 0) continue;
            if ((seg.flags & PF_R) == 0) continue;
            long end = Math.max(seg.vaddr + seg.memSize, newFileSize);
            boolean conflict = false;
            for (LoadSegment other : map.loads) {
                if (other == seg) continue;
                long otherStart = other.vaddr;
                long otherEnd = other.vaddr + other.memSize;
                if (seg.vaddr < otherEnd && end > otherStart) {
                    conflict = true;
                    break;
                }
            }
            if (!conflict) return seg;
        }
        return null;
    }

    /**
     * Wine 11 compatibility patch for the x86_64 unix ntdll.
     *
     * <p>Wine 11 probes the host and assumes a 47-bit address space; box64's
     * Android guest is limited to 39 bits, so the first-thread data ends up
     * at 0x7fffffff0000 and mmap fails (virtual_alloc_first_thread_data
     * assertion). Its memory-area code also asserts 64KiB granularity, but
     * box64 maps at 4KiB granularity, aborting in set_mem_area_state.
     *
     * <p>This rewrites the three address-space limit constants (0x7fffffff0000
     * -> 0x7fffff0000, 64K-aligned and inside the guest's 39-bit space) and
     * NOPs the two granularity sanity branches in set_mem_area_state. The
     * memory-area bookkeeping itself works on page-aligned ranges; only the
     * Windows-ABI granularity checks are relaxed. Idempotent: after patching,
     * neither the old limit nor the assert branches remain.
     */
    private static boolean patchWine11Ntdll(File target) {
        if (target == null || !target.isFile()) return false;
        try {
            byte[] data = readAll(target);
            boolean changed = false;
            byte[] oldLimit = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                .putLong(WINE11_ADDRESS_LIMIT_OLD).array();
            byte[] newLimit = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                .putLong(WINE11_ADDRESS_LIMIT_NEW).array();
            List<Integer> limitHits = indexOfAll(data, oldLimit);
            for (int off : limitHits) System.arraycopy(newLimit, 0, data, off, newLimit.length);
            if (!limitHits.isEmpty()) changed = true;

            // set_mem_area_state starts with:
            //   testw %di,%di ; jne assert(addr)
            //   testw %si,%si ; jne assert(size)
            // NOP both conditional jumps (64-bit GCC output, same for
            // Kron4ek/TKG Wine 11). The surrounding code stays untouched.
            int relaxed = 0;
            for (int i = 0; i + 17 < data.length; i++) {
                if (data[i] == 0x66 && data[i + 1] == (byte) 0x85 && data[i + 2] == (byte) 0xff
                        && data[i + 3] == 0x0f && data[i + 4] == (byte) 0x85
                        && data[i + 9] == 0x66 && data[i + 10] == (byte) 0x85 && data[i + 11] == (byte) 0xf6
                        && data[i + 12] == 0x0f && data[i + 13] == (byte) 0x85) {
                    for (int k = 0; k < 6; k++) {
                        data[i + 3 + k] = (byte) 0x90;
                        data[i + 12 + k] = (byte) 0x90;
                    }
                    relaxed++;
                }
            }
            if (relaxed > 0) changed = true;
            if (!changed) return false;

            int mode = 0644;
            try {
                mode = Os.stat(target.getAbsolutePath()).st_mode & 0777;
            }
            catch (Exception ignored) {}
            File tmp = new File(target.getPath() + TMP_SUFFIX);
            try (OutputStream out = new FileOutputStream(tmp)) {
                out.write(data);
            }
            FileUtils.chmod(tmp, mode);
            if (!tmp.renameTo(target)) {
                FileUtils.delete(tmp);
                return false;
            }
            android.util.Log.i(TAG, "Wine 11 ntdll compatibility patch " + target.getName()
                + ": limits=" + limitHits.size() + " assertBranches=" + relaxed);
            return true;
        }
        catch (Exception e) {
            return false;
        }
    }

    /**
     * Wine 11.22's wineserver randomizes every 64-bit main image inside
     * [0x7ff600000000, 0x7ff800000000). Box64's guest address space ends at
     * 0x7fffff0000, so each child process (services, winedevice, explorer)
     * faults on execute at its image base. Move the range just below the
     * limit and shrink it to 2GiB, which also avoids the ntdll high_range
     * base. The exact 20-byte sequence is unique to 11.22+.
     */
    private static boolean patchWine1122ExeBase(File target) {
        if (target == null || !target.isFile()) return false;
        try {
            byte[] original = readAll(target);
            byte[] oldSeq = exeBaseSequence(WINE1122_EXE_BASE_OLD_RANGE, WINE1122_EXE_BASE_OLD_START);
            byte[] newSeq = exeBaseSequence(WINE1122_EXE_BASE_NEW_RANGE, WINE1122_EXE_BASE_NEW_START);
            List<Integer> hits = indexOfAll(original, oldSeq);
            if (hits.size() != 1) return false;
            byte[] patched = original.clone();
            System.arraycopy(newSeq, 0, patched, hits.get(0), newSeq.length);
            writeAtomic(target, patched);
            if (indexOfAll(readAll(target), newSeq).size() == 1) {
                android.util.Log.i(TAG, "Patched " + target.getName()
                    + " Wine 11.22 exe base range to 0x7f00000000");
                return true;
            }
            writeAtomic(target, original);
            android.util.Log.e(TAG, "Post-write verification failed for " + target.getName()
                + ", restored original");
            return false;
        }
        catch (Exception e) {
            return false;
        }
    }

    private static byte[] exeBaseSequence(long range, long start) {
        return ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
            .put((byte) 0x49).put((byte) 0xb9).putLong(range)
            .put((byte) 0x49).put((byte) 0xba).putLong(start)
            .array();
    }

    private static void writeAtomic(File target, byte[] data) throws IOException {
        int mode = 0644;
        try {
            mode = Os.stat(target.getAbsolutePath()).st_mode & 0777;
        }
        catch (Exception ignored) {}
        File tmp = new File(target.getPath() + TMP_SUFFIX);
        try (OutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
        }
        FileUtils.chmod(tmp, mode);
        if (!tmp.renameTo(target)) {
            FileUtils.delete(tmp);
            throw new IOException("rename failed");
        }
    }

    private static boolean patchOne(File target, byte[] original, byte[] replacement) {        if (target == null || !target.isFile() || replacement.length == 0) return false;
        try {
            byte[] data = readAll(target);
            List<Integer> originalHits = indexOfAll(data, original);
            if (originalHits.isEmpty()) return false; // not a patchable (Android-unaware) build
            ElfMap map = parseElf(data);

            List<Integer> replacementHits = indexOfAll(data, replacement);
            // Collect refs pointing at the original literal or at a previous replacement copy.
            List<LeaRef> refs = new ArrayList<>();
            for (int off : originalHits) refs.addAll(findLeaRefs(data, map, off));
            for (int off : replacementHits) refs.addAll(findLeaRefs(data, map, off));
            if (refs.isEmpty()) return false;

            // Already converged: every known ref aims at a replacement copy and
            // that copy is mapped by the identity LOAD (the safe v2 location).
            int currentRefs = 0;
            for (LeaRef ref : refs) {
                for (int off : replacementHits) {
                    if (ref.targetOffset == off) {
                        currentRefs++;
                        break;
                    }
                }
            }
            boolean safeReplacement = false;
            for (int off : replacementHits) {
                if (isMappedByIdentityLoad(map, off, replacement.length)) {
                    safeReplacement = true;
                    break;
                }
            }
            if (currentRefs == refs.size() && safeReplacement) return false;

            // Undo a v1 patch that mapped file data over the BSS before choosing
            // where the new copy lives. Refs were collected against the old map
            // above so they can be retargeted to the new safe copy.
            if (repairLoadsCoveringBss(data, map)) {
                map = parseElf(data);
                replacementHits = indexOfAll(data, replacement);
            }

            int stringOffset;
            byte[] grown;
            ElfMap grownMap;
            int existingSafe = -1;
            for (int off : replacementHits) {
                if (isMappedByIdentityLoad(map, off, replacement.length)) {
                    existingSafe = off;
                    break;
                }
            }

            if (existingSafe != -1) {
                stringOffset = existingSafe;
                grown = data;
                grownMap = map;
            }
            else {
                long newFileSize = (long) data.length + replacement.length;
                if (newFileSize > MAX_BINARY_SIZE) return false;
                LoadSegment safe = findSafeIdentityLoad(map, newFileSize);
                if (safe == null) {
                    android.util.Log.e(TAG, "No safe identity LOAD to map the server-dir string in "
                        + target.getName() + "; leaving it unpatched");
                    return false;
                }
                grown = new byte[(int) newFileSize];
                System.arraycopy(data, 0, grown, 0, data.length);
                System.arraycopy(replacement, 0, grown, data.length, replacement.length);
                ByteBuffer buf = ByteBuffer.wrap(grown).order(ByteOrder.LITTLE_ENDIAN);
                // Identity LOAD: offset == vaddr == 0, so both sizes are the
                // new file length. This keeps the appended bytes in the gap
                // between the RX and RW segments (never over the BSS).
                buf.putLong(safe.phdrOffset + 32, newFileSize - safe.fileOffset);
                buf.putLong(safe.phdrOffset + 40, newFileSize - safe.vaddr);
                stringOffset = data.length;
                grownMap = parseElf(grown);
            }

            Long stringVaddr = offsetToVaddr(grownMap, stringOffset);
            if (stringVaddr == null) return false;
            ByteBuffer buf = ByteBuffer.wrap(grown).order(ByteOrder.LITTLE_ENDIAN);
            for (LeaRef ref : refs) {
                Long insnVaddr = offsetToVaddr(grownMap, ref.insnOffset);
                if (insnVaddr == null) return false;
                long disp = stringVaddr - (insnVaddr + 7L);
                if (disp > Integer.MAX_VALUE || disp < Integer.MIN_VALUE) return false;
                buf.putInt(ref.insnOffset + 3, (int) disp);
            }

            int mode = 0644;
            try {
                mode = Os.stat(target.getAbsolutePath()).st_mode & 0777;
            }
            catch (Exception ignored) {}
            File backup = new File(target.getPath() + BACKUP_SUFFIX);
            if (!backup.isFile()) {
                try (OutputStream out = new FileOutputStream(backup)) {
                    out.write(readAll(target));
                }
                FileUtils.chmod(backup, mode);
            }
            File tmp = new File(target.getPath() + TMP_SUFFIX);
            try (OutputStream out = new FileOutputStream(tmp)) {
                out.write(grown);
            }
            FileUtils.chmod(tmp, mode);
            if (!tmp.renameTo(target)) {
                FileUtils.delete(tmp);
                return false;
            }
            if (!verifyPatched(target, replacement)) {
                android.util.Log.e(TAG, "Post-write verification failed for " + target.getName()
                    + ", restoring backup");
                restoreBackup(target);
                return false;
            }
            android.util.Log.i(TAG, "Patched " + target.getName() + " (" + grown.length
                + " bytes, " + refs.size() + " ref(s) retargeted)");
            return true;
        }
        catch (Exception e) {
            return false;
        }
    }

    /** Re-reads a patched file and confirms the replacement is live and safely mapped. */
    private static boolean verifyPatched(File target, byte[] replacement) {
        try {
            byte[] data = readAll(target);
            ElfMap map = parseElf(data);
            for (int off : indexOfAll(data, replacement)) {
                if (isMappedByIdentityLoad(map, off, replacement.length)
                        && !findLeaRefs(data, map, off).isEmpty()) return true;
            }
            return false;
        }
        catch (Exception e) {
            return false;
        }
    }
}
