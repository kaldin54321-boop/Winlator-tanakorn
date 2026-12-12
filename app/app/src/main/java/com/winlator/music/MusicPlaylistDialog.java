package com.winlator.music;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import com.winlator.R;
import com.winlator.XServerDisplayActivity;
import com.winlator.contentdialog.ContentDialog;
import com.winlator.core.UnitUtils;
import com.winlator.ui.theme.AppThemeState;

import java.util.List;

public class MusicPlaylistDialog extends ContentDialog {
    private MusicPlaybackManager manager;
    private MusicPlaylistAdapter adapter;

    private final MusicPlaybackManager.Listener playbackListener = new MusicPlaybackManager.Listener() {
        @Override
        public void onPlaybackStateChanged() {
            if (adapter != null) adapter.notifyDataSetChanged();
        }

        @Override
        public void onPlaybackError(boolean radio) {}
    };

    public MusicPlaylistDialog(XServerDisplayActivity activity) {
        super(activity, R.layout.music_playlist_dialog);
        setTitle(R.string.playlist);
        setIcon(R.drawable.icon_playlist);
        setConfirmVisible(false);
        setCancelText(R.string.ok);

        manager = MusicPlaybackManager.get(activity);
        List<MusicTrack> tracks = manager.getPlaylist();
        ListView listView = findViewById(R.id.LVPlaylist);
        TextView empty = findViewById(R.id.TVPlaylistEmpty);

        if (tracks.isEmpty()) {
            listView.setVisibility(View.GONE);
            empty.setVisibility(View.VISIBLE);
            adapter = null;
        }
        else {
            adapter = new MusicPlaylistAdapter(activity, tracks);
            listView.setAdapter(adapter);
            listView.setOnItemClickListener((parent, view, position, id) -> {
                manager.playTrackAt(position);
                dismiss();
            });
        }

        setOnDismissListener(dialog -> {
            manager.removeListener(playbackListener);
            if (adapter != null) adapter.stopAnimation();
        });
    }

    @Override
    public void show() {
        manager.addListener(playbackListener);
        super.show();
    }

    @Override
    protected void onStop() {
        if (adapter != null) adapter.pauseAnimation();
        super.onStop();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    private class MusicPlaylistAdapter extends BaseAdapter {
        private final Context context;
        private final List<MusicTrack> tracks;
        private final int coverSize;
        private DiscSpinner spinner;
        private View spinnerCover;

        MusicPlaylistAdapter(Context context, List<MusicTrack> tracks) {
            this.context = context;
            this.tracks = tracks;
            this.coverSize = (int)UnitUtils.dpToPx(48);
        }

        @Override
        public int getCount() {
            return tracks.size();
        }

        @Override
        public Object getItem(int position) {
            return tracks.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View view = convertView;
            if (view == null) {
                view = LayoutInflater.from(context).inflate(R.layout.music_playlist_item, parent, false);
            }

            MusicTrack track = tracks.get(position);
            ImageView cover = view.findViewById(R.id.IVPlaylistCover);
            TextView title = view.findViewById(R.id.TVPlaylistTitle);
            TextView artist = view.findViewById(R.id.TVPlaylistArtist);

            Bitmap art = MusicArtwork.getCover(context, track, coverSize);
            if (art != null) cover.setImageBitmap(art);
            else cover.setImageResource(MusicArtwork.getDefaultCoverResource());

            title.setText(track.title);
            boolean isCurrentTrack = manager.getMode() == MusicPlaybackManager.MODE_MUSIC
                && manager.getCurrentTrack() != null
                && manager.getCurrentTrack().uri.equals(track.uri);
            title.setTextColor(isCurrentTrack
                ? AppThemeState.getCurrentAccentArgb()
                : AppThemeState.getCurrentOnSurfaceArgb());
            artist.setTextColor(AppThemeState.getCurrentOnSurfaceVariantArgb());
            artist.setText(track.artist);
            artist.setVisibility(track.artist.isEmpty() ? View.GONE : View.VISIBLE);

            boolean current = manager.getMode() == MusicPlaybackManager.MODE_MUSIC
                && manager.getCurrentTrack() != null
                && manager.getCurrentTrack().uri.equals(track.uri);
            boolean spinning = current && manager.isPlaying();

            if (!spinning && spinner != null && spinnerCover == cover) {
                spinner.release();
                spinner = null;
                spinnerCover = null;
            }
            if (spinning) {
                if (spinner == null || spinnerCover != cover) {
                    if (spinner != null) spinner.release();
                    spinner = new DiscSpinner(cover);
                    spinnerCover = cover;
                }
                spinner.setSpinning(true);
            }
            else {
                cover.setRotation(0f);
            }
            return view;
        }

        void pauseAnimation() {
            if (spinner != null) spinner.setSpinning(false);
        }

        void stopAnimation() {
            if (spinner != null) {
                spinner.release();
                spinner = null;
                spinnerCover = null;
            }
        }
    }
}
