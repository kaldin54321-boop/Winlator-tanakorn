package com.winlator.container;

import android.content.Context;
import android.os.Handler;

import com.winlator.R;
import com.winlator.core.Callback;
import com.winlator.core.FileUtils;
import com.winlator.core.StringUtils;
import com.winlator.core.TarCompressorUtils;
import com.winlator.core.WineInfo;
import com.winlator.core.WineUtils;
import com.winlator.win32.MSLink;
import com.winlator.xenvironment.RootFS;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.Executors;

public class ContainerManager {
    private final ArrayList<Container> containers = new ArrayList<>();
    private int maxContainerId = 0;
    private final File homeDir;
    private final Context context;

    public ContainerManager(Context context) {
        this.context = context;
        File rootDir = RootFS.find(context).getRootDir();
        homeDir = new File(rootDir, "home");
        loadContainers();
    }

    public Context getContext() {
        return context;
    }

    public ArrayList<Container> getContainers() {
        return containers;
    }

    private void loadContainers() {
        containers.clear();
        maxContainerId = 0;

        try {
            File[] files = homeDir.listFiles();
            if (files != null) {
                for (File file : files) {
                    if (file.isDirectory()) {
                        if (file.getName().startsWith(RootFS.USER+"-")) {
                            Container container = new Container(Integer.parseInt(file.getName().replace(RootFS.USER+"-", "")));
                            container.setRootDir(new File(homeDir, RootFS.USER+"-"+container.id));
                            JSONObject data = new JSONObject(FileUtils.readString(container.getConfigFile()));
                            container.loadData(data);
                            containers.add(container);
                            maxContainerId = Math.max(maxContainerId, container.id);
                        }
                    }
                }
            }
        }
        catch (JSONException e) {}
    }

    public void activateContainer(Container container) {
        container.setRootDir(new File(homeDir, RootFS.USER+"-"+container.id));
        File file = new File(homeDir, RootFS.USER);
        file.delete();
        FileUtils.symlink(RootFS.USER+"-"+container.id, file.getPath());
    }

    public void createContainerAsync(final JSONObject data, Callback<Container> callback) {
        final Handler handler = new Handler();
        Executors.newSingleThreadExecutor().execute(() -> {
            final Container container = createContainer(data);
            handler.post(() -> callback.call(container));
        });
    }

    public void duplicateContainerAsync(Container container, Runnable callback) {
        final Handler handler = new Handler();
        Executors.newSingleThreadExecutor().execute(() -> {
            duplicateContainer(container);
            handler.post(callback);
        });
    }

    public void removeContainerAsync(Container container, Runnable callback) {
        final Handler handler = new Handler();
        Executors.newSingleThreadExecutor().execute(() -> {
            removeContainer(container);
            handler.post(callback);
        });
    }

    private Container createContainer(JSONObject data) {
        try {
            int id = maxContainerId + 1;
            data.put("id", id);

            File containerDir = new File(homeDir, RootFS.USER+"-"+id);
            if (!containerDir.mkdirs()) return null;

            Container container = new Container(id);
            container.setRootDir(containerDir);
            container.loadData(data);

            boolean isMainWineVersion = !data.has("wineVersion") || WineInfo.isMainWineVersion(data.getString("wineVersion"));
            if (!isMainWineVersion) container.setWineVersion(data.getString("wineVersion"));

            if (!extractContainerPatternFile(container.getWineVersion(), containerDir)) {
                FileUtils.delete(containerDir);
                return null;
            }

            container.saveData();
            maxContainerId++;
            containers.add(container);
            return container;
        }
        catch (JSONException e) {}
        return null;
    }

    private void duplicateContainer(Container srcContainer) {
        int id = maxContainerId + 1;

        File dstDir = new File(homeDir, RootFS.USER+"-"+id);
        if (!dstDir.mkdirs()) return;

        if (!FileUtils.copy(srcContainer.getRootDir(), dstDir, (file) -> FileUtils.chmod(file, 0771))) {
            FileUtils.delete(dstDir);
            return;
        }

        Container dstContainer = new Container(id);
        dstContainer.setRootDir(dstDir);
        dstContainer.setName(srcContainer.getName()+" ("+context.getString(R.string.copy)+")");
        dstContainer.setScreenSize(srcContainer.getScreenSize());
        dstContainer.setEnvVars(srcContainer.getEnvVars());
        dstContainer.setCPUList(srcContainer.getRawCPUList());
        dstContainer.setCPUListWoW64(srcContainer.getRawCPUListWoW64());
        dstContainer.setCpuPerformanceMode(srcContainer.getCpuPerformanceMode());
        dstContainer.setGraphicsDriver(srcContainer.getGraphicsDriver());
        dstContainer.setGraphicsDriverConfig(srcContainer.getGraphicsDriverConfig());
        dstContainer.setDXWrapper(srcContainer.getDXWrapper());
        dstContainer.setDXWrapperConfig(srcContainer.getDXWrapperConfig());
        dstContainer.setAudioDriver(srcContainer.getAudioDriver());
        dstContainer.setAudioDriverConfig(srcContainer.getAudioDriverConfig());
        dstContainer.setWinComponents(srcContainer.getWinComponents());
        dstContainer.setDrives(srcContainer.getDrives());
        dstContainer.setHUDMode(srcContainer.getHUDMode());
        dstContainer.setShowHUD(srcContainer.isShowHUD());
        dstContainer.setShowQuickHUD(srcContainer.isShowQuickHUD());
        dstContainer.setHUDConfig(new HUDConfig(srcContainer.getHUDConfig()));
        dstContainer.setFullscreenStretched(srcContainer.isFullscreenStretched());
        dstContainer.setStartupSelection(srcContainer.getStartupSelection());
        dstContainer.setBox64Preset(srcContainer.getBox64Preset());
        dstContainer.setBox64Version(srcContainer.getBox64Version());
        dstContainer.setRcfileId(srcContainer.getRCFileId());
        dstContainer.setDesktopTheme(srcContainer.getDesktopTheme());
        dstContainer.setLCAll(srcContainer.getLCAll());
        dstContainer.setTimezone(srcContainer.getTimezone());
        dstContainer.saveData();

        maxContainerId++;
        containers.add(dstContainer);
    }

    private void removeContainer(Container container) {
        if (FileUtils.delete(container.getRootDir())) containers.remove(container);
    }

    public ArrayList<Shortcut> loadShortcuts(Shortcut selectedFolder) {
        ArrayList<Shortcut> shortcuts = new ArrayList<>();

        if (selectedFolder != null) {
            loadShortcutsFrom(shortcuts, selectedFolder.container, selectedFolder.file);
        }
        else {
            for (Container container : containers) {
                loadShortcutsFrom(shortcuts, container, new File(container.getUserDir(), "Desktop"));
            }
        }

        shortcuts.sort((a, b) -> {
            int value = Boolean.compare(b.file.isDirectory(), a.file.isDirectory());
            if (value == 0) value = a.name.compareTo(b.name);
            return value;
        });
        return shortcuts;
    }

    private void loadShortcutsFrom(ArrayList<Shortcut> shortcuts, Container container, File dir) {
        File[] files = dir.listFiles();
        if (files == null) return;

        for (File file : files) {
            if (file.getName().endsWith(".desktop") || file.isDirectory()) {
                shortcuts.add(new Shortcut(container, file));
            }
            else if (file.isFile() && file.getName().toLowerCase(Locale.ENGLISH).endsWith(".lnk")) {
                File desktopFile = createDesktopFileFromLink(file);
                if (desktopFile != null) shortcuts.add(new Shortcut(container, desktopFile));
            }
        }
    }

    public File createDesktopFileFromLink(File linkFile) {
        String shortcutName = FileUtils.getBasename(linkFile.getName());
        File desktopFile = new File(linkFile.getParentFile(), shortcutName+".desktop");
        if (desktopFile.exists()) return null;

        MSLink.LinkInfo linkInfo;
        try {
            linkInfo = MSLink.extractLinkInfo(linkFile);
        }
        catch (Exception e) {
            return null;
        }

        if (linkInfo == null || linkInfo.isDirectory || linkInfo.targetPath == null) return null;

        String targetPath = linkInfo.targetPath.trim();
        if (targetPath.length() < 2 || targetPath.charAt(1) != ':') return null;

        StringBuilder content = new StringBuilder();
        content.append("[Desktop Entry]\n");
        content.append("Name=").append(shortcutName).append("\n");
        content.append("Exec=wine \"").append(StringUtils.escapeDOSPath(targetPath)).append("\"\n");
        content.append("Type=Application\n");
        content.append("StartupNotify=true\n");
        content.append("Icon=\n");

        if (linkInfo.arguments != null && !linkInfo.arguments.trim().isEmpty()) {
            content.append("\n[Extra Data]\n");
            content.append("execArgs=").append(linkInfo.arguments.trim()).append("\n");
        }

        FileUtils.writeString(desktopFile, content.toString());
        return desktopFile.isFile() ? desktopFile : null;
    }

    public ArrayList<FileInfo> loadFiles(Container container, FileInfo parent) {
        ArrayList<FileInfo> fileInfos = new ArrayList<>();

        if (parent != null) {
            fileInfos = parent.list();
        }
        else {
            String rootPath = container.getRootDir().getPath();
            fileInfos.add(new FileInfo(container, "C:", rootPath+"/.wine/drive_c", FileInfo.Type.DRIVE));
            for (Drive drive : container.drivesIterator()) {
                fileInfos.add(new FileInfo(container, drive.letter+":", drive.path, FileInfo.Type.DRIVE));
            }

            File userDir = container.getUserDir();
            File documentsDir = new File(userDir, "Documents");
            File favoritesDir = new File(userDir, "Favorites");

            fileInfos.add(new FileInfo(container, documentsDir.getName(), documentsDir.getPath(), FileInfo.Type.DIRECTORY));
            fileInfos.add(new FileInfo(container, favoritesDir.getName(), favoritesDir.getPath(), FileInfo.Type.DIRECTORY));

            Collections.sort(fileInfos);
        }
        return fileInfos;
    }

    public int getNextContainerId() {
        return maxContainerId + 1;
    }

    public Container getContainerById(int id) {
        for (Container container : containers) if (container.id == id) return container;
        return null;
    }

    private boolean extractContainerPatternFile(String wineVersion, File containerDir) {
        RootFS rootFS = RootFS.find(context);
        if (WineInfo.isMainWineVersion(wineVersion)) {
            boolean result = TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context, "container_pattern.tzst", containerDir);
            if (result) {
                WineUtils.copyCommonDlls(context, new File(rootFS.getRootDir(), "opt/wine"), containerDir);
            }
            return result;
        }
        else {
            File installedWineDir = rootFS.getInstalledWineDir();
            WineInfo wineInfo = WineInfo.fromIdentifier(context, wineVersion);
            File file = new File(installedWineDir, "container-pattern-"+wineInfo.fullVersion()+".tzst");
            boolean result = TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, file, containerDir);
            // Patterns that already ship their own builtins (e.g. a .whp
            // package's matching container-pattern-*.tzst) are left untouched;
            // the stock-built pattern used for Kron4ek/TKG/Proton has no
            // kernel32.dll, which makes the first process exit with status 53.
            if (result && wineInfo.path != null) {
                if (!new File(containerDir, ".wine/drive_c/windows/system32/kernel32.dll").isFile()) {
                    WineUtils.copyCommonDlls(context, new File(wineInfo.path), containerDir);
                }
                // The pattern's winsxs v6 common controls belong to the main
                // Wine build; stock builds must use their own comctl32_v6.dll.
                WineUtils.ensureCustomWineComctl32V6(new File(wineInfo.path), containerDir);
            }
            return result;
        }
    }
}
