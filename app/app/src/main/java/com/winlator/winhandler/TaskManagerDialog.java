package com.winlator.winhandler;

import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.os.BatteryManager;
import androidx.compose.ui.platform.ComposeView;

import com.winlator.R;
import com.winlator.XServerDisplayActivity;
import com.winlator.container.Container;
import com.winlator.contentdialog.ContentDialog;
import com.winlator.core.BatteryUtils;
import com.winlator.core.CPUStatus;
import com.winlator.core.CpuAffinity;
import com.winlator.core.CpuPerformanceMode;
import com.winlator.core.ProcessHelper;
import com.winlator.core.StringUtils;
import com.winlator.widget.CPUListView;
import com.winlator.xserver.Window;
import com.winlator.xserver.XLock;
import com.winlator.xserver.XServer;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Timer;
import java.util.TimerTask;

public class TaskManagerDialog extends ContentDialog implements OnGetProcessInfoListener, TaskManagerActions {
    private final XServerDisplayActivity activity;
    private Timer timer;
    private final Object lock = new Object();
    private BroadcastReceiver batteryReceiver;
    private final BatteryInfo batteryInfo = new BatteryInfo();
    // Compose UI state, published by the unchanged update core below.
    private final TaskManagerUiState uiState = new TaskManagerUiState();
    private final ArrayList<ProcessItem> pendingProcesses = new ArrayList<>();

    private static class BatteryInfo {
        private int temperature;
        private float voltage;
        private int level;
    }

    public TaskManagerDialog(XServerDisplayActivity activity) {
        super(activity);
        this.activity = activity;
        setCancelable(false);
        setTitle(R.string.task_manager);
        setIcon(R.drawable.icon_task_manager);

        setCancelText(R.string.new_task);
        setOnCancelClickListener(() -> {
            dismiss();
            ContentDialog.prompt(activity, R.string.new_task, "taskmgr.exe", (command) -> activity.getWinHandler().exec(command));
        });

        setOnDismissListener((dialog) -> {
            if (batteryReceiver != null) activity.unregisterReceiver(batteryReceiver);

            if (timer != null) {
                timer.cancel();
                timer = null;
            }

            activity.getWinHandler().setOnGetProcessInfoListener(null);
        });

        batteryReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String action = intent.getAction();
                if (action != null && action.equals(Intent.ACTION_BATTERY_CHANGED)) {
                    int voltage = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
                    int temperature = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
                    int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0);
                    int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 0);

                    batteryInfo.voltage = voltage / 1000.0f;
                    batteryInfo.temperature = (int)(temperature / 10.0f);
                    batteryInfo.level = (int)((float)level / scale * 100);
                }
            }
        };

        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_BATTERY_CHANGED);
        activity.registerReceiver(batteryReceiver, filter);

        ComposeView composeView = new ComposeView(getContext());
        TaskManagerContent.initView(composeView, uiState, this);
        setCustomContentView(composeView);
    }

    private void update() {
        synchronized (lock) {
            activity.getWinHandler().listProcesses();
        }

        updateCPUPanel();
        updateMemoryPanel();
        updateBatteryPanel();
    }

    // Row actions from the Compose UI; each keeps the exact core call the
    // legacy popup menu made.
    @Override
    public void onAffinity(ProcessItem item) {
        showProcessorAffinityDialog(item.getProcessInfo());
    }

    @Override
    public void onBringToFront(ProcessItem item) {
        activity.getWinHandler().bringToFront(item.getProcessInfo().name);
        dismiss();
    }

    @Override
    public void onEndProcess(ProcessItem item) {
        ContentDialog.confirm(activity, R.string.do_you_want_to_end_this_process, () -> {
            activity.getWinHandler().killProcess(null, item.getProcessInfo().pid);
        });
    }

    private void showProcessorAffinityDialog(final ProcessInfo processInfo) {
        ContentDialog dialog = new ContentDialog(activity, R.layout.cpu_list_dialog);
        dialog.setTitle(processInfo.name);
        dialog.setIcon(R.drawable.icon_cpu);
        final CPUListView cpuListView = dialog.findViewById(R.id.CPUListView);
        cpuListView.setCheckedCPUList(getCPUListForAffinityDialog(processInfo));
        dialog.setOnConfirmCallback(() -> {
            WinHandler winHandler = activity.getWinHandler();
            // A hand-picked affinity wins over the container CPU performance mode.
            CpuAffinity.markProcessOverride(processInfo.name);
            winHandler.setProcessAffinity(processInfo.pid, ProcessHelper.getAffinityMask(cpuListView.getCheckedCPUListAsString()));
            update();
        });
        dialog.show();
    }

    /**
     * The performance modes pin processes at the OS level, which Wine does not
     * report back through GetProcessAffinityMask, so start from the mask that is
     * actually applied unless the user already chose one by hand.
     */
    private String getCPUListForAffinityDialog(ProcessInfo processInfo) {
        Container container = activity.getContainer();
        if (container != null && !CpuAffinity.isProcessOverridden(processInfo.name)
            && !CpuPerformanceMode.isManual(container.getCpuPerformanceMode())) {
            String cpuList = container.getCPUList(true);
            if (cpuList != null && !cpuList.isEmpty()) return cpuList;
        }
        return processInfo.getCPUList();
    }

    @Override
    public void show() {
        update();
        activity.getWinHandler().setOnGetProcessInfoListener(this);

        timer = new Timer();
        timer.schedule(new TimerTask() {
            @Override
            public void run() {
                activity.runOnUiThread(TaskManagerDialog.this::update);
            }
        }, 0, 1000);
        super.show();
    }

    @Override
    public void onGetProcessInfo(int index, int numProcesses, ProcessInfo processInfo) {
        activity.runOnUiThread(() -> {
            synchronized (lock) {
                setBottomBarText(activity.getString(R.string.processes)+": " + numProcesses);

                if (numProcesses == 0) {
                    pendingProcesses.clear();
                    uiState.setProcesses(new ArrayList<>());
                    return;
                }

                if (index == 0) pendingProcesses.clear();

                XServer xServer = activity.getXServer();
                Window window;

                try (XLock xlock = xServer.lock(XServer.Lockable.WINDOW_MANAGER)) {
                    window = xServer.windowManager.findWindowWithProcessId(processInfo.pid);
                }

                Bitmap icon = null;
                if (window != null) icon = xServer.pixmapManager.getWindowIcon(window);

                String name = processInfo.name+(processInfo.wow64Process ? " *32" : "");
                pendingProcesses.add(new ProcessItem(name, processInfo.pid, processInfo.getFormattedMemoryUsage(), icon, processInfo));
                // Publish only once the whole batch has arrived. Publishing
                // incrementally would collapse the list back to zero/one items
                // at the start of every refresh cycle, resetting the visible
                // scroll position to the top while the user is browsing.
                if (index == numProcesses-1) uiState.setProcesses(new ArrayList<>(pendingProcesses));
            }
        });
    }

    private void updateCPUPanel() {
        short[] clockSpeeds = CPUStatus.getCurrentClockSpeeds();
        float totalClockSpeed = 0;
        int maxClockSpeed = 0;
        int selectedClockSpeed = 0;

        ArrayList<String> popupMenuItems = new ArrayList<>();

        for (int i = 0; i < clockSpeeds.length; i++) {
            totalClockSpeed += clockSpeeds[i];
            int currentMaxClockSpeed = CPUStatus.getMaxClockSpeed(i);
            maxClockSpeed = Math.max(maxClockSpeed, currentMaxClockSpeed);
            selectedClockSpeed = Math.max(selectedClockSpeed, clockSpeeds[i]);

            popupMenuItems.add("CPU"+i+": "+CPUStatus.formatClockSpeed(clockSpeeds[i])+"/"+CPUStatus.formatClockSpeed(currentMaxClockSpeed));
        }

        float avgClockSpeed = totalClockSpeed / clockSpeeds.length;
        byte cpuUsagePercent = (byte)((avgClockSpeed / maxClockSpeed) * 100.0f);

        uiState.setCpuTitle("CPU ("+cpuUsagePercent+"%)");
        uiState.setCpuClock(CPUStatus.formatClockSpeed(selectedClockSpeed));
        uiState.setCpuTemp(CPUStatus.getTemperature()+"ºC");
        uiState.setCpuDetails(popupMenuItems);
    }

    private void updateMemoryPanel() {
        ActivityManager activityManager = (ActivityManager)activity.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo memoryInfo = new ActivityManager.MemoryInfo();
        activityManager.getMemoryInfo(memoryInfo);
        long usedMem = memoryInfo.totalMem - memoryInfo.availMem;
        byte memUsagePercent = (byte)(((double)usedMem / memoryInfo.totalMem) * 100.0f);

        uiState.setMemoryTitle(activity.getString(R.string.memory)+" ("+memUsagePercent+"%)");
        uiState.setMemoryUsage(StringUtils.formatBytes(usedMem, false)+"/"+StringUtils.formatBytes(memoryInfo.totalMem));
    }

    private void updateBatteryPanel() {
        int currentMicroamperes = BatteryUtils.getCurrentMicroamperes(activity);

        uiState.setBatteryTitle(activity.getString(R.string.battery)+" ("+batteryInfo.level+"%)");
        uiState.setBatteryPower(String.format(Locale.ENGLISH, "%.2f", BatteryUtils.computePower(currentMicroamperes, batteryInfo.voltage))+" W");
        uiState.setBatteryTemp(batteryInfo.temperature+"ºC");

        ArrayList<String> popupMenuItems = new ArrayList<>();
        popupMenuItems.add(activity.getString(R.string.voltage)+": "+String.format(Locale.ENGLISH, "%.2f", batteryInfo.voltage)+" V");
        popupMenuItems.add(activity.getString(R.string.current)+": "+(currentMicroamperes / 1000)+" mA");

        int capacity = BatteryUtils.getCapacity(activity);
        if (capacity > 0) popupMenuItems.add(activity.getString(R.string.capacity)+": "+capacity+" mAh");

        uiState.setBatteryDetails(popupMenuItems);
    }
}
