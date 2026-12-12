package com.winlator.socialhub;

import android.content.Context;

import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import java.util.concurrent.TimeUnit;

public final class SocialHubNotificationScheduler {
    private static final String PERIODIC_WORK = "socialhub_notifications_periodic";
    private static final String CHECK_NOW_WORK = "socialhub_notifications_check_now";

    private SocialHubNotificationScheduler() {}

    public static void schedule(Context context) {
        Constraints constraints = new Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build();
        WorkManager workManager = WorkManager.getInstance(context.getApplicationContext());

        PeriodicWorkRequest periodic = new PeriodicWorkRequest.Builder(
            SocialHubNotificationWorker.class, 15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .setInitialDelay(15, TimeUnit.MINUTES)
            .build();
        workManager.enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, periodic);

        OneTimeWorkRequest immediate = new OneTimeWorkRequest.Builder(SocialHubNotificationWorker.class)
            .setConstraints(constraints)
            .build();
        workManager.enqueueUniqueWork(CHECK_NOW_WORK, ExistingWorkPolicy.KEEP, immediate);
    }
}
