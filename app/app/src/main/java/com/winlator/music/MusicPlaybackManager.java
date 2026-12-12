package com.winlator.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import androidx.preference.PreferenceManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Single playback engine for both the imported local library and radio
 * streams. All state changes happen on the main thread; radio playlist
 * resolution runs on a worker and is guarded by a generation counter so
 * a stale prepare can never start after the user skipped elsewhere.
 */
public final class MusicPlaybackManager {
    private static final String TAG = "MusicPlayback";
    public static final int MODE_NONE = 0;
    public static final int MODE_MUSIC = 1;
    public static final int MODE_RADIO = 2;
    public static final int REPEAT_OFF = 0;
    public static final int REPEAT_ALL = 1;
    public static final int REPEAT_ONE = 2;

    public interface Listener {
        void onPlaybackStateChanged();
        void onPlaybackError(boolean radio);
    }

    private static MusicPlaybackManager instance;

    private final Context context;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Random random = new Random();
    private final AudioManager audioManager;

    private final AudioManager.OnAudioFocusChangeListener focusChangeListener = change -> {
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            mainHandler.post(this::pausePlayback);
        }
    };

    private MediaPlayer player;
    private int generation;
    private boolean prepared;
    private boolean playing;
    private boolean pendingPlay;
    private int mode = MODE_NONE;
    private int repeatMode = REPEAT_OFF;
    private boolean shuffle;

    private ArrayList<MusicTrack> playlist = new ArrayList<>();
    private int trackIndex = -1;
    private ArrayList<RadioStation> radioStations = new ArrayList<>();
    private int radioIndex = -1;
    private RadioStation activeStation;

    private MusicPlaybackManager(Context context) {
        this.context = context;
        this.audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(context);
        repeatMode = preferences.getInt("music_repeat_mode", REPEAT_OFF);
        shuffle = preferences.getBoolean("music_shuffle", false);
        refreshLibrary();
    }

    public static synchronized MusicPlaybackManager get(Context context) {
        if (instance == null) instance = new MusicPlaybackManager(context.getApplicationContext());
        return instance;
    }

    public void addListener(Listener listener) {
        if (listener == null || listeners.contains(listener)) return;
        listeners.add(listener);
        listener.onPlaybackStateChanged();
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public void refreshLibrary() {
        List<MusicTrack> tracks = MusicLibrary.get(context).getTracks();
        String currentUri = getCurrentTrack() != null ? getCurrentTrack().uri : null;
        playlist = new ArrayList<>(tracks);

        if (currentUri != null) {
            trackIndex = indexOfTrack(currentUri);
        }
        if (trackIndex < 0 || trackIndex >= playlist.size()) {
            trackIndex = playlist.isEmpty() ? -1 : 0;
        }
        if (mode == MODE_MUSIC && playlist.isEmpty()) {
            releasePlayer();
            mode = MODE_NONE;
        }
        notifyState();
    }

    public List<MusicTrack> getPlaylist() {
        return new ArrayList<>(playlist);
    }

    public int getPlaylistSize() {
        return playlist.size();
    }

    public MusicTrack getCurrentTrack() {
        if (trackIndex < 0 || trackIndex >= playlist.size()) return null;
        return playlist.get(trackIndex);
    }

    public int getTrackIndex() {
        return trackIndex;
    }

    public List<RadioStation> getRadioStations() {
        return new ArrayList<>(radioStations);
    }

    public int getRadioStationCount() {
        return radioStations.size();
    }

    public RadioStation getCurrentStation() {
        if (radioIndex >= 0 && radioIndex < radioStations.size()) return radioStations.get(radioIndex);
        return activeStation;
    }

    public int getRadioIndex() {
        return radioIndex;
    }

    public void setRadioStations(List<RadioStation> stations) {
        RadioStation current = getCurrentStation();
        radioStations = new ArrayList<>(stations);
        radioIndex = current != null ? indexOfStation(current.url) : -1;
        if (radioIndex < 0 && mode != MODE_RADIO && !radioStations.isEmpty()) radioIndex = 0;
        if (radioIndex >= 0) activeStation = radioStations.get(radioIndex);
        notifyState();
    }

    public int getMode() {
        return mode;
    }

    public boolean isPlaying() {
        return playing;
    }

    public boolean hasMedia() {
        return getCurrentTrack() != null || getCurrentStation() != null || player != null;
    }

    public MusicTrack getCoverTrack() {
        return mode == MODE_MUSIC ? getCurrentTrack() : null;
    }

    public int getRepeatMode() {
        return repeatMode;
    }

    public boolean isShuffle() {
        return shuffle;
    }

    public void toggleShuffle() {
        shuffle = !shuffle;
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putBoolean("music_shuffle", shuffle).apply();
        notifyState();
    }

    public void cycleRepeatMode() {
        repeatMode = (repeatMode + 1) % 3;
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putInt("music_repeat_mode", repeatMode).apply();
        notifyState();
    }

    public void toggleMusicPlayback() {
        if (playlist.isEmpty()) {
            notifyState();
            return;
        }
        if (mode != MODE_MUSIC) {
            mode = MODE_MUSIC;
            if (trackIndex < 0 || trackIndex >= playlist.size()) trackIndex = 0;
            prepareAndPlay(true);
            return;
        }
        if (playing) {
            pausePlayback();
        }
        else if (player != null && prepared) {
            pendingPlay = true;
            startPrepared(generation);
        }
        else {
            if (trackIndex < 0) trackIndex = 0;
            prepareAndPlay(true);
        }
    }

    public void playTrackAt(int index) {
        if (index < 0 || index >= playlist.size()) return;
        mode = MODE_MUSIC;
        trackIndex = index;
        prepareAndPlay(true);
    }

    public void nextMusic() {
        if (playlist.size() <= 1) return;
        mode = MODE_MUSIC;
        if (trackIndex < 0 || trackIndex >= playlist.size()) trackIndex = 0;
        trackIndex = nextManualIndex();
        prepareAndPlay(true);
    }

    public void previousMusic() {
        if (playlist.size() <= 1) return;
        mode = MODE_MUSIC;
        if (trackIndex < 0 || trackIndex >= playlist.size()) trackIndex = 0;
        trackIndex = previousManualIndex();
        prepareAndPlay(true);
    }

    public void toggleRadioPlayback() {
        if (radioStations.isEmpty() && activeStation == null) {
            notifyState();
            return;
        }
        if (mode != MODE_RADIO) {
            mode = MODE_RADIO;
            if (radioIndex < 0 || radioIndex >= radioStations.size()) radioIndex = radioStations.isEmpty() ? -1 : 0;
            prepareAndPlay(true);
            return;
        }
        if (playing) {
            pausePlayback();
        }
        else if (player != null && prepared) {
            pendingPlay = true;
            startPrepared(generation);
        }
        else {
            if (radioIndex < 0 && !radioStations.isEmpty()) radioIndex = 0;
            prepareAndPlay(true);
        }
    }

    public void playRadioAt(int index) {
        if (index < 0 || index >= radioStations.size()) return;
        mode = MODE_RADIO;
        radioIndex = index;
        activeStation = radioStations.get(index);
        prepareAndPlay(true);
    }

    public void nextRadio() {
        if (radioStations.size() <= 1) return;
        mode = MODE_RADIO;
        if (radioIndex < 0 || radioIndex >= radioStations.size()) radioIndex = -1;
        radioIndex = (radioIndex + 1) % radioStations.size();
        prepareAndPlay(true);
    }

    public void previousRadio() {
        if (radioStations.size() <= 1) return;
        mode = MODE_RADIO;
        if (radioIndex < 0 || radioIndex >= radioStations.size()) radioIndex = 0;
        radioIndex = (radioIndex - 1 + radioStations.size()) % radioStations.size();
        prepareAndPlay(true);
    }

    public void pausePlayback() {
        pendingPlay = false;
        // A paused live stream would otherwise keep its HTTP connection,
        // buffering and wake lock alive. Releasing it saves battery and
        // the next play simply reconnects to the station.
        if (mode == MODE_RADIO) {
            releasePlayer();
            abandonFocus();
            notifyState();
            return;
        }
        if (player != null && prepared) {
            try {
                if (playing) player.pause();
            }
            catch (Exception e) {
                Log.w(TAG, "Unable to pause", e);
            }
        }
        playing = false;
        abandonFocus();
        notifyState();
    }

    public void stopAndRelease() {
        releasePlayer();
        mode = MODE_NONE;
        activeStation = null;
        notifyState();
        listeners.clear();
        abandonFocus();
    }

    private void prepareAndPlay(boolean startWhenReady) {
        releasePlayer();
        final int gen = generation;
        pendingPlay = startWhenReady;

        if (mode == MODE_MUSIC) {
            MusicTrack track = getCurrentTrack();
            if (track == null) {
                notifyState();
                return;
            }
            MediaPlayer mediaPlayer = null;
            try {
                mediaPlayer = createMediaPlayer(gen, false);
                mediaPlayer.setDataSource(context, Uri.parse(track.uri));
                player = mediaPlayer;
                notifyState();
                mediaPlayer.prepareAsync();
            }
            catch (Exception e) {
                if (player != mediaPlayer) releaseQuietly(mediaPlayer);
                Log.w(TAG, "Unable to prepare track " + track.uri, e);
                handleError(false);
            }
        }
        else if (mode == MODE_RADIO) {
            RadioStation station = getCurrentStation();
            if (station == null) {
                notifyState();
                return;
            }
            activeStation = station;
            final String stationUrl = station.url;
            notifyState();
            executor.execute(() -> {
                String resolved = RadioStreamResolver.resolve(stationUrl);
                mainHandler.post(() -> {
                    if (gen != generation) return;
                    MediaPlayer mediaPlayer = null;
                    try {
                        mediaPlayer = createMediaPlayer(gen, true);
                        mediaPlayer.setDataSource(resolved);
                        player = mediaPlayer;
                        notifyState();
                        mediaPlayer.prepareAsync();
                    }
                    catch (Exception e) {
                        if (player != mediaPlayer) releaseQuietly(mediaPlayer);
                        Log.w(TAG, "Unable to prepare radio " + resolved, e);
                        handleError(true);
                    }
                });
            });
        }
        else {
            notifyState();
        }
    }

    private MediaPlayer createMediaPlayer(final int gen, final boolean radio) {
        MediaPlayer mediaPlayer = new MediaPlayer();
        mediaPlayer.setAudioAttributes(new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build());
        try {
            mediaPlayer.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK);
        }
        catch (Exception ignored) {}

        mediaPlayer.setOnPreparedListener(mp -> {
            if (gen != generation) return;
            prepared = true;
            if (pendingPlay) startPrepared(gen);
            else notifyState();
        });
        mediaPlayer.setOnCompletionListener(mp -> {
            if (gen == generation) handleCompletion();
        });
        mediaPlayer.setOnErrorListener((mp, what, extra) -> {
            if (gen == generation) handleError(radio);
            return true;
        });
        return mediaPlayer;
    }

    private void startPrepared(int gen) {
        if (player == null || gen != generation) return;
        try {
            requestFocus();
            player.start();
            playing = true;
            pendingPlay = false;
            notifyState();
        }
        catch (Exception e) {
            Log.w(TAG, "Unable to start playback", e);
            handleError(mode == MODE_RADIO);
        }
    }

    private void handleCompletion() {
        if (mode == MODE_MUSIC) {
            if (repeatMode == REPEAT_ONE) {
                prepareAndPlay(true);
                return;
            }
            int next = nextAutomaticIndex();
            if (next < 0) {
                playing = false;
                prepared = false;
                notifyState();
                return;
            }
            trackIndex = next;
            prepareAndPlay(true);
        }
        else if (mode == MODE_RADIO) {
            if (radioStations.size() > 1) {
                radioIndex = (radioIndex + 1) % radioStations.size();
                prepareAndPlay(true);
            }
            else {
                releasePlayer();
                notifyState();
            }
        }
    }

    private void handleError(boolean radio) {
        if (radio && activeStation != null) RadioStreamResolver.invalidate(activeStation.url);
        releasePlayer();
        notifyError(radio);
        notifyState();
    }

    private int nextAutomaticIndex() {
        int count = playlist.size();
        if (count == 0) return -1;
        if (count == 1) return repeatMode == REPEAT_ALL || repeatMode == REPEAT_ONE ? 0 : -1;
        if (shuffle) return randomOtherIndex();
        int next = trackIndex + 1;
        if (next < count) return next;
        return repeatMode == REPEAT_ALL ? 0 : -1;
    }

    private int nextManualIndex() {
        if (shuffle && playlist.size() > 1) return randomOtherIndex();
        return (trackIndex + 1) % playlist.size();
    }

    private int previousManualIndex() {
        if (shuffle && playlist.size() > 1) return randomOtherIndex();
        return (trackIndex - 1 + playlist.size()) % playlist.size();
    }

    private int randomOtherIndex() {
        int count = playlist.size();
        if (count <= 1) return trackIndex;
        int next = trackIndex;
        while (next == trackIndex) next = random.nextInt(count);
        return next;
    }

    private int indexOfTrack(String uri) {
        for (int i = 0; i < playlist.size(); i++) {
            if (playlist.get(i).uri.equals(uri)) return i;
        }
        return -1;
    }

    private int indexOfStation(String url) {
        for (int i = 0; i < radioStations.size(); i++) {
            if (radioStations.get(i).url.equals(url)) return i;
        }
        return -1;
    }

    private void releasePlayer() {
        generation++;
        pendingPlay = false;
        releaseQuietly(player);
        player = null;
        prepared = false;
        playing = false;
    }

    private static void releaseQuietly(MediaPlayer mediaPlayer) {
        if (mediaPlayer == null) return;
        try {
            mediaPlayer.reset();
        }
        catch (Exception ignored) {}
        try {
            mediaPlayer.release();
        }
        catch (Exception ignored) {}
    }

    private void requestFocus() {
        if (audioManager == null) return;
        try {
            audioManager.requestAudioFocus(focusChangeListener,
                AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        }
        catch (Exception ignored) {}
    }

    private void abandonFocus() {
        if (audioManager == null) return;
        try {
            audioManager.abandonAudioFocus(focusChangeListener);
        }
        catch (Exception ignored) {}
    }

    private void notifyState() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            for (Listener listener : listeners) listener.onPlaybackStateChanged();
        }
        else {
            mainHandler.post(() -> {
                for (Listener listener : listeners) listener.onPlaybackStateChanged();
            });
        }
    }

    private void notifyError(boolean radio) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            for (Listener listener : listeners) listener.onPlaybackError(radio);
        }
        else {
            mainHandler.post(() -> {
                for (Listener listener : listeners) listener.onPlaybackError(radio);
            });
        }
    }
}
