package com.winlator.music;

import android.content.Context;
import android.net.Uri;
import android.widget.EditText;

import com.winlator.R;
import com.winlator.contentdialog.ContentDialog;
import com.winlator.core.AppUtils;
import com.winlator.core.Callback;

public class AddRadioStationDialog extends ContentDialog {
    public AddRadioStationDialog(Context context, Callback<RadioStation> onAdded) {
        super(context, R.layout.add_radio_station_dialog);
        setTitle(R.string.add_radio_station);
        setIcon(R.drawable.icon_radio);

        final EditText etName = findViewById(R.id.ETStationName);
        final EditText etUrl = findViewById(R.id.ETStationUrl);

        setOnConfirmClickListener(() -> {
            String url = etUrl.getText().toString().trim();
            if (!isValidStreamUrl(url)) {
                AppUtils.showToast(context, R.string.invalid_radio_url);
                return;
            }
            String name = etName.getText().toString().trim();
            if (name.isEmpty()) name = Uri.parse(url).getHost();
            if (name == null || name.isEmpty()) name = url;

            RadioStationStore.addStation(context, name, url);
            dismiss();
            if (onAdded != null) onAdded.call(new RadioStation(name, url, false, ""));
        });
    }

    private static boolean isValidStreamUrl(String url) {
        if (url.isEmpty()) return false;
        Uri uri = Uri.parse(url);
        String scheme = uri.getScheme();
        return (scheme != null && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https")))
            && uri.getHost() != null;
    }
}
