package com.winlator.music;

import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.preference.PreferenceManager;

import com.winlator.R;
import com.winlator.XServerDisplayActivity;
import com.winlator.core.AppUtils;
import com.winlator.core.UnitUtils;
import com.winlator.math.Mathf;
import com.winlator.ui.theme.AppThemeState;

public class MusicPlayerView extends FrameLayout {
    private final XServerDisplayActivity activity;
    private MusicPlaybackManager manager;
    private final SharedPreferences preferences;
    private final RadioStationCatalog radioCatalog;
    private Runnable hideCallback;

    private final ImageView ivAlbumArt;
    private final TextView tvTrackTitle;
    private final TextView tvTrackArtist;
    private final TextView tvRadioStation;
    private final TextView tvTabMusic;
    private final TextView tvTabRadio;
    private final LinearLayout llMusicTab;
    private final LinearLayout llRadioTab;
    private final ImageButton ibPlaylist;
    private final ImageButton ibShuffle;
    private final ImageButton ibPrevious;
    private final ImageButton ibPlayPause;
    private final ImageButton ibNext;
    private final ImageButton ibRepeat;
    private final ImageButton ibRadioPrevious;
    private final ImageButton ibRadioPlayPause;
    private final ImageButton ibRadioNext;

    private boolean attached;
    private String displayedCoverKey;
    private boolean restoreSavedPosition = true;
    private float lastX;
    private float lastY;
    private float initialX;
    private float initialY;
    private float initialTouchX;
    private float initialTouchY;
    private boolean dragging;

    private final RadioStationCatalog.Listener radioCatalogListener = this::updateUi;

    private final MusicPlaybackManager.Listener playbackListener = new MusicPlaybackManager.Listener() {
        @Override
        public void onPlaybackStateChanged() {
            updateUi();
        }

        @Override
        public void onPlaybackError(boolean radio) {
            if (attached) {
                AppUtils.showToast(activity, radio ? R.string.radio_playback_error : R.string.music_playback_error);
            }
        }
    };

    public MusicPlayerView(XServerDisplayActivity activity) {
        super(activity);
        this.activity = activity;
        this.manager = MusicPlaybackManager.get(activity);
        this.radioCatalog = new RadioStationCatalog(activity, manager);
        this.preferences = PreferenceManager.getDefaultSharedPreferences(activity);

        LayoutInflater.from(activity).inflate(R.layout.music_player_view, this, true);

        ivAlbumArt = findViewById(R.id.IVAlbumArt);
        tvTrackTitle = findViewById(R.id.TVTrackTitle);
        tvTrackArtist = findViewById(R.id.TVTrackArtist);
        tvRadioStation = findViewById(R.id.TVRadioStation);
        tvTabMusic = findViewById(R.id.TVTabMusic);
        tvTabRadio = findViewById(R.id.TVTabRadio);
        llMusicTab = findViewById(R.id.LLMusicTab);
        llRadioTab = findViewById(R.id.LLRadioTab);
        ibPlaylist = findViewById(R.id.IBPlaylist);
        ibShuffle = findViewById(R.id.IBShuffle);
        ibPrevious = findViewById(R.id.IBPrevious);
        ibPlayPause = findViewById(R.id.IBPlayPause);
        ibNext = findViewById(R.id.IBNext);
        ibRepeat = findViewById(R.id.IBRepeat);
        ibRadioPrevious = findViewById(R.id.IBRadioPrevious);
        ibRadioPlayPause = findViewById(R.id.IBRadioPlayPause);
        ibRadioNext = findViewById(R.id.IBRadioNext);
        applyTheme();

        findViewById(R.id.BTHide).setOnClickListener(v -> {
            if (hideCallback != null) hideCallback.run();
        });

        tvTabMusic.setOnClickListener(v -> showTab(0));
        tvTabRadio.setOnClickListener(v -> showTab(1));

        ibPlayPause.setOnClickListener(v -> {
            if (manager.getPlaylistSize() == 0) {
                AppUtils.showToast(activity, R.string.no_music_imported);
            }
            else {
                manager.toggleMusicPlayback();
            }
        });
        ibPrevious.setOnClickListener(v -> manager.previousMusic());
        ibNext.setOnClickListener(v -> manager.nextMusic());
        ibShuffle.setOnClickListener(v -> manager.toggleShuffle());
        ibRepeat.setOnClickListener(v -> manager.cycleRepeatMode());
        ibPlaylist.setOnClickListener(v -> (new MusicPlaylistDialog(activity)).show());

        ibRadioPlayPause.setOnClickListener(v -> {
            if (manager.getRadioStationCount() == 0) {
                AppUtils.showToast(activity, R.string.no_radio_stations);
            }
            else {
                manager.toggleRadioPlayback();
            }
        });
        ibRadioPrevious.setOnClickListener(v -> manager.previousRadio());
        ibRadioNext.setOnClickListener(v -> manager.nextRadio());
        findViewById(R.id.BTBrowseStations).setOnClickListener(
            v -> (new RadioStationListDialog(activity, radioCatalog)).show());

        setupDragHandle();
        updateUi();
    }

    public void setHideCallback(Runnable hideCallback) {
        this.hideCallback = hideCallback;
    }

    private void setupDragHandle() {
        View handle = findViewById(R.id.BTMove);
        handle.setOnTouchListener((v, event) -> {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                    initialX = getX();
                    initialY = getY();
                    initialTouchX = event.getRawX();
                    initialTouchY = event.getRawY();
                    dragging = true;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (dragging) {
                        movePanel(initialX + (event.getRawX() - initialTouchX),
                            initialY + (event.getRawY() - initialTouchY));
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.getParent().requestDisallowInterceptTouchEvent(false);
                    if (dragging) {
                        dragging = false;
                        preferences.edit()
                            .putString("music_player_layout", ((int)lastX) + "|" + ((int)lastY))
                            .apply();
                        return true;
                    }
                    break;
            }
            return false;
        });
    }

    private void movePanel(float x, float y) {
        ViewGroup parent = (ViewGroup)getParent();
        if (parent == null) return;
        int padding = (int)UnitUtils.dpToPx(8);
        int width = getWidth();
        int height = getHeight();
        int parentWidth = parent.getWidth();
        int parentHeight = parent.getHeight();
        if (width == 0 || height == 0) return;
        x = Mathf.clamp(x, padding, Math.max(padding, parentWidth - padding - width));
        y = Mathf.clamp(y, padding, Math.max(padding, parentHeight - padding - height));
        setX(x);
        setY(y);
        lastX = x;
        lastY = y;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        manager.addListener(playbackListener);
        radioCatalog.addListener(radioCatalogListener);
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        manager.removeListener(playbackListener);
        radioCatalog.removeListener(radioCatalogListener);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (restoreSavedPosition) {
            restoreSavedPosition = false;
            float x = 1e6f;
            float y = 1e6f;
            String saved = preferences.getString("music_player_layout", null);
            if (saved != null) {
                try {
                    String[] parts = saved.split("\\|");
                    x = Float.parseFloat(parts[0]);
                    y = Float.parseFloat(parts[1]);
                }
                catch (Exception ignored) {}
            }
            movePanel(x, y);
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        try {
            int maxWidth = (int)(getResources().getDisplayMetrics().widthPixels * 0.92f);
            int maxHeight = (int)(getResources().getDisplayMetrics().heightPixels * 0.85f);
            int widthMode = MeasureSpec.getMode(widthMeasureSpec);
            int widthSize = MeasureSpec.getSize(widthMeasureSpec);
            int heightMode = MeasureSpec.getMode(heightMeasureSpec);
            int heightSize = MeasureSpec.getSize(heightMeasureSpec);
            if (widthMode == MeasureSpec.UNSPECIFIED || widthSize > maxWidth) {
                widthMeasureSpec = MeasureSpec.makeMeasureSpec(maxWidth, MeasureSpec.AT_MOST);
            }
            if (heightMode == MeasureSpec.UNSPECIFIED || heightSize > maxHeight) {
                heightMeasureSpec = MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST);
            }
        }
        catch (Exception ignored) {}
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    /** Syncs panel surface, text and transport icon colours with the live app theme. */
    private void applyTheme() {
        AppThemeState.init(activity.getApplicationContext());
        float density = getResources().getDisplayMetrics().density;
        int onSurface = AppThemeState.getCurrentOnSurfaceArgb();
        int onSurfaceVariant = AppThemeState.getCurrentOnSurfaceVariantArgb();

        View panel = findViewById(R.id.SVPanel);
        if (panel != null) {
            GradientDrawable background = new GradientDrawable();
            background.setShape(GradientDrawable.RECTANGLE);
            background.setCornerRadius(18 * density);
            background.setColor(AppThemeState.getCurrentSurfaceArgb());
            background.setStroke((int)(1 * density), AppThemeState.getCurrentOutlineVariantArgb());
            panel.setBackground(background);
        }

        applyTextColors(this, onSurface, onSurfaceVariant);
        ColorStateList headerTint = android.content.res.ColorStateList.valueOf(AppThemeState.getCurrentAccentArgb());
        View moveButton = findViewById(R.id.BTMove);
        if (moveButton instanceof ImageButton) ((ImageButton)moveButton).setImageTintList(headerTint);
        View hideButton = findViewById(R.id.BTHide);
        if (hideButton instanceof ImageButton) ((ImageButton)hideButton).setImageTintList(headerTint);
        // Initial tab state comes from the layout's hardcoded colours; sync
        // it with the theme (Music tab selected by default).
        int inactive = Color.argb(179, Color.red(onSurface), Color.green(onSurface), Color.blue(onSurface));
        tvTabMusic.setTextColor(AppThemeState.getCurrentAccentArgb());
        tvTabMusic.setTypeface(null, Typeface.BOLD);
        tvTabRadio.setTextColor(inactive);
        tvTabRadio.setTypeface(null, Typeface.NORMAL);
        android.content.res.ColorStateList tint = android.content.res.ColorStateList.valueOf(onSurface);
        for (ImageButton button : new ImageButton[]{ibPlaylist, ibPrevious, ibPlayPause, ibNext,
                ibRadioPrevious, ibRadioPlayPause, ibRadioNext}) {
            if (button != null) button.setImageTintList(tint);
        }
    }

    private void applyTextColors(View view, int onSurface, int onSurfaceVariant) {
        if (view instanceof TextView) {
            int id = view.getId();
            if (id == R.id.TVTabMusic || id == R.id.TVTabRadio) return;
            ((TextView)view).setTextColor(id == R.id.TVTrackArtist || id == R.id.TVRadioStation
                ? onSurfaceVariant : onSurface);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)view;
            for (int i = 0; i < group.getChildCount(); i++) applyTextColors(group.getChildAt(i), onSurface, onSurfaceVariant);
        }
    }

    private void showTab(int tab) {
        llMusicTab.setVisibility(tab == 0 ? VISIBLE : GONE);
        llRadioTab.setVisibility(tab == 1 ? VISIBLE : GONE);
        int accent = AppThemeState.getCurrentAccentArgb();
        int onSurface = AppThemeState.getCurrentOnSurfaceArgb();
        int inactive = Color.argb(179, Color.red(onSurface), Color.green(onSurface), Color.blue(onSurface));
        tvTabMusic.setTextColor(tab == 0 ? accent : inactive);
        tvTabRadio.setTextColor(tab == 1 ? accent : inactive);
        tvTabMusic.setTypeface(null, tab == 0 ? Typeface.BOLD : Typeface.NORMAL);
        tvTabRadio.setTypeface(null, tab == 1 ? Typeface.BOLD : Typeface.NORMAL);
        if (tab == 1) radioCatalog.ensureLoaded();
        updateUi();
    }

    private void updateUi() {
        if (!isAttachedToWindow()) return;
        int accent = AppThemeState.getCurrentAccentArgb();

        MusicTrack track = manager.getCurrentTrack();
        int playlistSize = manager.getPlaylistSize();
        boolean musicPlaying = manager.getMode() == MusicPlaybackManager.MODE_MUSIC && manager.isPlaying();

        if (track != null) {
            tvTrackTitle.setText(track.title);
            tvTrackArtist.setText(track.artist);
            tvTrackArtist.setVisibility(track.artist.isEmpty() ? GONE : VISIBLE);
        }
        else {
            tvTrackTitle.setText(R.string.no_music_imported);
            tvTrackArtist.setText("");
            tvTrackArtist.setVisibility(GONE);
        }

        String coverKey = track != null ? track.uri : null;
        if (coverKey == null ? displayedCoverKey != null : !coverKey.equals(displayedCoverKey)) {
            displayedCoverKey = coverKey;
            if (track != null) {
                Bitmap cover = MusicArtwork.getSquareCover(activity, track,
                    (int)UnitUtils.dpToPx(84), (int)UnitUtils.dpToPx(14));
                if (cover != null) ivAlbumArt.setImageBitmap(cover);
                else ivAlbumArt.setImageResource(MusicArtwork.getDefaultSquareCoverResource());
            }
            else {
                ivAlbumArt.setImageResource(MusicArtwork.getDefaultSquareCoverResource());
            }
        }

        ibPlayPause.setImageResource(musicPlaying ? R.drawable.icon_pause : R.drawable.icon_play);
        ibPlayPause.setContentDescription(activity.getString(musicPlaying ? R.string.pause : R.string.play));
        setEnabledState(ibPrevious, playlistSize > 1);
        setEnabledState(ibNext, playlistSize > 1);
        ibPlaylist.setEnabled(playlistSize > 0);
        ibPlaylist.setAlpha(playlistSize > 0 ? 1f : 0.4f);

        setIconActive(ibShuffle, manager.isShuffle(), accent);
        updateRepeatIcon(accent);

        int radioCount = manager.getRadioStationCount();
        ibRadioPlayPause.setImageResource(manager.getMode() == MusicPlaybackManager.MODE_RADIO && manager.isPlaying()
            ? R.drawable.icon_pause : R.drawable.icon_play);
        ibRadioPlayPause.setContentDescription(activity.getString(
            manager.getMode() == MusicPlaybackManager.MODE_RADIO && manager.isPlaying()
                ? R.string.pause : R.string.play));
        setEnabledState(ibRadioPrevious, radioCount > 1);
        setEnabledState(ibRadioNext, radioCount > 1);

        RadioStation station = manager.getCurrentStation();
        tvRadioStation.setText(station != null
            ? station.name
            : activity.getString(R.string.select_radio_station));
    }

    private void updateRepeatIcon(int accent) {
        int repeatMode = manager.getRepeatMode();
        if (repeatMode == MusicPlaybackManager.REPEAT_ONE) {
            ibRepeat.setImageResource(R.drawable.icon_repeat_one);
            ibRepeat.setContentDescription(activity.getString(R.string.repeat_one));
            ibRepeat.setColorFilter(accent);
        }
        else if (repeatMode == MusicPlaybackManager.REPEAT_ALL) {
            ibRepeat.setImageResource(R.drawable.icon_repeat);
            ibRepeat.setContentDescription(activity.getString(R.string.repeat_all));
            ibRepeat.setColorFilter(accent);
        }
        else {
            ibRepeat.setImageResource(R.drawable.icon_repeat);
            ibRepeat.setContentDescription(activity.getString(R.string.repeat_off));
            ibRepeat.setColorFilter(AppThemeState.getCurrentOnSurfaceArgb());
        }
    }

    private void setEnabledState(View view, boolean enabled) {
        view.setEnabled(enabled);
        view.setAlpha(enabled ? 1f : 0.35f);
    }

    private void setIconActive(ImageButton button, boolean active, int accent) {
        button.setColorFilter(active ? accent : AppThemeState.getCurrentOnSurfaceArgb());
        button.setAlpha(active ? 1f : 0.75f);
    }
}
