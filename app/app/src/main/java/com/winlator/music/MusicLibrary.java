package com.winlator.music;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.util.Log;

import com.winlator.core.FileUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.security.MessageDigest;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Imported music lives as persisted SAF content URIs. Metadata and a
 * downscaled copy of the embedded cover are extracted at import time so
 * the player never has to touch the provider for artwork.
 */
public final class MusicLibrary {
    private static final String TAG = "MusicLibrary";
    private static final int MAX_ART_SIZE = 512;
    private static MusicLibrary instance;

    private final Context context;
    private final File libraryFile;
    private final File artDir;
    private final ArrayList<MusicTrack> tracks = new ArrayList<>();
    private boolean loaded;

    private MusicLibrary(Context context) {
        this.context = context;
        File root = new File(context.getFilesDir(), "music");
        libraryFile = new File(root, "library.json");
        artDir = new File(root, "art");
        if (!artDir.isDirectory()) artDir.mkdirs();
    }

    public static synchronized MusicLibrary get(Context context) {
        if (instance == null) instance = new MusicLibrary(context.getApplicationContext());
        return instance;
    }

    public synchronized List<MusicTrack> getTracks() {
        ensureLoaded();
        return new ArrayList<>(tracks);
    }

    public synchronized int getTrackCount() {
        ensureLoaded();
        return tracks.size();
    }

    public synchronized int importUris(List<Uri> uris) {
        ensureLoaded();
        int added = 0;
        ContentResolver resolver = context.getContentResolver();
        for (Uri uri : uris) {
            try {
                String name = queryDisplayName(uri);
                String mime = resolver.getType(uri);
                if (!isSupportedAudio(name, mime)) continue;
                if (findTrack(uri.toString()) != null) continue;
                MusicTrack track = extractTrack(uri, name);
                if (track != null) {
                    tracks.add(track);
                    added++;
                }
            }
            catch (Exception e) {
                Log.w(TAG, "Skipping unreadable music URI " + uri, e);
            }
        }
        if (added > 0) save();
        return added;
    }

    public synchronized int importTree(Uri treeUri) {
        ensureLoaded();
        ArrayList<DocEntry> entries = new ArrayList<>();
        try {
            String rootId = DocumentsContract.getTreeDocumentId(treeUri);
            collectTree(treeUri, rootId, entries, 0);
        }
        catch (Exception e) {
            Log.w(TAG, "Unable to scan folder " + treeUri, e);
            return 0;
        }

        Collator collator = Collator.getInstance(Locale.getDefault());
        Collections.sort(entries, (a, b) -> collator.compare(a.name, b.name));

        ArrayList<Uri> uris = new ArrayList<>();
        for (DocEntry entry : entries) uris.add(entry.uri);
        return importUris(uris);
    }

    public synchronized void clearAll() {
        ensureLoaded();
        tracks.clear();
        FileUtils.clear(artDir);
        if (libraryFile.exists()) libraryFile.delete();
    }

    public synchronized boolean isEmpty() {
        ensureLoaded();
        return tracks.isEmpty();
    }

    private void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        if (!libraryFile.isFile()) return;
        try {
            String raw = FileUtils.readString(libraryFile);
            if (raw == null || raw.isEmpty()) return;
            JSONObject root = new JSONObject(raw);
            JSONArray array = root.optJSONArray("tracks");
            if (array == null) return;
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object == null) continue;
                MusicTrack track = MusicTrack.fromJSON(object);
                if (track != null) tracks.add(track);
            }
        }
        catch (Exception e) {
            Log.w(TAG, "Unable to read music library", e);
        }
    }

    private void save() {
        try {
            JSONArray array = new JSONArray();
            for (MusicTrack track : tracks) array.put(track.toJSON());
            JSONObject root = new JSONObject();
            root.put("version", 1);
            root.put("tracks", array);
            File parent = libraryFile.getParentFile();
            if (parent != null && !parent.isDirectory()) parent.mkdirs();
            if (!FileUtils.writeString(libraryFile, root.toString())) {
                Log.w(TAG, "Unable to write music library");
            }
        }
        catch (Exception e) {
            Log.w(TAG, "Unable to save music library", e);
        }
    }

    private MusicTrack findTrack(String uri) {
        for (MusicTrack track : tracks) if (track.uri.equals(uri)) return track;
        return null;
    }

    private void collectTree(Uri treeUri, String parentId, List<DocEntry> out, int depth) {
        if (depth > 16) return;
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId);
        String[] columns = {
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        };
        try (Cursor cursor = context.getContentResolver().query(childrenUri, columns, null, null, null)) {
            if (cursor == null) return;
            while (cursor.moveToNext()) {
                String documentId = cursor.getString(0);
                String name = cursor.getString(1);
                String mime = cursor.getString(2);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    collectTree(treeUri, documentId, out, depth + 1);
                }
                else if (isSupportedAudio(name, mime)) {
                    out.add(new DocEntry(DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId), name));
                }
            }
        }
        catch (Exception e) {
            Log.w(TAG, "Unable to list folder children", e);
        }
    }

    private String queryDisplayName(Uri uri) {
        String name = null;
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) name = cursor.getString(0);
        }
        catch (Exception ignored) {}
        if (name == null || name.isEmpty()) name = uri.getLastPathSegment();
        return name != null ? name : "audio";
    }

    private MusicTrack extractTrack(Uri uri, String fileName) {
        String title = stripExtension(fileName);
        String artist = "";
        String artFileName = "";

        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(context, uri);
            String metaTitle = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            if (!TextUtils.isEmpty(metaTitle)) title = metaTitle.trim();

            String metaArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            if (TextUtils.isEmpty(metaArtist)) {
                metaArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST);
            }
            if (!TextUtils.isEmpty(metaArtist)) artist = metaArtist.trim();

            byte[] picture = retriever.getEmbeddedPicture();
            if (picture != null) artFileName = saveArt(uri.toString(), picture);
        }
        catch (Exception e) {
            Log.w(TAG, "Unable to read metadata for " + uri, e);
        }
        finally {
            try {
                retriever.release();
            }
            catch (Exception ignored) {}
        }

        if (title.isEmpty()) title = stripExtension(fileName);
        return new MusicTrack(uri.toString(), fileName, title, artist, artFileName);
    }

    private String saveArt(String key, byte[] data) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return "";

            int sampleSize = 1;
            while (bounds.outWidth / (sampleSize * 2) >= MAX_ART_SIZE
                && bounds.outHeight / (sampleSize * 2) >= MAX_ART_SIZE) {
                sampleSize *= 2;
            }

            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sampleSize;
            Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length, options);
            if (bitmap == null) return "";

            int width = bitmap.getWidth();
            int height = bitmap.getHeight();
            if (width > MAX_ART_SIZE || height > MAX_ART_SIZE) {
                float scale = Math.min(MAX_ART_SIZE / (float)width, MAX_ART_SIZE / (float)height);
                int scaledWidth = Math.max(1, Math.round(width * scale));
                int scaledHeight = Math.max(1, Math.round(height * scale));
                Bitmap scaled = Bitmap.createScaledBitmap(bitmap, scaledWidth, scaledHeight, true);
                if (scaled != bitmap) bitmap.recycle();
                bitmap = scaled;
            }

            if (!artDir.isDirectory()) artDir.mkdirs();
            String fileName = sha1(key) + ".jpg";
            File output = new File(artDir, fileName);
            try (FileOutputStream stream = new FileOutputStream(output)) {
                bitmap.compress(Bitmap.CompressFormat.JPEG, 88, stream);
            }
            bitmap.recycle();
            return fileName;
        }
        catch (Exception e) {
            Log.w(TAG, "Unable to save cover art", e);
            return "";
        }
    }

    private static String sha1(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] hash = digest.digest(value.getBytes("UTF-8"));
            StringBuilder builder = new StringBuilder(hash.length * 2);
            for (byte b : hash) builder.append(String.format("%02x", b));
            return builder.toString();
        }
        catch (Exception e) {
            return Integer.toHexString(value.hashCode());
        }
    }

    private static String stripExtension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    public static boolean isSupportedAudio(String fileName, String mime) {
        String extension = "";
        int dot = fileName.lastIndexOf('.');
        if (dot >= 0 && dot + 1 < fileName.length()) {
            extension = fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        }
        if (extension.equals("mp3") || extension.equals("wav") || extension.equals("m4a")) return true;
        if (mime == null) return false;
        switch (mime.toLowerCase(Locale.ROOT)) {
            case "audio/mpeg":
            case "audio/mp3":
            case "audio/x-mp3":
            case "audio/mpeg3":
            case "audio/x-mpeg":
            case "audio/wav":
            case "audio/x-wav":
            case "audio/wave":
            case "audio/vnd.wave":
            case "audio/mp4":
            case "audio/m4a":
            case "audio/x-m4a":
                return true;
            default:
                return false;
        }
    }

    private static class DocEntry {
        final Uri uri;
        final String name;

        DocEntry(Uri uri, String name) {
            this.uri = uri;
            this.name = name;
        }
    }
}
