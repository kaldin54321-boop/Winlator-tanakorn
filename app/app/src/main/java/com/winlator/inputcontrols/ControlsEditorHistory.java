package com.winlator.inputcontrols;

import android.content.Context;
import android.os.SystemClock;

import com.winlator.core.FileUtils;
import com.winlator.widget.InputControlsView;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;

public class ControlsEditorHistory {
    private static final long COALESCE_WINDOW_MS = 600;
    private static final int MAX_STATES = 100;
    private final Context context;
    private final InputControlsView inputControlsView;
    private final ControlsProfile profile;
    private final ArrayList<String> states = new ArrayList<>();
    private final String sessionBaseline;
    private int index = 0;
    private long lastRecordTime;

    public ControlsEditorHistory(Context context, InputControlsView inputControlsView, ControlsProfile profile) {
        this.context = context;
        this.inputControlsView = inputControlsView;
        this.profile = profile;
        String state = profile.toJSONString();
        states.add(state != null ? state : "{}");
        sessionBaseline = states.get(0);
        lastRecordTime = SystemClock.uptimeMillis() - COALESCE_WINDOW_MS;
    }

    public void record() {
        String state = profile.toJSONString();
        if (state == null || state.equals(states.get(index))) return;
        long now = SystemClock.uptimeMillis();
        // Continuous tweaks (sliders, spinner nudges) collapse into one step.
        if (index > 0 && index == states.size()-1 && (now - lastRecordTime) < COALESCE_WINDOW_MS) {
            states.set(index, state);
        }
        else push(state);
        lastRecordTime = now;
    }

    public boolean undo() {
        if (index <= 0) return false;
        index--;
        String canonical = restore(states.get(index));
        if (canonical != null) states.set(index, canonical);
        lastRecordTime = 0;
        return true;
    }

    public boolean redo() {
        if (index >= states.size()-1) return false;
        index++;
        String canonical = restore(states.get(index));
        if (canonical != null) states.set(index, canonical);
        lastRecordTime = 0;
        return true;
    }

    public boolean reset() {
        String target = combineWithCurrent(findOriginalElementsState());
        if (target == null || target.equals(profile.toJSONString())) return false;
        String canonical = restore(target);
        if (canonical == null) return false;
        boolean pushed = push(canonical);
        lastRecordTime = 0;
        return pushed;
    }

    private boolean push(String state) {
        if (state == null || state.equals(states.get(index))) return false;
        while (states.size() > index + 1) states.remove(states.size()-1);
        states.add(state);
        index++;
        if (states.size() > MAX_STATES) {
            states.remove(0);
            index--;
        }
        return true;
    }

    private String findOriginalElementsState() {
        String bundled = findBundledProfileState();
        return bundled != null ? bundled : sessionBaseline;
    }

    private String findBundledProfileState() {
        try {
            String[] filenames = context.getAssets().list("inputcontrols/profiles");
            for (String filename : filenames) {
                String json = FileUtils.readString(context, "inputcontrols/profiles/"+filename);
                if (json == null) continue;
                JSONObject data = new JSONObject(json);
                if (data.optInt("id", -1) == profile.id && profile.getName() != null
                    && profile.getName().equals(data.optString("name"))) return json;
            }
        }
        catch (Exception e) {}
        return null;
    }

    private String combineWithCurrent(String state) {
        if (state == null) return null;
        String current = profile.toJSONString();
        if (current == null) return null;
        try {
            JSONObject combined = new JSONObject(current);
            combined.put("elements", new JSONObject(state).getJSONArray("elements"));
            return combined.toString();
        }
        catch (JSONException e) {
            return null;
        }
    }

    private String restore(String state) {
        inputControlsView.clearSelection();
        FileUtils.writeString(ControlsProfile.getProfileFile(context, profile.id), state);
        profile.loadElements(inputControlsView);
        inputControlsView.invalidate();
        // Normalized coordinates can shift by a pixel on reload; keep the stored
        // snapshot in sync with what is actually displayed so no phantom history
        // step is recorded afterwards.
        return profile.toJSONString();
    }
}
