package com.winlator.music;

import org.json.JSONException;
import org.json.JSONObject;

public class RadioStation {
    public final String name;
    public final String url;
    public final boolean builtIn;
    public final String countryCode;

    public RadioStation(String name, String url, boolean builtIn, String countryCode) {
        this.name = name;
        this.url = url;
        this.builtIn = builtIn;
        this.countryCode = countryCode != null ? countryCode : "";
    }

    public JSONObject toJSON() {
        JSONObject object = new JSONObject();
        try {
            object.put("name", name);
            object.put("url", url);
            object.put("countryCode", countryCode);
        }
        catch (JSONException ignored) {}
        return object;
    }

    public static RadioStation fromJSON(JSONObject object) {
        String name = object.optString("name", "").trim();
        String url = object.optString("url", "").trim();
        if (name.isEmpty() || url.isEmpty()) return null;
        return new RadioStation(name, url, false, object.optString("countryCode", ""));
    }
}
