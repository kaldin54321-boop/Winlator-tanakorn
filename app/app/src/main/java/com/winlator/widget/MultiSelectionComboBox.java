package com.winlator.widget;

import android.content.Context;
import android.util.ArraySet;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.CheckedTextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatTextView;
import androidx.appcompat.widget.ListPopupWindow;
import androidx.core.content.ContextCompat;

import com.winlator.R;
import com.winlator.core.UnitUtils;

import java.util.ArrayList;

public class MultiSelectionComboBox extends AppCompatTextView {
    private String[] items;
    private final ArraySet<String> selectedItemSet = new ArraySet<>();
    private String displayText;
    private int popupWindowWidth = 260;

    public MultiSelectionComboBox(@NonNull Context context) {
        this(context, null);
    }

    public MultiSelectionComboBox(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public MultiSelectionComboBox(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public String getDisplayText() {
        return displayText;
    }

    public void setDisplayText(String displayText) {
        this.displayText = displayText;
    }

    public int getPopupWindowWidth() {
        return popupWindowWidth;
    }

    public void setPopupWindowWidth(int popupWindowWidth) {
        this.popupWindowWidth = popupWindowWidth;
    }

    public String[] getItems() {
        return items;
    }

    public void setItems(String[] items) {
        this.items = items;
        updateDisplayText();
    }

    private void updateDisplayText() {
        if (displayText != null && !displayText.isEmpty()) {
            String itemCount = String.valueOf(items != null ? items.length : 0);
            String selectedItemCount = String.valueOf(selectedItemSet.size());
            setText(displayText.replaceFirst("%d", selectedItemCount).replaceFirst("%d", itemCount));
        }
        else setText(getSelectedItemsAsString());
    }

    public void setSelectedItems(String[] selectedItems) {
        // Replace (not accumulate) so reopening a dialog or refreshing the
        // item list never resurrects stale flags the user already unchecked.
        // Otherwise OK would silently save options the user removed.
        selectedItemSet.clear();
        if (selectedItems != null) {
            for (String item : selectedItems) {
                if (item != null && !item.trim().isEmpty()) selectedItemSet.add(item.trim());
            }
        }
        updateDisplayText();
    }

    public String[] getSelectedItems() {
        ArrayList<String> selectedItems = new ArrayList<>();
        if (items == null) return selectedItems.toArray(new String[0]);
        for (String item : items) if (selectedItemSet.contains(item)) selectedItems.add(item);
        return selectedItems.toArray(new String[0]);
    }

    public String getSelectedItemsAsString() {
        String result = "";
        if (items == null) return result;
        for (String item : items) if (selectedItemSet.contains(item)) result += (!result.isEmpty() ? "," : "")+item;
        return result;
    }

    @Override
    public boolean performClick() {
        if (items == null || items.length == 0) return true;
        final ArrayAdapter<String> adapter = new ArrayAdapter<String>(getContext(), R.layout.simple_list_item_multiple_choice, items) {
            @NonNull
            @Override
            public View getView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
                CheckedTextView checkedTextView = (CheckedTextView)super.getView(position, convertView, parent);
                checkedTextView.setChecked(selectedItemSet.contains(items[position]));
                // Modern checkbox + themed text instead of the stock
                // simple_list_item_multiple_choice appearance.
                checkedTextView.setCheckMarkDrawable(
                    ContextCompat.getDrawable(getContext(), R.drawable.checkbox_button));
                checkedTextView.setTextColor(com.winlator.ui.theme.AppThemeState.getCurrentOnSurfaceArgb());
                updateDisplayText();
                return checkedTextView;
            }
        };

        ListPopupWindow popupWindow = new ListPopupWindow(getContext());
        popupWindow.setAdapter(adapter);
        popupWindow.setAnchorView(this);
        popupWindow.setWidth((int)UnitUtils.dpToPx(popupWindowWidth));
        popupWindow.setBackgroundDrawable(ContextCompat.getDrawable(getContext(), R.drawable.dialog_popup_background));
        popupWindow.setListSelector(ContextCompat.getDrawable(getContext(), R.drawable.spinner_popup_selector));
        popupWindow.setHorizontalOffset(0);
        popupWindow.setVerticalOffset((int)UnitUtils.dpToPx(2));

        popupWindow.setOnItemClickListener((parent, view, position, id) -> {
            String item = items[position];
            if (selectedItemSet.contains(item)) {
                selectedItemSet.remove(item);
            }
            else {
                if (item.startsWith("scale=")) {
                    for (int i = selectedItemSet.size() - 1; i >= 0; i--) {
                        if (selectedItemSet.valueAt(i).startsWith("scale=")) selectedItemSet.removeAt(i);
                    }
                }
                selectedItemSet.add(item);
            }
            adapter.notifyDataSetChanged();
        });

        popupWindow.show();
        return true;
    }
}
