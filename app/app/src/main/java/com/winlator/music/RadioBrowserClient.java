package com.winlator.music;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.winlator.core.FileUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Fetches the most listened stations for a country from the public
 * Radio Browser community API (the same directory Radio Garden-style
 * apps draw from), with an on-disk cache so reopened panels stay fast
 * and keep working when the device is offline.
 */
public final class RadioBrowserClient {
    public interface Callback {
        void onResult(List<RadioStation> stations);
        void onError();
    }

    private static final String[] MIRRORS = {
        "https://de1.api.radio-browser.info",
        "https://de2.api.radio-browser.info",
        "https://all.api.radio-browser.info"
    };
    private static final String TAG = "RadioBrowser";
    private static final long CACHE_MAX_AGE_MS = 24L * 60L * 60L * 1000L;
    private static final int MAX_STATIONS = 30;
    private static final String USER_AGENT = "WinlatorFrost/11.2";

    private static final ExecutorService executor = Executors.newSingleThreadExecutor();
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static OkHttpClient client;

    private RadioBrowserClient() {}

    public static void loadStations(Context context, String countryCode, Callback callback) {
        final Context appContext = context.getApplicationContext();
        final String code = countryCode.toUpperCase(Locale.ROOT);
        executor.execute(() -> {
            CachedStations cached = readCache(appContext, code);
            if (!hasNetwork(appContext)) {
                if (cached != null) postResult(callback, cached.stations);
                else mainHandler.post(callback::onError);
                return;
            }
            if (cached != null && System.currentTimeMillis() - cached.fetchedAt < CACHE_MAX_AGE_MS) {
                postResult(callback, cached.stations);
                return;
            }

            List<RadioStation> fetched = fetch(code);
            if (fetched != null) {
                writeCache(appContext, code, fetched);
                postResult(callback, fetched);
            }
            else if (cached != null) {
                postResult(callback, cached.stations);
            }
            else {
                mainHandler.post(callback::onError);
            }
        });
    }

    private static List<RadioStation> fetch(String countryCode) {
        boolean anyResponse = false;
        for (String mirror : MIRRORS) {
            String url = mirror + "/json/stations/search?countrycode=" + countryCode
                + "&hidebroken=true&order=clickcount&reverse=true&limit=" + MAX_STATIONS;
            Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .build();

            try (Response response = getClient().newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) continue;
                anyResponse = true;
                JSONArray array = new JSONArray(response.body().string());
                ArrayList<RadioStation> stations = new ArrayList<>();
                HashSet<String> seenUrls = new HashSet<>();
                for (int i = 0; i < array.length() && stations.size() < MAX_STATIONS; i++) {
                    JSONObject object = array.optJSONObject(i);
                    if (object == null) continue;
                    String name = object.optString("name", "").trim();
                    String streamUrl = object.optString("url_resolved", "").trim();
                    if (streamUrl.isEmpty()) streamUrl = object.optString("url", "").trim();
                    if (name.isEmpty() || streamUrl.isEmpty() || !seenUrls.add(streamUrl)) continue;
                    stations.add(new RadioStation(name, streamUrl, true, countryCode));
                }
                return stations;
            }
            catch (Exception e) {
                Log.w(TAG, "Radio Browser mirror failed: " + mirror, e);
            }
        }
        return anyResponse ? new ArrayList<>() : null;
    }

    private static synchronized OkHttpClient getClient() {
        if (client == null) {
            client = new OkHttpClient.Builder()
                .connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build();
        }
        return client;
    }

    private static void postResult(Callback callback, List<RadioStation> stations) {
        ArrayList<RadioStation> copy = new ArrayList<>(stations);
        mainHandler.post(() -> callback.onResult(copy));
    }

    public static List<RadioStation> getCachedStations(Context context, String countryCode) {
        CachedStations cached = readCache(context.getApplicationContext(),
            countryCode.toUpperCase(Locale.ROOT));
        return cached != null ? new ArrayList<>(cached.stations) : new ArrayList<>();
    }

    private static File cacheFile(Context context, String countryCode) {
        File dir = new File(context.getFilesDir(), "music_radio");
        if (!dir.isDirectory() && !dir.mkdirs()) return null;
        return new File(dir, countryCode + ".json");
    }

    private static boolean hasNetwork(Context context) {
        ConnectivityManager manager = (ConnectivityManager)context.getSystemService(
            Context.CONNECTIVITY_SERVICE);
        if (manager == null) return true;
        Network network = manager.getActiveNetwork();
        if (network == null) return false;
        NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
        return capabilities != null
            && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    private static CachedStations readCache(Context context, String countryCode) {
        File file = cacheFile(context, countryCode);
        if (file == null || !file.isFile()) return null;
        try {
            String raw = FileUtils.readString(file);
            if (raw == null || raw.isEmpty()) return null;
            JSONObject root = new JSONObject(raw);
            JSONArray array = root.optJSONArray("stations");
            if (array == null) return null;
            ArrayList<RadioStation> stations = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object == null) continue;
                String name = object.optString("name", "").trim();
                String url = object.optString("url", "").trim();
                if (name.isEmpty() || url.isEmpty()) continue;
                stations.add(new RadioStation(name, url, true, countryCode));
            }
            return new CachedStations(stations, root.optLong("fetchedAt", 0L));
        }
        catch (Exception ignored) {
            return null;
        }
    }

    private static void writeCache(Context context, String countryCode, List<RadioStation> stations) {
        File file = cacheFile(context, countryCode);
        if (file == null) return;
        try {
            JSONArray array = new JSONArray();
            for (RadioStation station : stations) {
                JSONObject object = new JSONObject();
                object.put("name", station.name);
                object.put("url", station.url);
                array.put(object);
            }
            JSONObject root = new JSONObject();
            root.put("fetchedAt", System.currentTimeMillis());
            root.put("stations", array);
            FileUtils.writeString(file, root.toString());
        }
        catch (Exception ignored) {}
    }

    private static class CachedStations {
        final List<RadioStation> stations;
        final long fetchedAt;

        CachedStations(List<RadioStation> stations, long fetchedAt) {
            this.stations = stations;
            this.fetchedAt = fetchedAt;
        }
    }
}
