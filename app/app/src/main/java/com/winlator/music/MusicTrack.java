package com.winlator.music;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;

public class MusicTrack {
    public final String uri;
    public final String fileName;
    public final String title;
    public final String artist;
    public final String artFileName;

    public MusicTrack(String uri, String fileName, String title, String artist, String artFileName) {
        this.uri = uri;
        this.fileName = fileName;
        this.title = title;
        this.artist = artist;
        this.artFileName = artFileName != null ? artFileName : "";
    }

    public File getArtFile(Context context) {
        if (artFileName.isEmpty()) return null;
        return new File(new File(context.getFilesDir(), "music/art"), artFileName);
    }

    public JSONObject toJSON() {
        JSONObject object = new JSONObject();
        try {
            object.put("uri", uri);
            object.put("fileName", fileName);
            object.put("title", title);
            object.put("artist", artist);
            object.put("art", artFileName);
        }
        catch (JSONException ignored) {}
        return object;
    }

    public static MusicTrack fromJSON(JSONObject object) {
        String uri = object.optString("uri", "");
        if (uri.isEmpty()) return null;
        String fileName = object.optString("fileName", "");
        String title = object.optString("title", fileName);
        return new MusicTrack(uri, fileName, title,
            object.optString("artist", ""), object.optString("art", ""));
    }
}
