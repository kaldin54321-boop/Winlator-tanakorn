package com.winlator.container;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;

import com.winlator.core.FileUtils;
import com.winlator.core.ImageUtils;
import com.winlator.core.StringUtils;
import com.winlator.core.WineUtils;
import com.winlator.win32.MSIcon;
import com.winlator.win32.MSLink;
import com.winlator.win32.PEParser;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.Locale;
import java.util.UUID;

public class Shortcut {
    private static final int MAX_COVER_WIDTH = 720;
    private static final int MAX_COVER_HEIGHT = 1080;
    private static final LruCache<String, Bitmap> coverCache = new LruCache<String, Bitmap>(32 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap bitmap) {
            return bitmap.getByteCount();
        }
    };

    public final Container container;
    public final String name;
    public final String path;
    public final String linkWorkingDir;
    public final Bitmap icon;
    public final File file;
    public final File iconFile;
    public final String wmClass;
    private final JSONObject extraData = new JSONObject();

    public Shortcut(Container container, File file) {
        this.container = container;
        this.file = file;

        if (file.isDirectory()) {
            this.name = file.getName();
            this.path = null;
            this.linkWorkingDir = null;
            this.icon = null;
            this.iconFile = null;
            this.wmClass = "";
        }
        else {
            String execArgs = "";
            String iconValue = "";
            String wmClass = "";
            String section = "";

            for (String line : FileUtils.readLines(file, true)) {
                if (line.startsWith("#")) continue;
                if (line.startsWith("[")) {
                    section = line.substring(1, line.indexOf("]"));
                }
                else {
                    int index = line.indexOf("=");
                    if (index == -1) continue;
                    String key = line.substring(0, index);
                    String value = line.substring(index+1);

                    if (section.equals("Desktop Entry")) {
                        if (key.equals("Exec")) execArgs = value;
                        if (key.equals("Icon")) iconValue = value.trim();
                        if (key.equals("StartupWMClass")) wmClass = value;
                    }
                    else if (section.equals("Extra Data")) {
                        try {
                            extraData.put(key, value);
                        }
                        catch (JSONException e) {}
                    }
                }
            }

            String path;
            String linkWorkingDir = null;

            // A winemenubuilder-generated .desktop next to the .lnk has an
            // Exec line whose escaping mangles spaces and separators. The
            // .lnk itself is the authoritative target.
            File linkFile = new File(file.getParentFile(), FileUtils.getBasename(file.getName())+".lnk");
            String linkTarget = resolveLinkPath(linkFile);

            if (linkTarget != null) {
                path = normalizeExecPath(linkTarget);
                linkWorkingDir = resolveLinkWorkingDir(linkFile);
            }
            else {
                path = parseExecPath(execArgs);

                if (path.toLowerCase(Locale.ENGLISH).endsWith(".lnk")) {
                    File execLinkFile = new File(WineUtils.dosToUnixPath(path, container));
                    String targetPath = resolveLinkPath(execLinkFile);
                    if (targetPath != null) {
                        path = normalizeExecPath(targetPath);
                        linkWorkingDir = resolveLinkWorkingDir(execLinkFile);
                    }
                }
            }

            this.name = FileUtils.getBasename(file.getPath());
            this.path = path;
            this.linkWorkingDir = linkWorkingDir;
            this.wmClass = wmClass;

            File iconFile = findIconFile(iconValue);
            Bitmap icon = decodeIconFile(iconFile);

            if (icon == null) {
                iconFile = findIconFile(this.name);
                icon = decodeIconFile(iconFile);
            }

            if (icon == null) {
                Bitmap extractedIcon = extractIconFromPath(path);
                if (extractedIcon != null) {
                    icon = extractedIcon;
                    File savedIconFile = saveIcon(this.name, extractedIcon);
                    if (savedIconFile != null) iconFile = savedIconFile;
                }
            }

            this.icon = icon;
            this.iconFile = iconFile != null && iconFile.isFile() && isOwnedIconFile(iconFile) ? iconFile : null;
            Container.checkObsoleteOrMissingProperties(extraData);
        }
    }

    private static boolean isDOSPath(String path) {
        return path != null && path.length() >= 2 && Character.isLetter(path.charAt(0)) && path.charAt(1) == ':';
    }

    /**
     * Wine's winemenubuilder writes unquoted, doubly-escaped DOS paths in
     * Exec lines: a separator becomes four backslashes and a space becomes
     * two backslashes followed by a space. Collapse that to the single-level
     * escaping handled by splitExec()/unescapeDOSPath() so paths containing
     * spaces (e.g. "...\S.T.A.L.K.E.R. Clear Sky.lnk") survive tokenizing.
     */
    private static String normalizeWineExecEscapes(String exec) {
        StringBuilder out = new StringBuilder(exec.length());
        for (int i = 0; i < exec.length(); ) {
            char c = exec.charAt(i);
            if (c == '\\' && i + 3 < exec.length() &&
                exec.charAt(i+1) == '\\' && exec.charAt(i+2) == '\\' && exec.charAt(i+3) == '\\') {
                out.append("\\\\");
                i += 4;
            }
            else if (c == '\\' && i + 2 < exec.length() &&
                     exec.charAt(i+1) == '\\' && exec.charAt(i+2) == ' ') {
                out.append("\\ ");
                i += 3;
            }
            else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static ArrayList<String> splitExec(String exec) {
        exec = normalizeWineExecEscapes(exec);
        ArrayList<String> tokens = new ArrayList<>();
        StringBuilder token = new StringBuilder();
        boolean doubleQuoted = false;
        boolean singleQuoted = false;
        boolean escaped = false;

        for (int i = 0; i < exec.length(); i++) {
            char c = exec.charAt(i);
            if (escaped) {
                token.append(c);
                escaped = false;
                continue;
            }
            if (c == '\\' && !singleQuoted) {
                token.append(c);
                escaped = true;
                continue;
            }
            if (c == '"' && !singleQuoted) {
                doubleQuoted = !doubleQuoted;
                continue;
            }
            if (c == '\'' && !doubleQuoted) {
                singleQuoted = !singleQuoted;
                continue;
            }
            if (!doubleQuoted && !singleQuoted && Character.isWhitespace(c)) {
                if (token.length() > 0) {
                    tokens.add(token.toString());
                    token.setLength(0);
                }
            }
            else token.append(c);
        }

        if (token.length() > 0) tokens.add(token.toString());
        return tokens;
    }

    private static boolean isWineToken(String token) {
        String name = FileUtils.getName(token).toLowerCase(Locale.ENGLISH);
        return name.equals("wine") || name.equals("wine64") || name.equals("wine32") ||
               name.equals("wine-preloader") || name.equals("wine64-preloader") || name.equals("wine.exe");
    }

    private static boolean isLauncherToken(String token) {
        String name = FileUtils.getName(token).toLowerCase(Locale.ENGLISH);
        return name.equals("start") || name.equals("start.exe") || name.equals("explorer") ||
               name.equals("explorer.exe") || name.equals("cmd") || name.equals("cmd.exe") ||
               name.equals("winhandler.exe");
    }

    private static boolean isExecutableToken(String token) {
        if (token.isEmpty()) return false;
        if (token.contains("://")) return true;
        String name = FileUtils.getName(token).toLowerCase(Locale.ENGLISH);
        return name.endsWith(".exe") || name.endsWith(".lnk") || name.endsWith(".bat") ||
               name.endsWith(".com") || name.endsWith(".msi") || isDOSPath(token);
    }

    private String parseExecPath(String exec) {
        if (exec == null || exec.trim().isEmpty()) return "";

        ArrayList<String> tokens = splitExec(exec);
        int wineIndex = -1;
        for (int i = 0; i < tokens.size(); i++) {
            if (isWineToken(tokens.get(i))) {
                wineIndex = i;
                break;
            }
        }

        int start = wineIndex != -1 ? wineIndex+1 : 0;
        for (int i = start; i < tokens.size(); i++) {
            String token = tokens.get(i);
            if (isLauncherToken(token) || !isExecutableToken(token)) continue;

            StringBuilder arguments = new StringBuilder();
            for (int j = i+1; j < tokens.size(); j++) {
                if (arguments.length() > 0) arguments.append(' ');
                arguments.append(tokens.get(j));
            }
            if (arguments.length() > 0 && getExtra("execArgs").isEmpty()) putExtra("execArgs", arguments.toString());
            return normalizeExecPath(token);
        }

        int legacyIndex = exec.lastIndexOf("wine ");
        String path = legacyIndex != -1 ? exec.substring(legacyIndex+5) : exec;
        path = StringUtils.unescapeDOSPath(path);
        int startIndex = path.indexOf("start.exe ");
        if (startIndex != -1) path = path.substring(startIndex+10).trim();
        return normalizeExecPath(path);
    }

    private String normalizeExecPath(String value) {
        String path = StringUtils.unescapeDOSPath(value);
        if (path.isEmpty() || path.contains("://")) return path;

        if (isDOSPath(path)) return path.replace('/', '\\');

        if (path.startsWith("/")) {
            String dosPath = WineUtils.unixToDOSPath(path, container);
            if (isDOSPath(dosPath)) return dosPath;

            try {
                String rootDir = new File(container.getRootDir(), "../..").getCanonicalPath();
                if (path.startsWith(rootDir+"/")) return "Z:"+path.substring(rootDir.length()).replace('/', '\\');
            }
            catch (Exception e) {}
        }

        return path;
    }

    private String resolveLinkPath(File linkFile) {
        if (linkFile == null || !linkFile.isFile()) return null;

        try {
            MSLink.LinkInfo linkInfo = MSLink.extractLinkInfo(linkFile);
            if (linkInfo == null || linkInfo.targetPath == null || linkInfo.isDirectory) return null;

            String targetPath = linkInfo.targetPath.trim();
            if (targetPath.isEmpty()) return null;

            if (getExtra("execArgs").isEmpty() && linkInfo.arguments != null && !linkInfo.arguments.trim().isEmpty()) {
                putExtra("execArgs", linkInfo.arguments.trim());
            }
            return targetPath;
        }
        catch (Exception e) {
            return null;
        }
    }

    private String resolveLinkWorkingDir(File linkFile) {
        if (linkFile == null || !linkFile.isFile()) return null;

        try {
            MSLink.LinkInfo linkInfo = MSLink.extractLinkInfo(linkFile);
            if (linkInfo == null || linkInfo.workingDir == null) return null;
            String workingDir = linkInfo.workingDir.trim();
            return workingDir.isEmpty() ? null : workingDir;
        }
        catch (Exception e) {
            return null;
        }
    }

    private File findIconFile(String value) {
        if (value == null) return null;

        value = value.trim();
        if (value.startsWith("\"") && value.endsWith("\"") && value.length() >= 2) {
            value = value.substring(1, value.length()-1).trim();
        }
        if (value.isEmpty()) return null;

        int commaIndex = value.lastIndexOf(',');
        if (commaIndex > 1 && value.substring(commaIndex+1).trim().matches("-?\\d+")) {
            value = value.substring(0, commaIndex).trim();
        }

        if (isDOSPath(value) || value.startsWith("/")) {
            File iconFile = null;
            if (isDOSPath(value)) {
                String unixPath = WineUtils.dosToUnixPath(value, container);
                if (!unixPath.isEmpty()) iconFile = new File(unixPath);
            }
            else iconFile = new File(value);
            return iconFile != null && iconFile.isFile() ? iconFile : null;
        }

        final short[] iconSizes = {256, 128, 96, 80, 72, 64, 48, 40, 32, 24, 20, 16};
        String fileName = FileUtils.getName(value);
        for (short iconSize : iconSizes) {
            File iconDir = container.getIconsDir(iconSize);
            File iconFile = new File(iconDir, value+".png");
            if (iconFile.isFile()) return iconFile;

            if (fileName.endsWith(".png") || fileName.endsWith(".ico")) {
                iconFile = new File(iconDir, fileName);
                if (iconFile.isFile()) return iconFile;
            }
        }

        // Wine's winemenubuilder caches icons as <hash>_<name>.0.png
        String suffix = ("_"+value+".0.png").toLowerCase(Locale.ENGLISH);
        for (short iconSize : iconSizes) {
            File[] files = container.getIconsDir(iconSize).listFiles();
            if (files == null) continue;

            for (File file : files) {
                if (file.isFile() && file.getName().toLowerCase(Locale.ENGLISH).endsWith(suffix)) return file;
            }
        }
        return null;
    }

    private static Bitmap decodeIconFile(File iconFile) {
        if (iconFile == null || !iconFile.isFile()) return null;

        String name = iconFile.getName().toLowerCase(Locale.ENGLISH);
        try {
            if (name.endsWith(".ico")) return MSIcon.decodeFile(iconFile);
            if (name.endsWith(".exe") || name.endsWith(".dll")) return PEParser.extractIcon(iconFile);

            BitmapFactory.Options options = null;
            try {
                int iconSize = Integer.parseInt(iconFile.getParentFile().getName());
                if (iconSize >= 256) {
                    options = new BitmapFactory.Options();
                    options.inSampleSize = iconSize / 128;
                }
            }
            catch (Exception e) {}
            return BitmapFactory.decodeFile(iconFile.getPath(), options);
        }
        catch (Exception e) {
            return null;
        }
    }

    private Bitmap extractIconFromPath(String path) {
        if (!isDOSPath(path)) return null;

        String unixPath = WineUtils.dosToUnixPath(path, container);
        if (unixPath.isEmpty()) return null;

        File targetFile = new File(unixPath);
        if (!targetFile.isFile()) return null;

        String name = targetFile.getName().toLowerCase(Locale.ENGLISH);
        if (!name.endsWith(".exe") && !name.endsWith(".dll") && !name.endsWith(".ico")) return null;
        return decodeIconFile(targetFile);
    }

    private File saveIcon(String shortcutName, Bitmap bitmap) {
        try {
            File iconDir = container.getIconsDir(48);
            if (!iconDir.isDirectory() && !iconDir.mkdirs()) return null;

            File iconFile = new File(iconDir, shortcutName+".png");
            return ImageUtils.save(bitmap, iconFile, Bitmap.CompressFormat.PNG, 100) ? iconFile : null;
        }
        catch (Exception e) {
            return null;
        }
    }

    private boolean isOwnedIconFile(File iconFile) {
        if (!iconFile.getName().equals(FileUtils.getBasename(file.getName())+".png")) return false;
        return isContainerIconFile(iconFile);
    }

    private boolean isContainerIconFile(File iconFile) {
        try {
            String path = iconFile.getCanonicalPath();
            final short[] iconSizes = {256, 128, 96, 80, 72, 64, 48, 40, 32, 24, 20, 16};
            for (short iconSize : iconSizes) {
                String iconDir = container.getIconsDir(iconSize).getCanonicalPath();
                if (path.startsWith(iconDir+File.separator)) return true;
            }
        }
        catch (Exception e) {}
        return false;
    }

    public String getExtra(String name) {
        return getExtra(name, "");
    }

    public String getExtra(String name, String fallback) {
        try {
            return extraData.has(name) ? extraData.getString(name) : fallback;
        }
        catch (JSONException e) {
            return fallback;
        }
    }

    public void putExtra(String name, String value) {
        try {
            if (value != null) {
                extraData.put(name, value);
            }
            else extraData.remove(name);
        }
        catch (JSONException e) {}
    }

    public void saveData() {
        String content = "[Desktop Entry]\n";
        for (String line : FileUtils.readLines(file)) {
            if (line.contains("[Extra Data]")) break;
            if (!line.contains("[Desktop Entry]") && !line.isEmpty()) content += line+"\n";
        }

        if (extraData.length() > 0) {
            content += "\n[Extra Data]\n";
            Iterator<String> keys = extraData.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                try {
                    content += key + "=" + extraData.getString(key) + "\n";
                }
                catch (JSONException e) {}
            }
        }

        FileUtils.writeString(file, content);
    }

    public void setIcon(Bitmap bitmap) {
        String iconName = FileUtils.getBasename(file.getPath());
        File iconDir = container.getIconsDir(48);
        if (!iconDir.exists()) iconDir.mkdirs();
        File targetIconFile = new File(iconDir, iconName + ".png");
        ImageUtils.save(bitmap, targetIconFile, Bitmap.CompressFormat.PNG, 100);

        ArrayList<String> lines = FileUtils.readLines(file);
        boolean iconFound = false;
        StringBuilder content = new StringBuilder();
        for (String line : lines) {
            if (line.startsWith("Icon=")) {
                content.append("Icon=").append(iconName).append("\n");
                iconFound = true;
            }
            else {
                content.append(line).append("\n");
            }
        }
        if (!iconFound) {
            int index = content.indexOf("[Desktop Entry]");
            if (index != -1) {
                int insertPos = content.indexOf("\n", index);
                if (insertPos != -1) {
                    content.insert(insertPos + 1, "Icon=" + iconName + "\n");
                }
                else {
                    content.append("Icon=").append(iconName).append("\n");
                }
            }
            else {
                content.append("Icon=").append(iconName).append("\n");
            }
        }
        FileUtils.writeString(file, content.toString());
    }

    public Bitmap getCover() {
        String coverPath = getExtra("coverImage");
        if (coverPath.isEmpty()) return null;

        File coverFile = new File(coverPath);
        if (!coverFile.isFile()) return null;

        String cacheKey = coverPath + ":" + coverFile.lastModified();
        Bitmap cached = coverCache.get(cacheKey);
        if (cached != null && !cached.isRecycled()) return cached;

        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(coverPath, bounds);

            int sampleSize = 1;
            while (bounds.outWidth / sampleSize > MAX_COVER_WIDTH || bounds.outHeight / sampleSize > MAX_COVER_HEIGHT) sampleSize *= 2;

            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sampleSize;
            Bitmap bitmap = BitmapFactory.decodeFile(coverPath, options);
            if (bitmap != null) coverCache.put(cacheKey, bitmap);
            return bitmap;
        }
        catch (Exception e) {
            return null;
        }
    }

    public void setCover(Bitmap bitmap) {
        File iconDir = container.getIconsDir(256);
        if (!iconDir.isDirectory() && !iconDir.mkdirs()) return;

        File coverFile = new File(iconDir, FileUtils.getBasename(file.getName())+".cover.jpg");
        if (!ImageUtils.save(bitmap, coverFile, Bitmap.CompressFormat.JPEG, 92)) return;

        String oldCoverPath = getExtra("coverImage");
        if (!oldCoverPath.isEmpty() && !oldCoverPath.equals(coverFile.getPath())) {
            File oldCoverFile = new File(oldCoverPath);
            if (oldCoverFile.isFile()) oldCoverFile.delete();
        }
        putExtra("coverImage", coverFile.getPath());
        putExtra("coverAspect", String.valueOf((float)bitmap.getWidth() / Math.max(1, bitmap.getHeight())));
    }

    public float getCoverAspectRatio() {
        String coverPath = getExtra("coverImage");
        if (coverPath.isEmpty()) return 0;

        String storedAspect = getExtra("coverAspect");
        if (!storedAspect.isEmpty()) {
            try {
                return Float.parseFloat(storedAspect);
            }
            catch (NumberFormatException e) {}
        }

        File coverFile = new File(coverPath);
        if (!coverFile.isFile()) return 0;

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(coverPath, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return 0;

        float aspectRatio = (float)bounds.outWidth / bounds.outHeight;
        putExtra("coverAspect", String.valueOf(aspectRatio));
        return aspectRatio;
    }

    public void removeCover() {
        String coverPath = getExtra("coverImage");
        if (coverPath.isEmpty()) return;

        File coverFile = new File(coverPath);
        if (coverFile.isFile()) coverFile.delete();
        putExtra("coverImage", null);
        putExtra("coverAspect", null);
    }

    public void genUUID() {
        if (getExtra("uuid").isEmpty()) {
            putExtra("uuid", UUID.randomUUID().toString());
            saveData();
        }
    }

    public int getContainerId() {
        return container.id;
    }

    public boolean isLinkPath() {
        return path != null && (path.toLowerCase(Locale.ENGLISH).endsWith(".lnk") || path.contains("://"));
    }

    public File getLinkFile() {
        if (isLinkPath()) {
            return new File(WineUtils.dosToUnixPath(path, container));
        }
        else {
            String name = FileUtils.getBasename(file.getName())+".lnk";
            return new File(file.getParentFile(), name);
        }
    }

    public void remove() {
        if (file.isDirectory()) {
            FileUtils.delete(file);
        }
        else {
            File linkFile = getLinkFile();
            if (file.delete()) {
                if (iconFile != null) iconFile.delete();
                String coverPath = getExtra("coverImage");
                if (!coverPath.isEmpty()) {
                    File coverFile = new File(coverPath);
                    if (coverFile.isFile()) coverFile.delete();
                }
                if (linkFile.isFile()) linkFile.delete();
            }
        }
    }
}
