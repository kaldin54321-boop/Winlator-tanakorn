package com.winlator.music;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Shared source of radio stations for the player tab and the station
 * picker: custom streams first, then the built-in stations for the
 * selected country. The combined (deduplicated) list is what the
 * playback manager indexes, so both UIs always agree on station order.
 */
public final class RadioStationCatalog {
    public interface Listener {
        void onRadioStationsChanged();
    }

    private final Context context;
    private final MusicPlaybackManager manager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final ArrayList<RadioStation> customStations = new ArrayList<>();
    private final ArrayList<RadioStation> builtInStations = new ArrayList<>();

    private String countryCode;
    private boolean loaded;
    private boolean loading;
    private boolean failed;
    private int fetchGeneration;

    public RadioStationCatalog(Context context, MusicPlaybackManager manager) {
        this.context = context.getApplicationContext();
        this.manager = manager;
    }

    public void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public void ensureLoaded() {
        if (!loaded) reload();
    }

    public void reload() {
        loaded = true;
        loading = true;
        failed = false;

        customStations.clear();
        customStations.addAll(RadioStationStore.getStations(context));

        String newCountryCode = CountryUtils.getSelectedCountry(context);
        if (countryCode == null || !countryCode.equals(newCountryCode)) {
            countryCode = newCountryCode;
            builtInStations.clear();
        }
        if (builtInStations.isEmpty()) {
            builtInStations.addAll(RadioBrowserClient.getCachedStations(context, countryCode));
        }
        loading = builtInStations.isEmpty();

        rebuild();
        notifyListeners();

        final int generation = ++fetchGeneration;
        RadioBrowserClient.loadStations(context, countryCode, new RadioBrowserClient.Callback() {
            @Override
            public void onResult(List<RadioStation> stations) {
                if (generation != fetchGeneration) return;
                builtInStations.clear();
                builtInStations.addAll(stations);
                loading = false;
                failed = false;
                rebuild();
                notifyListeners();
            }

            @Override
            public void onError() {
                if (generation != fetchGeneration) return;
                loading = false;
                failed = true;
                notifyListeners();
            }
        });
    }

    public List<RadioStation> getCombinedStations() {
        return manager.getRadioStations();
    }

    public List<RadioStation> getCustomStations() {
        return new ArrayList<>(customStations);
    }

    public List<RadioStation> getBuiltInStations() {
        return new ArrayList<>(builtInStations);
    }

    public boolean isLoading() {
        return loading;
    }

    public boolean isFailed() {
        return failed;
    }

    public String getCountryCode() {
        return countryCode;
    }

    public String getCountryName() {
        return CountryUtils.getCountryName(countryCode);
    }

    private void rebuild() {
        ArrayList<RadioStation> combined = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        for (RadioStation station : customStations) {
            if (seen.add(station.url)) combined.add(station);
        }
        for (RadioStation station : builtInStations) {
            if (seen.add(station.url)) combined.add(station);
        }
        manager.setRadioStations(combined);
    }

    private void notifyListeners() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            for (Listener listener : listeners) listener.onRadioStationsChanged();
        }
        else {
            mainHandler.post(() -> {
                for (Listener listener : listeners) listener.onRadioStationsChanged();
            });
        }
    }
}
