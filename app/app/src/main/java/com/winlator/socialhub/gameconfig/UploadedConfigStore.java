package com.winlator.socialhub.gameconfig;

import android.content.Context;

import androidx.preference.PreferenceManager;

import org.json.JSONObject;

public final class UploadedConfigStore {
    private static final String PREF_KEY = "community_game_config_upload_tokens";

    private UploadedConfigStore() {}

    public static synchronized void save(Context context, String id, String token) {
        try {
            JSONObject tokens = read(context);
            tokens.put(id, token);
            write(context, tokens);
        }
        catch (Exception ignored) {}
    }

    public static synchronized String token(Context context, String id) {
        try {
            String token = read(context).optString(id);
            return token.matches("^[0-9a-f]{64}$") ? token : null;
        }
        catch (Exception e) {
            return null;
        }
    }

    public static boolean isOwner(Context context, String id) {
        return token(context, id) != null;
    }

    public static synchronized void remove(Context context, String id) {
        try {
            JSONObject tokens = read(context);
            tokens.remove(id);
            write(context, tokens);
        }
        catch (Exception ignored) {}
    }

    private static JSONObject read(Context context) throws Exception {
        String value = PreferenceManager.getDefaultSharedPreferences(context).getString(PREF_KEY, "{}");
        return value != null && !value.isEmpty() ? new JSONObject(value) : new JSONObject();
    }

    private static void write(Context context, JSONObject tokens) {
        PreferenceManager.getDefaultSharedPreferences(context).edit().putString(PREF_KEY, tokens.toString()).apply();
    }
}
