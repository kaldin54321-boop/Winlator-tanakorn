package com.winlator.music;

import android.graphics.Rect;
import android.graphics.Typeface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.winlator.R;
import com.winlator.XServerDisplayActivity;
import com.winlator.contentdialog.ContentDialog;
import com.winlator.core.AppUtils;
import com.winlator.core.UnitUtils;
import com.winlator.ui.theme.AppThemeState;

import java.util.List;

public class RadioStationListDialog extends ContentDialog {
    private final XServerDisplayActivity activity;
    private final MusicPlaybackManager manager;
    private final RadioStationCatalog catalog;
    private final LinearLayout list;

    private final RadioStationCatalog.Listener catalogListener = this::rebuild;

    public RadioStationListDialog(XServerDisplayActivity activity, RadioStationCatalog catalog) {
        super(activity, R.layout.radio_station_dialog);
        this.activity = activity;
        this.manager = MusicPlaybackManager.get(activity);
        this.catalog = catalog;

        setTitle(R.string.radio_stations);
        setIcon(R.drawable.icon_radio);
        setConfirmVisible(false);
        setCancelText(R.string.ok);

        list = findViewById(R.id.LLRadioStations);
        getContentView().setMinimumWidth((int)UnitUtils.dpToPx(320));

        ScrollView scroll = findViewById(R.id.SVRadioStations);
        ViewGroup.LayoutParams params = scroll.getLayoutParams();
        params.height = (int)(activity.getResources().getDisplayMetrics().heightPixels * 0.5f);
        scroll.setLayoutParams(params);

        setOnDismissListener(dialog -> catalog.removeListener(catalogListener));
    }

    @Override
    public void show() {
        catalog.addListener(catalogListener);
        catalog.ensureLoaded();
        rebuild();
        super.show();
    }

    private void rebuild() {
        if (list == null) return;
        list.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(activity);

        List<RadioStation> combined = catalog.getCombinedStations();
        List<RadioStation> custom = catalog.getCustomStations();
        List<RadioStation> builtIn = catalog.getBuiltInStations();
        int currentIndex = manager.getMode() == MusicPlaybackManager.MODE_RADIO
            ? manager.getRadioIndex() : -1;

        addHeader(inflater, activity.getString(R.string.custom_radio_stations));
        if (custom.isEmpty()) {
            addInfo(inflater, activity.getString(R.string.no_items_to_display));
        }
        else {
            for (RadioStation station : custom) addStationRow(inflater, combined, station, currentIndex);
        }

        String countryName = catalog.getCountryName();
        addHeader(inflater, countryName.isEmpty()
            ? activity.getString(R.string.built_in_radio)
            : activity.getString(R.string.built_in_stations_country, countryName));

        if (catalog.isLoading()) {
            addInfo(inflater, activity.getString(R.string.loading_radio_stations));
        }
        if (catalog.isFailed()) {
            TextView error = addInfo(inflater, activity.getString(R.string.unable_to_load_radio_stations));
            error.setTextColor(AppUtils.getThemeColor(activity, R.attr.colorAccent));
            error.setOnClickListener(v -> catalog.reload());
        }
        if (builtIn.isEmpty()) {
            if (!catalog.isLoading() && !catalog.isFailed()) {
                addInfo(inflater, activity.getString(R.string.no_items_to_display));
            }
        }
        else {
            for (RadioStation station : builtIn) addStationRow(inflater, combined, station, currentIndex);
        }
    }

    private void addHeader(LayoutInflater inflater, String text) {
        TextView header = (TextView)inflater.inflate(R.layout.music_radio_header, list, false);
        header.setText(text);
        header.setTextColor(AppThemeState.getCurrentAccentArgb());
        list.addView(header);
    }

    private TextView addInfo(LayoutInflater inflater, String text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextColor(AppThemeState.getCurrentOnSurfaceVariantArgb());
        view.setTextSize(13);
        int padding = (int)UnitUtils.dpToPx(6);
        view.setPadding(padding, padding, padding, padding);
        list.addView(view);
        return view;
    }

    private void addStationRow(LayoutInflater inflater, List<RadioStation> combined,
                               RadioStation station, int currentIndex) {
        int index = indexOf(combined, station.url);
        if (index < 0) return;

        LinearLayout row = (LinearLayout)inflater.inflate(
            R.layout.music_radio_station_item, list, false);
        TextView name = row.findViewById(R.id.TVStationName);
        name.setText(station.name);

        boolean current = index == currentIndex;
        name.setTextColor(current
            ? AppThemeState.getCurrentAccentArgb()
            : AppThemeState.getCurrentOnSurfaceArgb());
        name.setTypeface(null, current ? Typeface.BOLD : Typeface.NORMAL);

        row.setTag(index);
        row.setOnClickListener(v -> {
            Object tag = v.getTag();
            if (tag instanceof Integer) {
                manager.playRadioAt((Integer)tag);
                dismiss();
            }
        });
        list.addView(row);

        if (current) {
            row.post(() -> row.requestRectangleOnScreen(
                new Rect(0, 0, row.getWidth(), row.getHeight())));
        }
    }

    private static int indexOf(List<RadioStation> stations, String url) {
        for (int i = 0; i < stations.size(); i++) {
            if (stations.get(i).url.equals(url)) return i;
        }
        return -1;
    }
}
