package com.winlator.music;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.LruCache;

import com.winlator.R;

import java.io.File;

public final class MusicArtwork {
    private static final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(4 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount() / 1024;
        }
    };

    private MusicArtwork() {}

    public static int getDefaultCoverResource() {
        return R.drawable.music_default_cover;
    }

    public static int getDefaultSquareCoverResource() {
        return R.drawable.music_default_cover_square;
    }

    public static int getDefaultDiscCoverResource() {
        return R.drawable.music_default_disc;
    }

    public static Bitmap getSquareCover(Context context, MusicTrack track, int sizePx, int cornerRadiusPx) {
        if (track == null || sizePx <= 0) return null;
        File file = track.getArtFile(context);
        if (file == null || !file.isFile()) return null;

        String key = file.getPath() + ":square:" + sizePx + ":" + cornerRadiusPx;
        Bitmap cached = cache.get(key);
        if (cached != null) return cached;

        Bitmap art = decodeSampled(file, sizePx);
        if (art == null) return null;
        Bitmap cover = roundedSquareCrop(art, sizePx, cornerRadiusPx);
        if (cover != art) art.recycle();
        cache.put(key, cover);
        return cover;
    }

    public static Bitmap getDiscCover(Context context, MusicTrack track, int sizePx) {
        if (track == null || sizePx <= 0) return null;
        File file = track.getArtFile(context);
        if (file == null || !file.isFile()) return null;

        String key = file.getPath() + ":disc:" + sizePx;
        Bitmap cached = cache.get(key);
        if (cached != null) return cached;

        Bitmap cover = getCover(context, track, sizePx);
        if (cover == null) return null;
        Bitmap disc = cover.copy(Bitmap.Config.ARGB_8888, true);
        if (disc == null) return null;
        drawDiscHole(disc, sizePx);
        cache.put(key, disc);
        return disc;
    }

    public static Bitmap getCover(Context context, MusicTrack track, int sizePx) {
        if (track == null || sizePx <= 0) return null;
        File file = track.getArtFile(context);
        if (file == null || !file.isFile()) return null;

        String key = file.getPath() + ":" + sizePx;
        Bitmap cached = cache.get(key);
        if (cached != null) return cached;

        Bitmap art = decodeSampled(file, sizePx);
        if (art == null) return null;
        Bitmap cover = circleCrop(art, sizePx);
        if (cover != art) art.recycle();
        cache.put(key, cover);
        return cover;
    }

    private static Bitmap decodeSampled(File file, int targetSize) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getPath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

            int sampleSize = 1;
            while (bounds.outWidth / (sampleSize * 2) >= targetSize
                && bounds.outHeight / (sampleSize * 2) >= targetSize) {
                sampleSize *= 2;
            }

            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sampleSize;
            return BitmapFactory.decodeFile(file.getPath(), options);
        }
        catch (Throwable ignored) {
            return null;
        }
    }

    private static Bitmap roundedSquareCrop(Bitmap source, int size, int cornerRadiusPx) {
        Bitmap output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(output);

        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        BitmapShader shader = new BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        float scale = Math.max(size / (float)source.getWidth(), size / (float)source.getHeight());
        Matrix matrix = new Matrix();
        matrix.setScale(scale, scale);
        matrix.postTranslate((size - source.getWidth() * scale) / 2f,
            (size - source.getHeight() * scale) / 2f);
        shader.setLocalMatrix(matrix);
        paint.setShader(shader);

        float radius = Math.max(0, cornerRadiusPx);
        RectF rect = new RectF(0, 0, size, size);
        Path clip = new Path();
        clip.addRoundRect(rect, radius, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        canvas.drawRect(rect, paint);
        canvas.restore();

        Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(Math.max(1f, size * 0.015f));
        border.setColor(0x33FFFFFF);
        float inset = border.getStrokeWidth() / 2f;
        canvas.drawRoundRect(new RectF(inset, inset, size - inset, size - inset),
            radius, radius, border);
        return output;
    }

    private static void drawDiscHole(Bitmap disc, int size) {
        Canvas canvas = new Canvas(disc);
        float center = size / 2f;
        float radius = size * 0.115f;

        Paint hole = new Paint(Paint.ANTI_ALIAS_FLAG);
        hole.setStyle(Paint.Style.FILL);
        hole.setColor(0xFF101828);
        canvas.drawCircle(center, center, radius, hole);

        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(Math.max(1f, size * 0.015f));
        ring.setColor(0x66FFFFFF);
        canvas.drawCircle(center, center, radius, ring);
    }

    private static Bitmap circleCrop(Bitmap source, int size) {
        Bitmap output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(output);

        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        BitmapShader shader = new BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        float scale = Math.max(size / (float)source.getWidth(), size / (float)source.getHeight());
        Matrix matrix = new Matrix();
        matrix.setScale(scale, scale);
        matrix.postTranslate((size - source.getWidth() * scale) / 2f,
            (size - source.getHeight() * scale) / 2f);
        shader.setLocalMatrix(matrix);
        paint.setShader(shader);

        float radius = size / 2f;
        canvas.drawCircle(radius, radius, radius, paint);

        Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(Math.max(1f, size * 0.02f));
        border.setColor(0x66FFFFFF);
        canvas.drawCircle(radius, radius, radius - border.getStrokeWidth() / 2f, border);
        return output;
    }
}
