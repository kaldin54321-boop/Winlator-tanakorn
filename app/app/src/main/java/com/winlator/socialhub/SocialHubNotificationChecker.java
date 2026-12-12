package com.winlator.socialhub;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.content.ContextCompat;

import com.winlator.MainActivity;
import com.winlator.R;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class SocialHubNotificationChecker {
    private static final String PREFS = "socialhub_push_notifications";
    private static final String BASELINE_PREFIX = "baseline_";
    private static final String SEEN_PREFIX = "seen_";
    private static final String CHANNEL_NEWS = "socialhub_news";
    private static final String CHANNEL_VIDEOS = "socialhub_videos";
    private static final String CHANNEL_FORUMS = "socialhub_forums";
    private static final Object LOCK = new Object();

    private SocialHubNotificationChecker() {}

    public static void ensureChannels(Context rawContext) {
        if (rawContext == null) return;
        Context context = rawContext.getApplicationContext();
        NotificationManager manager = (NotificationManager)context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        manager.createNotificationChannel(new NotificationChannel(CHANNEL_NEWS,
            categoryLabel(context, SocialHubFragment.TAB_NEWS), NotificationManager.IMPORTANCE_DEFAULT));
        manager.createNotificationChannel(new NotificationChannel(CHANNEL_VIDEOS,
            categoryLabel(context, SocialHubFragment.TAB_VIDEOS), NotificationManager.IMPORTANCE_DEFAULT));
        manager.createNotificationChannel(new NotificationChannel(CHANNEL_FORUMS,
            categoryLabel(context, SocialHubFragment.TAB_FORUMS), NotificationManager.IMPORTANCE_DEFAULT));
    }

    public static void checkNow(Context rawContext) {
        if (rawContext == null) return;
        Context context = rawContext.getApplicationContext();
        if (!NetUtils.isOnline(context)) return;
        synchronized (LOCK) {
            checkNews(context);
            checkVideos(context);
            checkForums(context);
        }
    }

    private static void checkNews(Context context) {
        try {
            Map<String, UpdateItem> current = new LinkedHashMap<>();
            for (NewsItem news : NewsApi.fetchList()) {
                String id = !news.url.isEmpty() ? news.url : news.title;
                if (id.isEmpty() || current.containsKey(id)) continue;
                current.put(id, new UpdateItem(id, news.title, SocialHubFragment.TAB_NEWS));
            }
            process(context, "news", SocialHubFragment.TAB_NEWS, current);
        }
        catch (Exception ignored) {}
    }

    private static void checkVideos(Context context) {
        try {
            Map<String, UpdateItem> current = new LinkedHashMap<>();
            for (VideoItem video : VideoApi.fetchVideos()) {
                if (video.videoId.isEmpty() || current.containsKey(video.videoId)) continue;
                current.put(video.videoId, new UpdateItem(video.videoId, video.title, SocialHubFragment.TAB_VIDEOS));
            }
            process(context, "videos", SocialHubFragment.TAB_VIDEOS, current);
        }
        catch (Exception ignored) {}
    }

    private static void checkForums(Context context) {
        try {
            List<ForumPost> posts = ForumStore.load(context);
            Map<String, UpdateItem> current = new LinkedHashMap<>();
            for (ForumPost post : posts) {
                if (post.id == null || post.id.isEmpty() || current.containsKey(post.id)) continue;
                String subtitle = post.title;
                if (!post.username.isEmpty()) subtitle += " • " + post.username;
                boolean ownPost = false;
                try {
                    ownPost = ForumStore.canManagePost(context, post);
                }
                catch (Exception ignored) {}
                current.put(post.id, new UpdateItem(post.id, subtitle, SocialHubFragment.TAB_FORUMS, ownPost));
            }
            process(context, "forums", SocialHubFragment.TAB_FORUMS, current);
            ForumNotifier.checkForNewReplies(context, posts);
            ForumNotifier.pruneKnownThreads(context, posts);
        }
        catch (Exception ignored) {}
    }

    private static void process(Context context, String category, int tab, Map<String, UpdateItem> current) {
        SharedPreferences preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String baselineKey = BASELINE_PREFIX + category;
        String seenKey = SEEN_PREFIX + category;
        Set<String> seen = new HashSet<>(preferences.getStringSet(seenKey, new HashSet<>()));
        if (!preferences.getBoolean(baselineKey, false)) {
            seen.addAll(current.keySet());
            preferences.edit().putStringSet(seenKey, seen).putBoolean(baselineKey, true).apply();
            return;
        }

        List<UpdateItem> newItems = new ArrayList<>();
        for (UpdateItem item : current.values()) {
            if (!seen.contains(item.id) && !item.suppressNotification) newItems.add(item);
        }
        seen.addAll(current.keySet());
        preferences.edit().putStringSet(seenKey, seen).apply();
        for (UpdateItem item : newItems) notifyItem(context, category, tab, item);
    }

    private static void notifyItem(Context context, String category, int tab, UpdateItem item) {
        if (Build.VERSION.SDK_INT >= 33
            && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        NotificationManager manager = (NotificationManager)context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null || !manager.areNotificationsEnabled()) return;
        String channelId = channelId(category);
        String label = categoryLabel(context, tab);
        NotificationChannel channel = new NotificationChannel(channelId, label, NotificationManager.IMPORTANCE_DEFAULT);
        channel.setDescription(label);
        manager.createNotificationChannel(channel);

        int notificationId = (category + ":" + item.id).hashCode() & 0x7fffffff;
        Intent launch = new Intent(context, MainActivity.class);
        launch.putExtra("selected_menu_item_id", R.id.menu_item_social_hub);
        launch.putExtra("socialhub_tab", tab);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent tap = PendingIntent.getActivity(context, notificationId, launch,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String title = item.title != null && !item.title.trim().isEmpty() ? item.title.trim() : label;
        Notification.Builder builder = new Notification.Builder(context, channelId)
            .setSmallIcon(R.drawable.icon_social_hub)
            .setContentTitle(label)
            .setContentText(title)
            .setSubText(context.getString(R.string.app_name))
            .setStyle(new Notification.BigTextStyle().bigText(title))
            .setCategory(Notification.CATEGORY_SOCIAL)
            .setContentIntent(tap)
            .setAutoCancel(true);
        manager.notify(notificationId, builder.build());
    }

    private static String channelId(String category) {
        if (category.equals("videos")) return CHANNEL_VIDEOS;
        if (category.equals("forums")) return CHANNEL_FORUMS;
        return CHANNEL_NEWS;
    }

    private static String categoryLabel(Context context, int tab) {
        if (tab == SocialHubFragment.TAB_VIDEOS) return context.getString(R.string.socialhub_tab_videos);
        if (tab == SocialHubFragment.TAB_FORUMS) return context.getString(R.string.socialhub_tab_forums);
        return context.getString(R.string.socialhub_tab_news);
    }

    private static final class UpdateItem {
        final String id;
        final String title;
        final int tab;
        final boolean suppressNotification;

        UpdateItem(String id, String title, int tab) {
            this(id, title, tab, false);
        }

        UpdateItem(String id, String title, int tab, boolean suppressNotification) {
            this.id = id;
            this.title = title;
            this.tab = tab;
            this.suppressNotification = suppressNotification;
        }
    }
}
