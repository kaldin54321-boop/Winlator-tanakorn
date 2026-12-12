package com.winlator.socialhub;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

public class SocialHubNotificationWorker extends Worker {
    public SocialHubNotificationWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        SocialHubNotificationChecker.checkNow(getApplicationContext());
        return Result.success();
    }
}
