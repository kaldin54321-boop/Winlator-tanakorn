package com.winlator.socialhub.gameconfig;

import android.content.Context;
import android.util.Base64;

import com.winlator.core.FileUtils;
import com.winlator.socialhub.NetUtils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

public final class GameConfigApi {
    private static final String PATH = "/api/game-configs";
    private static final int CONNECT_TIMEOUT = 20000;
    private static final int READ_TIMEOUT = 120000;

    private GameConfigApi() {}

    public static JSONObject list(Context context, String query, boolean forceRefresh) throws Exception {
        File cache = cacheFile(context);
        if (!NetUtils.isOnline(context)) {
            if (cache.isFile()) return new JSONObject(FileUtils.readString(cache));
            throw new IOException(NetUtils.OFFLINE_TEXT);
        }
        String suffix = "?limit=100";
        if (query != null && !query.trim().isEmpty()) suffix += "&q=" + URLEncoder.encode(query.trim(), "UTF-8");
        try {
            String body = NetUtils.httpGet(NetUtils.GAME_CONFIG_API_BASE + PATH + suffix, 25000);
            return cacheResponse(cache, body);
        }
        catch (Exception error) {
            if (!forceRefresh && cache.isFile()) return new JSONObject(FileUtils.readString(cache));
            throw error;
        }
    }

    private static JSONObject cacheResponse(File cache, String body) throws Exception {
        JSONObject response = new JSONObject(body);
        if (!response.has("configs")) throw new JSONException("Invalid server response");
        File parent = cache.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        FileUtils.writeString(cache, body);
        return response;
    }

    public static JSONObject upload(Context context, GameConfigPackage.ExportResult result) throws Exception {
        if (!NetUtils.isOnline(context)) throw new IOException(NetUtils.OFFLINE_TEXT);
        UploadedConfigStore.save(context, result.metadata.getString("id"), result.deleteToken);
        String metadata = Base64.encodeToString(result.metadata.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        return uploadTo(NetUtils.GAME_CONFIG_API_BASE + PATH, result.file, metadata, result.sha256, result.deleteToken);
    }

    private static JSONObject uploadTo(String endpoint, File file, String metadata, String sha256,
                                       String deleteToken) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection)new URL(endpoint).openConnection();
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(CONNECT_TIMEOUT);
            connection.setReadTimeout(READ_TIMEOUT);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(file.length());
            connection.setRequestProperty("Content-Type", "application/zip");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", "WinlatorFrost-Android");
            connection.setRequestProperty("Idempotency-Key", file.getParentFile().getName().replace("community-config-upload-", ""));
            connection.setRequestProperty("X-Game-Config-Metadata", metadata);
            connection.setRequestProperty("X-Game-Config-SHA256", sha256);
            connection.setRequestProperty("X-Game-Config-Delete-Token", deleteToken);
            try (OutputStream out = new BufferedOutputStream(connection.getOutputStream());
                 InputStream in = new BufferedInputStream(new FileInputStream(file))) {
                copy(in, out, file.length());
            }
            String response = readResponse(connection);
            return new JSONObject(response);
        }
        finally {
            if (connection != null) connection.disconnect();
        }
    }

    public static void deleteOwned(Context context, String id) throws Exception {
        if (!NetUtils.isOnline(context)) throw new IOException(NetUtils.OFFLINE_TEXT);
        if (!id.matches("^[0-9a-fA-F-]{32,36}$")) throw new JSONException("Invalid configuration ID");
        String token = UploadedConfigStore.token(context, id);
        if (token == null) throw new IOException("This upload was not created by this app installation");
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection)new URL(NetUtils.GAME_CONFIG_API_BASE + PATH + "/" + id + "/delete").openConnection();
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(CONNECT_TIMEOUT);
            connection.setReadTimeout(READ_TIMEOUT);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(0);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", "WinlatorFrost-Android");
            connection.setRequestProperty("X-Game-Config-Delete-Token", token);
            try (OutputStream ignored = connection.getOutputStream()) {}
            readResponse(connection);
        }
        finally {
            if (connection != null) connection.disconnect();
        }
    }

    public static void download(Context context, JSONObject config, File destination) throws Exception {
        if (!NetUtils.isOnline(context)) throw new IOException(NetUtils.OFFLINE_TEXT);
        String id = config.getString("id");
        if (!id.matches("^[0-9a-fA-F-]{32,36}$")) throw new JSONException("Invalid configuration ID");
        downloadFrom(NetUtils.GAME_CONFIG_API_BASE + PATH + "/" + id + "/download", config, destination);
    }

    private static void downloadFrom(String endpoint, JSONObject config, File destination) throws Exception {
        HttpURLConnection connection = null;
        File partial = new File(destination.getPath() + ".part");
        try {
            connection = (HttpURLConnection)new URL(endpoint).openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(CONNECT_TIMEOUT);
            connection.setReadTimeout(READ_TIMEOUT);
            connection.setInstanceFollowRedirects(true);
            connection.setUseCaches(false);
            connection.setRequestProperty("Accept", "application/zip");
            connection.setRequestProperty("User-Agent", "WinlatorFrost-Android");
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) throw new IOException(readResponse(connection));
            try (InputStream in = new BufferedInputStream(connection.getInputStream());
                 OutputStream out = new BufferedOutputStream(new FileOutputStream(partial))) {
                copy(in, out, config.getLong("size"));
            }
            if (partial.length() != config.getLong("size")) throw new IOException("Downloaded package size mismatch");
            if (!GameConfigPackage.sha256(partial).equalsIgnoreCase(config.getString("sha256"))) {
                throw new IOException("Downloaded package hash mismatch");
            }
            if (!partial.renameTo(destination)) throw new IOException("Unable to store the downloaded package");
        }
        finally {
            FileUtils.delete(partial);
            if (connection != null) connection.disconnect();
        }
    }

    private static String readResponse(HttpURLConnection connection) throws IOException {
        int code = connection.getResponseCode();
        InputStream stream = code >= 200 && code < 300 ? connection.getInputStream() : connection.getErrorStream();
        String body = stream != null ? readBounded(stream, 64 * 1024) : "";
        if (code < 200 || code >= 300) {
            String message = body;
            try {
                JSONObject error = new JSONObject(body);
                if (error.optInt("error_code") == 1042 || error.optString("error_name").equals("workers_dev_script_not_found")) {
                    message = "The Community backend is not deployed yet.";
                }
                else {
                    message = error.optString("error", error.optString("detail", error.optString("title", body)));
                }
            }
            catch (Exception ignored) {}
            throw new IOException(message.isEmpty() ? "HTTP " + code : message);
        }
        return body;
    }

    private static String readBounded(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > limit) break;
            out.write(buffer, 0, read);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void copy(InputStream in, OutputStream out, long maximum) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("Operation cancelled");
            total += read;
            if (total > maximum) throw new IOException("Package exceeds the declared size");
            out.write(buffer, 0, read);
        }
        out.flush();
    }

    private static File cacheFile(Context context) {
        return new File(context.getFilesDir(), "community_game_configs/index.json");
    }
}
