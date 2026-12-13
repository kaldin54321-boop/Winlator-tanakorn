package com.winlator.core;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;

import com.winlator.win32.MSBitmap;
import com.winlator.xenvironment.RootFS;
import com.winlator.xserver.ScreenInfo;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.Locale;

public abstract class WineThemeManager {
    public enum Theme {LIGHT, DARK}
    public enum BackgroundType {IMAGE, COLOR}
    public static final String DEFAULT_WALLPAPER_ID = "wallpaper-1";
    public static final String DEFAULT_DESKTOP_THEME = Theme.LIGHT+","+BackgroundType.IMAGE+",#0277bd,"+DEFAULT_WALLPAPER_ID;

    public static class ThemeInfo {
        public final Theme theme;
        public final BackgroundType backgroundType;
        public final int backgroundColor;
        public final String wallpaperId;

        public ThemeInfo(String value) {
            String[] values = value.split(",");
            theme = Theme.valueOf(values[0]);

            if (values.length < 3) {
                backgroundColor = Color.parseColor(values[1]);
                backgroundType = BackgroundType.IMAGE;
                wallpaperId = DEFAULT_WALLPAPER_ID;
            }
            else {
                backgroundType = BackgroundType.valueOf(values[1]);
                backgroundColor = Color.parseColor(values[2]);
                if (values.length >= 4) {
                    String lastValue = values[3];
                    if (lastValue.equals("0") || lastValue.isEmpty()) {
                        wallpaperId = DEFAULT_WALLPAPER_ID;
                    }
                    else if (lastValue.equals("user-wallpaper")) {
                        wallpaperId = "user_wallpaper.png";
                    }
                    else {
                        wallpaperId = lastValue;
                    }
                }
                else {
                    wallpaperId = DEFAULT_WALLPAPER_ID;
                }
            }
        }
    }

    public static void apply(Context context, ThemeInfo themeInfo, ScreenInfo screenInfo) {
        File rootDir = RootFS.find(context).getRootDir();
        File userRegFile = new File(rootDir, RootFS.WINEPREFIX+"/user.reg");
        String background = Color.red(themeInfo.backgroundColor)+" "+Color.green(themeInfo.backgroundColor)+" "+Color.blue(themeInfo.backgroundColor);

        if (themeInfo.backgroundType == BackgroundType.IMAGE) createWallpaperBMPFile(context, themeInfo.wallpaperId, screenInfo);

        try (WineRegistryEditor registryEditor = new WineRegistryEditor(userRegFile)) {
            if (themeInfo.backgroundType == BackgroundType.IMAGE) {
                registryEditor.setStringValue("Control Panel\\Desktop", "Wallpaper", RootFS.getDosUserCachePath()+"\\wallpaper.bmp");
            }
            else registryEditor.removeValue("Control Panel\\Desktop", "Wallpaper");

            if (themeInfo.theme == Theme.LIGHT) {
                registryEditor.setStringValue("Control Panel\\Colors", "ActiveBorder", "245 245 245");
                registryEditor.setStringValue("Control Panel\\Colors", "ActiveTitle", "96 125 139");
                registryEditor.setStringValue("Control Panel\\Colors", "Background", background);
                registryEditor.setStringValue("Control Panel\\Colors", "ButtonAlternateFace", "245 245 245");
                registryEditor.setStringValue("Control Panel\\Colors", "ButtonDkShadow", "158 158 158");
                registryEditor.setStringValue("Control Panel\\Colors", "ButtonFace", "245 245 245");
                registryEditor.setStringValue("Control Panel\\Colors", "ButtonHilight", "224 224 224");
                registryEditor.setStringValue("Control Panel\\Colors", "ButtonLight", "255 255 255");
                registryEditor.setStringValue("Control Panel\\Colors", "ButtonShadow", "158 158 158");
                registryEditor.setStringValue("Control Panel\\Colors", "ButtonText", "0 0 0");
                registryEditor.setStringValue("Control Panel\\Colors", "GradientActiveTitle", "96 125 139");
                registryEditor.setStringValue("Control Panel\\Colors", "GradientInactiveTitle", "117 117 117");
                registryEditor.setStringValue("Control Panel\\Colors", "GrayText", "158 158 158");
                registryEditor.setStringValue("Control Panel\\Colors", "Hilight", "2 136 209");
                registryEditor.setStringValue("Control Panel\\Colors", "HilightText", "255 255 255");
                registryEditor.setStringValue("Control Panel\\Colors", "HotTrackingColor", "2 136 209");
                registryEditor.setStringValue("Control Panel\\Colors", "InactiveBorder", "255 255 255");
                registryEditor.setStringValue("Control Panel\\Colors", "InactiveTitle", "117 117 117");
                registryEditor.setStringValue("Control Panel\\Colors", "InactiveTitleText", "200 200 200");
                registryEditor.setStringValue("Control Panel\\Colors", "InfoText", "0 0 0");
                registryEditor.setStringValue("Control Panel\\Colors", "InfoWindow", "255 255 255");
                registryEditor.setStringValue("Control Panel\\Colors", "Menu", "245 245 245");
                registryEditor.setStringValue("Control Panel\\Colors", "MenuBar", "245 245 245");
                registryEditor.setStringValue("Control Panel\\Colors", "MenuHilight", "2 136 209");
                registryEditor.setStringValue("Control Panel\\Colors", "MenuText", "0 0 0");
                registryEditor.setStringValue("Control Panel\\Colors", "Scrollbar", "245 245 245");
                registryEditor.setStringValue("Control Panel\\Colors", "TitleText", "255 255 255");
                registryEditor.setStringValue("Control Panel\\Colors", "Window", "245 245 245");
                registryEditor.setStringValue("Control Panel\\Colors", "WindowFrame", "158 158 158");
                registryEditor.setStringValue("Control Panel\\Colors", "WindowText", "0 0 0");
            }
            else if (themeInfo.theme == Theme.DARK) {
                registryEditor.setStringValue("Control Panel\\Colors", "ActiveBorder", "48 48 48");
                registryEditor.setStringValue("Control Panel\\Colors", "ActiveTitle", "33 33 33");
                registryEditor.setStringValue("Control Panel\\Colors", "Background", background);
                registryEditor.setStringValue("Control Panel\\Colors", "ButtonAlternateFace", "33 33 33");
                registryEditor.setStringValue("Control Panel\\Colors", "ButtonDkShadow", "0 0 0");
                registryEditor.setStringValue("Control Panel\\Colors", "ButtonFace", "33 33 33");
                registryEditor.setStringValue("Control Panel\\Colors", "ButtonHilight", "48 48 48");
                registryEditor.setStringValue("Control Panel\\Colors", "ButtonLight", "48 48 48");
                registryEditor.setStringValue("Control Panel\\Colors", "ButtonShadow", "0 0 0");
                registryEditor.setStringValue("Control Panel\\Colors", "ButtonText", "255 255 255");
                registryEditor.setStringValue("Control Panel\\Colors", "GradientActiveTitle", "33 33 33");
                registryEditor.setStringValue("Control Panel\\Colors", "GradientInactiveTitle", "33 33 33");
                registryEditor.setStringValue("Control Panel\\Colors", "GrayText", "117 117 117");
                registryEditor.setStringValue("Control Panel\\Colors", "Hilight", "2 136 209");
                registryEditor.setStringValue("Control Panel\\Colors", "HilightText", "255 255 255");
                registryEditor.setStringValue("Control Panel\\Colors", "HotTrackingColor", "2 136 209");
                registryEditor.setStringValue("Control Panel\\Colors", "InactiveBorder", "48 48 48");
                registryEditor.setStringValue("Control Panel\\Colors", "InactiveTitle", "33 33 33");
                registryEditor.setStringValue("Control Panel\\Colors", "InactiveTitleText", "117 117 117");
                registryEditor.setStringValue("Control Panel\\Colors", "InfoText", "255 255 255");
                registryEditor.setStringValue("Control Panel\\Colors", "InfoWindow", "255 255 255");
                registryEditor.setStringValue("Control Panel\\Colors", "Menu", "33 33 33");
                registryEditor.setStringValue("Control Panel\\Colors", "MenuBar", "48 48 48");
                registryEditor.setStringValue("Control Panel\\Colors", "MenuHilight", "2 136 209");
                registryEditor.setStringValue("Control Panel\\Colors", "MenuText", "255 255 255");
                registryEditor.setStringValue("Control Panel\\Colors", "Scrollbar", "48 48 48");
                registryEditor.setStringValue("Control Panel\\Colors", "TitleText", "255 255 255");
                registryEditor.setStringValue("Control Panel\\Colors", "Window", "48 48 48");
                registryEditor.setStringValue("Control Panel\\Colors", "WindowFrame", "0 0 0");
                registryEditor.setStringValue("Control Panel\\Colors", "WindowText", "255 255 255");
            }
        }
    }

    /**
     * True when the cached wallpaper BMP already matches the container screen.
     * Containers created before the full-resolution wallpaper change still
     * carry the old 480p bitmap; the launch path uses this to regenerate it
     * once instead of waiting for a theme change.
     */
    public static boolean isWallpaperSizeCurrent(Context context, ScreenInfo screenInfo) {
        File file = new File(RootFS.find(context).getRootDir(), RootFS.USER_CACHE_PATH + "/wallpaper.bmp");
        if (!file.isFile()) return false;
        try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
            byte[] header = new byte[30];
            if (in.read(header) != header.length) return false;
            if (header[0] != 'B' || header[1] != 'M') return false;
            int width = (header[18] & 0xff) | ((header[19] & 0xff) << 8)
                      | ((header[20] & 0xff) << 16) | ((header[21] & 0xff) << 24);
            int height = (header[22] & 0xff) | ((header[23] & 0xff) << 8)
                       | ((header[24] & 0xff) << 16) | ((header[25] & 0xff) << 24);
            return width == screenInfo.width && Math.abs(height) == screenInfo.height;
        }
        catch (java.io.IOException e) {
            return false;
        }
    }

    /**
     * Bundled wallpaper bitmap for an id like "wallpaper-2", whatever the
     * image extension is (wallpaper-1/3 ship image.png, wallpaper-2 ships
     * image.jpg). Hardcoding "/image.png" made wallpaper-2 unloadable:
     * its picker thumbnail stayed blank and desktop generation fell back
     * to the default wallpaper.
     */
    public static Bitmap getBundledWallpaperBitmap(Context context, String wallpaperId) {
        String wallpaperDir = "wallpapers/" + wallpaperId;
        Bitmap bitmap = ImageUtils.getBitmapFromAsset(context, wallpaperDir + "/image.png");
        if (bitmap != null) return bitmap;
        try {
            String[] entries = context.getAssets().list(wallpaperDir);
            if (entries != null) {
                for (String entry : entries) {
                    if (entry.toLowerCase(Locale.ROOT).startsWith("image.")) {
                        bitmap = ImageUtils.getBitmapFromAsset(context, wallpaperDir + "/" + entry);
                        if (bitmap != null) return bitmap;
                    }
                }
            }
        }
        catch (IOException ignored) {}
        return null;
    }

    private static void createWallpaperBMPFile(Context context, String wallpaperId, ScreenInfo screenInfo) {
        // Stock Wine paints the bitmap 1:1 centered on the desktop; anything
        // smaller than the screen leaves the desktop background visible around
        // it, which shows up as edge strips next to windows. Generate at the
        // exact desktop resolution so PaintDesktop covers the whole screen.
        final int outputWidth = Math.max(1, screenInfo.width);
        final int outputHeight = Math.max(1, screenInfo.height);

        Bitmap outputBitmap = Bitmap.createBitmap(outputWidth, outputHeight, Bitmap.Config.ARGB_8888);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Canvas canvas = new Canvas(outputBitmap);

        File userWallpaperFile = getUserWallpaperFile(context, wallpaperId);
        boolean imageDrawn = false;
        if (userWallpaperFile.isFile() && !wallpaperId.startsWith("wallpaper-")) {
            Bitmap image = BitmapFactory.decodeFile(userWallpaperFile.getPath());
            if (image != null) {
                Rect srcRect = new Rect(0, 0, image.getWidth(), image.getHeight());
                Rect dstRect = new Rect(0, 0, outputWidth, outputHeight);
                canvas.drawBitmap(image, srcRect, dstRect, paint);
                imageDrawn = true;
            }
        }

        if (!imageDrawn) {
            String targetWallpaperId = wallpaperId.startsWith("wallpaper-") ? wallpaperId : DEFAULT_WALLPAPER_ID;
            String wallpaperDir = "wallpapers/" + targetWallpaperId;
            JSONObject config;
            try {
                config = new JSONObject(FileUtils.readString(context, wallpaperDir + "/config.json"));
            }
            catch (JSONException e) {
                return;
            }

            int primaryColor = Color.parseColor(config.optString("primaryColor", "#ffffff"));
            int secondaryColor = Color.parseColor(config.optString("secondaryColor", "#ffffff"));
            String orientation = config.optString("orientation", "none");
            float scale = (float)config.optDouble("scale", 1.0);
            Bitmap wallpaperBitmap = getBundledWallpaperBitmap(context, targetWallpaperId);
            if (wallpaperBitmap != null) {
                paint.setStyle(Paint.Style.FILL);

                if (orientation.equals("horizontal")) {
                    paint.setColor(primaryColor);
                    canvas.drawRect(0, 0, outputWidth * 0.5f, outputHeight, paint);
                    paint.setColor(secondaryColor);
                    canvas.drawRect(outputWidth * 0.5f, 0, outputWidth, outputHeight, paint);
                }
                else if (orientation.equals("vertical")) {
                    paint.setColor(primaryColor);
                    canvas.drawRect(0, 0, outputWidth, outputHeight * 0.5f, paint);
                    paint.setColor(secondaryColor);
                    canvas.drawRect(0, outputHeight * 0.5f, outputWidth, outputHeight, paint);
                }

                float targetSize = outputHeight * scale;
                float centerX = (outputWidth - targetSize) * 0.5f;
                float centerY = (outputHeight - targetSize) * 0.5f;
                Rect srcRect = new Rect(0, 0, wallpaperBitmap.getWidth(), wallpaperBitmap.getHeight());
                RectF dstRect = new RectF(centerX, centerY, centerX + targetSize, centerY + targetSize);
                canvas.drawBitmap(wallpaperBitmap, srcRect, dstRect, paint);
            }
        }

        RootFS rootFS = RootFS.find(context);
        MSBitmap.create(outputBitmap, new File(rootFS.getRootDir(), RootFS.USER_CACHE_PATH +"/wallpaper.bmp"));
    }

    public static File getUserWallpapersDir(Context context) {
        File dir = new File(context.getFilesDir(), "user_wallpapers");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static File getUserWallpaperFile(Context context, String wallpaperId) {
        if (wallpaperId == null || wallpaperId.isEmpty()) return getUserWallpaperFile(context);
        File fileInDir = new File(getUserWallpapersDir(context), wallpaperId);
        if (fileInDir.isFile()) return fileInDir;
        File fileInFilesDir = new File(context.getFilesDir(), wallpaperId);
        if (fileInFilesDir.isFile()) return fileInFilesDir;
        File legacyFile = new File(context.getFilesDir(), "user_wallpaper.png");
        if (legacyFile.isFile()) return legacyFile;
        return getUserWallpaperFile(context);
    }

    public static File getUserWallpaperFile(Context context) {
        return new File(RootFS.find(context).getRootDir(), RootFS.USER_CONFIG_PATH +"/user-wallpaper.png");
    }
}