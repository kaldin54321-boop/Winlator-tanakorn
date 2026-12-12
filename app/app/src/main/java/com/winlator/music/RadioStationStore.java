package com.winlator.music;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public final class RadioStationStore {
    private static final String PREF_STATIONS = "music_custom_radio_stations";

    private RadioStationStore() {}

    public static List<RadioStation> getStations(Context context) {
        ArrayList<RadioStation> stations = new ArrayList<>();
        String raw = PreferenceManager.getDefaultSharedPreferences(context).getString(PREF_STATIONS, null);
        if (raw == null || raw.isEmpty()) return stations;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object == null) continue;
                RadioStation station = RadioStation.fromJSON(object);
                if (station != null) stations.add(station);
            }
        }
        catch (Exception ignored) {}
        return stations;
    }

    public static void addStation(Context context, String name, String url) {
        List<RadioStation> stations = getStations(context);
        stations.add(new RadioStation(name, url, false, ""));
        save(context, stations);
    }

    public static void removeStation(Context context, String url) {
        List<RadioStation> stations = getStations(context);
        for (int i = stations.size() - 1; i >= 0; i--) {
            if (stations.get(i).url.equals(url)) stations.remove(i);
        }
        save(context, stations);
    }

    private static void save(Context context, List<RadioStation> stations) {
        JSONArray array = new JSONArray();
        for (RadioStation station : stations) array.put(station.toJSON());
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(context);
        preferences.edit().putString(PREF_STATIONS, array.toString()).apply();
    }
}
