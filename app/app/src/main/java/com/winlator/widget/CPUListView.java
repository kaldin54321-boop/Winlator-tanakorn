package com.winlator.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.winlator.R;
import com.winlator.core.CpuPerformanceMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class CPUListView extends LinearLayout {
    private static final int ITEMS_PER_ROW = 8;
    private List<String> checkedCPUList;
    private final ArrayList<Integer> cpuIds = new ArrayList<>();

    public CPUListView(Context context) {
        this(context, null);
    }

    public CPUListView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public CPUListView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setOrientation(VERTICAL);
        cpuIds.addAll(CpuPerformanceMode.getAvailableCpuIds());
        refreshContent();
    }

    private void refreshContent() {
        removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(getContext());
        LinearLayout row = null;

        for (int position = 0; position < cpuIds.size(); position++) {
            if (position % ITEMS_PER_ROW == 0) {
                row = new LinearLayout(getContext());
                row.setOrientation(HORIZONTAL);
                row.setLayoutParams(new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
                addView(row);
            }

            int cpuId = cpuIds.get(position);
            View itemView = inflater.inflate(R.layout.cpu_list_item, row, false);
            String tag = "CPU"+cpuId;
            CheckBox checkBox = itemView.findViewById(R.id.CheckBox);
            checkBox.setTag(tag);
            checkBox.setChecked(checkedCPUList == null || checkedCPUList.contains(String.valueOf(cpuId)));

            ((TextView)itemView.findViewById(R.id.TextView)).setText(tag);
            row.addView(itemView);
        }
    }

    public void setCheckedCPUList(String checkedCPUList) {
        this.checkedCPUList = checkedCPUList != null ? Arrays.asList(checkedCPUList.split(",")) : null;
        refreshContent();
    }

    public String getCheckedCPUListAsString() {
        String cpuList = "";

        for (int cpuId : cpuIds) {
            CheckBox checkBox = findViewWithTag("CPU"+cpuId);
            if (checkBox != null && checkBox.isChecked()) cpuList += (!cpuList.isEmpty() ? "," : "")+cpuId;
        }
        return cpuList;
    }

    public int getNumProcessors() {
        return cpuIds.size();
    }
}
