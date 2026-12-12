package com.winlator.music;

import java.net.URL;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okio.Buffer;
import okio.BufferedSource;

/**
 * Turns a .pls / .m3u playlist URL into the first direct stream it points
 * at. MediaPlayer can stream the direct URL but cannot parse these
 * playlists itself, and custom stream links are often playlists.
 */
public final class RadioStreamResolver {
    private static final long CACHE_MS = 30L * 60L * 1000L;
    private static final int CACHE_MAX_ENTRIES = 16;
    private static final Map<String, ResolvedUrl> cache =
        new LinkedHashMap<String, ResolvedUrl>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, ResolvedUrl> eldest) {
                return size() > CACHE_MAX_ENTRIES;
            }
        };
    private static OkHttpClient client;

    private RadioStreamResolver() {}

    public static String resolve(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        int query = lower.indexOf('?');
        String path = query >= 0 ? lower.substring(0, query) : lower;
        boolean pls = path.endsWith(".pls");
        if (!pls && !path.endsWith(".m3u")) return url;

        synchronized (cache) {
            ResolvedUrl cached = cache.get(url);
            if (cached != null && System.currentTimeMillis() - cached.timestamp < CACHE_MS) {
                return cached.url;
            }
        }

        try {
            Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", "WinlatorFrost/11.2")
                .build();
            try (Response response = getClient().newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) return url;
                BufferedSource source = response.body().source();
                Buffer buffer = new Buffer();
                while (buffer.size() < 65536) {
                    if (source.read(buffer, 8192) == -1) break;
                }
                String text = buffer.readUtf8();
                String direct = pls ? parsePls(url, text) : parseM3u(url, text);
                if (direct == null) return url;
                synchronized (cache) {
                    cache.put(url, new ResolvedUrl(direct, System.currentTimeMillis()));
                }
                return direct;
            }
        }
        catch (Exception ignored) {
            return url;
        }
    }

    public static void invalidate(String url) {
        if (url == null) return;
        synchronized (cache) {
            cache.remove(url);
        }
    }

    private static String parsePls(String baseUrl, String text) {
        for (String line : text.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
            int equals = trimmed.indexOf('=');
            if (equals <= 0) continue;
            String key = trimmed.substring(0, equals).trim().toLowerCase(Locale.ROOT);
            if (!key.startsWith("file")) continue;
            String value = trimmed.substring(equals + 1).trim();
            if (!value.isEmpty()) return absoluteUrl(baseUrl, value);
        }
        return null;
    }

    private static String parseM3u(String baseUrl, String text) {
        for (String line : text.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
            return absoluteUrl(baseUrl, trimmed);
        }
        return null;
    }

    private static String absoluteUrl(String baseUrl, String value) {
        try {
            return new URL(new URL(baseUrl), value).toString();
        }
        catch (Exception ignored) {
            return value;
        }
    }

    private static synchronized OkHttpClient getClient() {
        if (client == null) {
            client = new OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build();
        }
        return client;
    }

    private static class ResolvedUrl {
        final String url;
        final long timestamp;

        ResolvedUrl(String url, long timestamp) {
            this.url = url;
            this.timestamp = timestamp;
        }
    }
}
