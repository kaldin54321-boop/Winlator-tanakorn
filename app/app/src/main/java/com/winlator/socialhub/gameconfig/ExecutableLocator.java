package com.winlator.socialhub.gameconfig;

import android.content.Context;
import android.os.Environment;

import com.winlator.container.Container;
import com.winlator.container.ContainerManager;
import com.winlator.container.Drive;
import com.winlator.container.Shortcut;
import com.winlator.core.AppUtils;
import com.winlator.core.FileUtils;
import com.winlator.core.StringUtils;
import com.winlator.core.WineUtils;
import com.winlator.win32.MSLink;
import com.winlator.xenvironment.RootFS;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class ExecutableLocator {
    private ExecutableLocator() {}

    public static final class SearchResult {
        public final ContainerManager containerManager;
        public final ArrayList<Shortcut> shortcuts;
        public final ArrayList<File> executables;

        private SearchResult(ContainerManager containerManager, ArrayList<Shortcut> shortcuts, ArrayList<File> executables) {
            this.containerManager = containerManager;
            this.shortcuts = shortcuts;
            this.executables = executables;
        }
    }

    public static File getExecutableFile(Shortcut shortcut) {
        if (shortcut == null || shortcut.path == null || shortcut.path.isEmpty() || shortcut.path.contains("://")) return null;
        String path = shortcut.path;
        File file;
        if (path.startsWith("/")) file = new File(path);
        else file = new File(WineUtils.dosToUnixPath(path, shortcut.container));
        return file.isFile() ? file : null;
    }

    public static SearchResult search(Context context, String executableName) throws Exception {
        ContainerManager manager = new ContainerManager(context);
        ArrayList<Shortcut> shortcuts = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        for (Container container : manager.getContainers()) {
            File desktop = new File(container.getUserDir(), "Desktop");
            findShortcutMatches(manager, container, desktop, executableName, shortcuts, visited);
        }
        if (!shortcuts.isEmpty()) return new SearchResult(manager, shortcuts, new ArrayList<>());

        ArrayList<File> roots = new ArrayList<>();
        roots.add(RootFS.find(context).getRootDir());
        roots.add(new File(AppUtils.INTERNAL_STORAGE));
        File external = Environment.getExternalStorageDirectory();
        if (external != null) roots.add(external);
        for (Container container : manager.getContainers()) {
            for (Drive drive : container.drivesIterator()) roots.add(new File(drive.path));
        }
        roots = normalizeRoots(roots);

        Map<String, File> matches = new LinkedHashMap<>();
        Set<String> scanned = new HashSet<>();
        for (File root : roots) scanForExecutable(root, executableName, matches, scanned);
        return new SearchResult(manager, shortcuts, new ArrayList<>(matches.values()));
    }

    private static void findShortcutMatches(ContainerManager manager, Container container, File dir, String executableName,
                                            List<Shortcut> matches, Set<String> visited) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Search cancelled");
        if (!dir.isDirectory() || FileUtils.isSymlink(dir)) return;
        String canonical = dir.getCanonicalPath();
        if (!visited.add(canonical)) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Search cancelled");
            if (file.isDirectory()) {
                findShortcutMatches(manager, container, file, executableName, matches, visited);
                continue;
            }
            String lower = file.getName().toLowerCase(Locale.ENGLISH);
            if (lower.endsWith(".desktop")) {
                Shortcut shortcut = new Shortcut(container, file);
                if (executableName.equalsIgnoreCase(FileUtils.getName(shortcut.path)) && getExecutableFile(shortcut) != null) {
                    matches.add(shortcut);
                }
            }
            else if (lower.endsWith(".lnk")) {
                if (!executableName.equalsIgnoreCase(linkTargetName(file)) || !linkTargetExists(container, file)) continue;
                File desktop = new File(file.getParentFile(), FileUtils.getBasename(file.getName()) + ".desktop");
                if (!desktop.isFile()) desktop = manager.createDesktopFileFromLink(file);
                if (desktop != null && desktop.isFile()) {
                    Shortcut shortcut = new Shortcut(container, desktop);
                    if (getExecutableFile(shortcut) != null) matches.add(shortcut);
                }
            }
        }
    }

    private static String linkTargetName(File linkFile) {
        try {
            MSLink.LinkInfo info = MSLink.extractLinkInfo(linkFile);
            return info != null && info.targetPath != null ? FileUtils.getName(info.targetPath) : "";
        }
        catch (Exception e) {
            return "";
        }
    }

    private static boolean linkTargetExists(Container container, File linkFile) {
        try {
            MSLink.LinkInfo info = MSLink.extractLinkInfo(linkFile);
            if (info == null || info.targetPath == null) return false;
            return new File(WineUtils.dosToUnixPath(info.targetPath, container)).isFile();
        }
        catch (Exception e) {
            return false;
        }
    }

    private static ArrayList<File> normalizeRoots(List<File> input) {
        Map<String, File> unique = new LinkedHashMap<>();
        for (File root : input) {
            try {
                if (!root.isDirectory() || !root.canRead()) continue;
                File canonical = root.getCanonicalFile();
                unique.put(canonical.getPath(), canonical);
            }
            catch (Exception ignored) {}
        }
        ArrayList<File> roots = new ArrayList<>(unique.values());
        roots.sort(Comparator.comparingInt(a -> a.getPath().length()));
        ArrayList<File> result = new ArrayList<>();
        for (File root : roots) {
            boolean covered = false;
            for (File parent : result) {
                if (isUnder(root, parent)) {
                    covered = true;
                    break;
                }
            }
            if (!covered) result.add(root);
        }
        return result;
    }

    private static void scanForExecutable(File file, String executableName, Map<String, File> matches,
                                          Set<String> visited) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Search cancelled");
        if (!file.exists() || !file.canRead() || FileUtils.isSymlink(file)) return;
        if (file.isFile()) {
            if (file.getName().equalsIgnoreCase(executableName)) matches.putIfAbsent(file.getCanonicalPath(), file.getCanonicalFile());
            return;
        }
        String canonical = file.getCanonicalPath();
        if (!visited.add(canonical)) return;
        File[] children = file.listFiles();
        if (children == null) return;
        for (File child : children) {
            scanForExecutable(child, executableName, matches, visited);
            if (matches.size() >= 100) return;
        }
    }

    public static ArrayList<Container> findContainers(SearchResult result, File executable) {
        ArrayList<Container> matches = new ArrayList<>();
        File rootfs = RootFS.find(result.containerManager.getContext()).getRootDir();
        for (Container container : result.containerManager.getContainers()) {
            if (isUnder(executable, new File(container.getRootDir(), ".wine/drive_c"))) {
                matches.add(container);
                continue;
            }
            for (Drive drive : container.drivesIterator()) {
                if (isUnder(executable, new File(drive.path))) {
                    matches.add(container);
                    break;
                }
            }
        }
        if (matches.isEmpty() && isUnder(executable, rootfs)) matches.addAll(result.containerManager.getContainers());
        if (matches.isEmpty()) matches.addAll(result.containerManager.getContainers());
        return matches;
    }

    public static Shortcut createShortcut(Container container, File executable, String gameName) throws Exception {
        executable = executable.getCanonicalFile();
        String dosPath = toReachableDosPath(container, executable);
        if (dosPath.isEmpty()) throw new IOException("The game EXE is not reachable from the selected container");
        File resolved = new File(WineUtils.dosToUnixPath(dosPath, container));
        if (!resolved.getCanonicalFile().equals(executable)) throw new IOException("Unable to verify the game path");

        String name = StringUtils.clearReservedChars(gameName != null ? gameName.trim() : "");
        if (name.isEmpty()) name = FileUtils.getBasename(executable.getName());
        File desktopDir = new File(container.getUserDir(), "Desktop");
        if (!desktopDir.isDirectory() && !desktopDir.mkdirs()) throw new IOException("Unable to create the shortcut directory");
        File desktop = new File(desktopDir, name + ".desktop");
        int index = 1;
        while (desktop.exists()) desktop = new File(desktopDir, name + " (" + index++ + ").desktop");
        String content = "[Desktop Entry]\n" +
            "Name=" + name + "\n" +
            "Exec=env WINEPREFIX=\"/home/winuser/.wine\" wine \"" + StringUtils.escapeDOSPath(dosPath) + "\"\n" +
            "Type=Application\n" +
            "StartupNotify=true\n" +
            "Icon=\n";
        if (!FileUtils.writeString(desktop, content)) throw new IOException("Unable to create the game shortcut");
        return new Shortcut(container, desktop);
    }

    private static String toReachableDosPath(Container container, File executable) throws IOException {
        String dosPath = toMappedDosPath(container, executable);
        if (!dosPath.isEmpty()) return dosPath;

        File rootfs = new File(container.getRootDir(), "../..").getCanonicalFile();
        if (isUnder(executable, rootfs)) {
            String relative = rootfs.toPath().relativize(executable.toPath()).toString();
            return "Z:\\" + relative.replace('/', '\\');
        }

        String mapping = null;
        File external = Environment.getExternalStorageDirectory();
        if (external != null && isUnder(executable, external)) mapping = external.getCanonicalPath();
        if (mapping == null && isUnder(executable, new File(AppUtils.INTERNAL_STORAGE))) mapping = AppUtils.INTERNAL_STORAGE;
        if (mapping == null) mapping = executable.getParentFile().getCanonicalPath();
        Set<String> used = new HashSet<>();
        used.add("C");
        used.add("Z");
        for (Drive drive : container.drivesIterator()) used.add(drive.letter.toUpperCase(Locale.ENGLISH));
        String letter = null;
        for (char c = 'D'; c <= 'Y'; c++) {
            if (!used.contains(String.valueOf(c))) {
                letter = String.valueOf(c);
                break;
            }
        }
        if (letter == null) throw new IOException("No free drive letter can reach the game EXE");
        container.setDrives(container.getDrives() + letter + ":" + mapping);
        container.saveData();
        return toMappedDosPath(container, executable);
    }

    private static String toMappedDosPath(Container container, File executable) {
        String letter = null;
        File bestRoot = null;
        int bestLength = -1;
        File driveC = new File(container.getRootDir(), ".wine/drive_c");
        if (isUnder(executable, driveC)) {
            try {
                letter = "C";
                bestRoot = driveC;
                bestLength = driveC.getCanonicalPath().length();
            }
            catch (Exception ignored) {}
        }
        for (Drive drive : container.drivesIterator()) {
            File root = new File(drive.path);
            if (!isUnder(executable, root)) continue;
            try {
                int length = root.getCanonicalPath().length();
                if (length > bestLength) {
                    letter = drive.letter.toUpperCase(Locale.ENGLISH);
                    bestRoot = root;
                    bestLength = length;
                }
            }
            catch (Exception ignored) {}
        }
        if (letter == null || bestRoot == null) return "";
        try {
            String relative = bestRoot.getCanonicalFile().toPath().relativize(executable.getCanonicalFile().toPath()).toString();
            return letter + ":\\" + relative.replace('/', '\\');
        }
        catch (Exception e) {
            return "";
        }
    }

    private static boolean isUnder(File file, File parent) {
        try {
            String filePath = file.getCanonicalPath();
            String parentPath = parent.getCanonicalPath();
            return filePath.equals(parentPath) || filePath.startsWith(parentPath + File.separator);
        }
        catch (Exception e) {
            return false;
        }
    }

}
