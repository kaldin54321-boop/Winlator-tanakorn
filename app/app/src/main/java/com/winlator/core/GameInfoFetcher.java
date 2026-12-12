package com.winlator.core;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import com.winlator.container.Shortcut;
import com.winlator.win32.MSLink;
import com.winlator.win32.PEParser;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public abstract class GameInfoFetcher {
    public static class Result {
        public final int appId;
        public final String name;
        public final Bitmap cover;

        Result(int appId, String name, Bitmap cover) {
            this.appId = appId;
            this.name = name;
            this.cover = cover;
        }
    }

    private static final String STEAM_SEARCH_URL = "https://store.steampowered.com/api/storesearch/?term=%s&l=english&cc=US&f=games";
    private static final String STEAM_ASSETS_URL = "https://shared.steamstatic.com/store_item_assets/steam/apps/";
    private static final String[] COVER_FILES = {"library_600x900.jpg", "library_600x900_2x.jpg", "capsule_616x353.jpg"};
    private static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";

    private static final Set<String> BUILD_DIRS = new HashSet<>(Arrays.asList(
        "bin", "bin32", "bin64", "binaries", "win32", "win64", "x86", "x64", "x86_64", "amd64",
        "system32", "retail", "shipping", "release", "game", "games", "data"
    ));

    private static final Set<String> REPACK_TOKENS = new HashSet<>(Arrays.asList(
        "fitgirl", "dodi", "codex", "plaza", "skidrow", "rune", "empress", "flt", "tenoke",
        "reloaded", "elamigos", "razor1911", "hoodlum", "gog", "repack", "multi", "goldberg",
        "steamrip", "onlinefix", "online-fix", "gload", "ankergames", "fitgirlrepacks"
    ));

    private static final Set<String> IGNORED_TERMS = new HashSet<>(Arrays.asList(
        "games", "game", "desktop", "downloads", "common", "steamapps", "program files"
    ));

    private static final Pattern JUNK_NAME = Pattern.compile(
        "(?i)^(gse|steam|steam client|goldberg.*|launcher|game|play|start|setup|install.*|unins.*|crash.*|report.*|unity|unreal|epic games launcher|.*launcher.*|.*redirector)$");

    private static final Pattern VERSION_TOKEN = Pattern.compile(
        "(?i)\\b(v?\\d+([._]\\d+)+|build[-_ ]?\\d+|update[-_ ]?\\d+)\\b");

    private static final Pattern EXE_SUFFIX = Pattern.compile(
        "(?i)(?:[-_. ]*(?:win64|win32|shipping|wingdk|client|launcher|game|x64|x86|64bit|32bit))+$");

    private static final Pattern BRACKETS = Pattern.compile("[\\[({][^\\])}]*[\\])}]");

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build();

    /** Blocking query: identifies the game behind the shortcut and downloads its cover art. */
    public static Result fetch(Shortcut shortcut) {
        File exeFile = resolveExeFile(shortcut);
        ArrayList<String> terms = buildSearchTerms(exeFile, shortcut.name);

        for (String term : terms) {
            try {
                JSONArray items = steamStoreSearch(term);
                JSONObject match = pickBestMatch(term, items);
                if (match == null) continue;

                int appId = match.optInt("id", 0);
                String name = normalizeDisplayName(match.optString("name", ""));
                if (appId <= 0 || name.isEmpty()) continue;

                Bitmap cover = downloadCover(appId);
                if (cover == null) continue;

                return new Result(appId, name, cover);
            }
            catch (Exception e) {}
        }
        return null;
    }

    private static File resolveExeFile(Shortcut shortcut) {
        String path = shortcut.path;
        if (path == null || path.isEmpty() || path.contains("://")) return null;

        try {
            if (path.toLowerCase(Locale.ENGLISH).endsWith(".lnk")) {
                File linkFile = shortcut.getLinkFile();
                MSLink.LinkInfo linkInfo = linkFile != null && linkFile.isFile() ? MSLink.extractLinkInfo(linkFile) : null;
                if (linkInfo != null && linkInfo.targetPath != null && !linkInfo.targetPath.isEmpty()) {
                    path = linkInfo.targetPath;
                }
            }
        }
        catch (Exception e) {}

        String unixPath = path.startsWith("/") ? path : WineUtils.dosToUnixPath(path, shortcut.container);
        if (unixPath.isEmpty()) return null;

        File exeFile = new File(unixPath);
        return exeFile.isFile() ? exeFile : null;
    }

    private static ArrayList<String> buildSearchTerms(File exeFile, String shortcutName) {
        LinkedHashSet<String> terms = new LinkedHashSet<>();

        if (exeFile != null) {
            try {
                PEParser.FileVersionInfo versionInfo = PEParser.getFileVersionInfo(exeFile);
                if (versionInfo != null) {
                    addTerm(terms, versionInfo.ProductName);
                    addTerm(terms, versionInfo.FileDescription);
                }
            }
            catch (Exception e) {}

            File gameFolder = gameFolderOf(exeFile);
            if (gameFolder != null) addTerm(terms, gameFolder.getName());
            addTerm(terms, FileUtils.getBasename(exeFile.getName()));
        }

        addTerm(terms, shortcutName);
        return new ArrayList<>(terms);
    }

    private static File gameFolderOf(File exeFile) {
        File dir = exeFile.getParentFile();
        for (int i = 0; i < 3 && dir != null; i++) {
            String name = dir.getName().toLowerCase(Locale.ENGLISH);
            if (!BUILD_DIRS.contains(name)) break;
            dir = dir.getParentFile();
        }
        return dir;
    }

    private static void addTerm(Set<String> terms, String raw) {
        String term = cleanGameName(raw);
        if (term.length() < 2) return;
        if (IGNORED_TERMS.contains(term.toLowerCase(Locale.ENGLISH))) return;
        if (JUNK_NAME.matcher(term).matches()) return;
        terms.add(term);
    }

    private static String cleanGameName(String raw) {
        if (raw == null) return "";

        String name = BRACKETS.matcher(raw).replaceAll(" ");
        name = VERSION_TOKEN.matcher(name).replaceAll(" ");
        name = EXE_SUFFIX.matcher(name).replaceAll(" ");
        name = name.replaceAll("[._]+", " ");

        StringBuilder cleaned = new StringBuilder();
        for (String word : name.split("[\\s-]+")) {
            if (word.isEmpty() || REPACK_TOKENS.contains(word.toLowerCase(Locale.ENGLISH))) continue;
            if (cleaned.length() > 0) cleaned.append(' ');
            cleaned.append(word);
        }
        return cleaned.toString().trim();
    }

    private static String normalizeDisplayName(String name) {
        return name.replace("™", "").replace("®", "").replace("©", "")
            .replaceAll("(?i)\\(\\s*(tm|r|c)\\s*\\)", "")
            .replaceAll("\\s+", " ").trim();
    }

    private static JSONArray steamStoreSearch(String term) throws Exception {
        String url = String.format(Locale.ENGLISH, STEAM_SEARCH_URL, URLEncoder.encode(term, "UTF-8"));
        Request request = new Request.Builder().url(url).header("User-Agent", USER_AGENT).build();

        try (Response response = CLIENT.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) return null;
            JSONObject json = new JSONObject(response.body().string());
            return json.optJSONArray("items");
        }
    }

    private static JSONObject pickBestMatch(String term, JSONArray items) {
        if (items == null) return null;

        Set<String> queryTokens = tokenize(term);
        JSONObject bestItem = null;
        double bestScore = 0;

        int count = Math.min(items.length(), 8);
        for (int i = 0; i < count; i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;

            double score = matchScore(queryTokens, tokenize(item.optString("name", "")));
            if (score > bestScore) {
                bestScore = score;
                bestItem = item;
            }
        }
        return bestItem;
    }

    private static double matchScore(Set<String> queryTokens, Set<String> candidateTokens) {
        if (queryTokens.isEmpty() || candidateTokens.isEmpty()) return 0;

        int matches = 0;
        for (String queryToken : queryTokens) {
            for (String candidateToken : candidateTokens) {
                if (candidateToken.equals(queryToken) || candidateToken.startsWith(queryToken) || queryToken.startsWith(candidateToken)) {
                    matches++;
                    break;
                }
            }
        }

        double coverage = (double)matches / queryTokens.size();
        if (coverage < 0.5) return 0;

        // A tighter name match ("Halo 2" over "Halo: The Master Chief Collection") wins ties.
        double compactness = Math.min(1.0, (double)queryTokens.size() / candidateTokens.size());
        return coverage + 0.25 * compactness;
    }

    private static Set<String> tokenize(String text) {
        LinkedHashSet<String> tokens = new LinkedHashSet<>();
        StringBuilder token = new StringBuilder();
        char previous = 0;

        for (char c : text.toLowerCase(Locale.ENGLISH).toCharArray()) {
            if (Character.isLetterOrDigit(c)) {
                boolean digitBoundary = token.length() > 0 &&
                    (Character.isLetter(previous) != Character.isLetter(c));
                if (digitBoundary) {
                    addToken(tokens, token);
                    token.setLength(0);
                }
                token.append(c);
            }
            else {
                addToken(tokens, token);
                token.setLength(0);
            }
            previous = c;
        }
        addToken(tokens, token);
        return tokens;
    }

    private static void addToken(Set<String> tokens, StringBuilder token) {
        if (token.length() >= 2 || (token.length() == 1 && Character.isDigit(token.charAt(0)))) {
            tokens.add(token.toString());
        }
    }

    private static Bitmap downloadCover(int appId) {
        String baseUrl = STEAM_ASSETS_URL + appId + "/";
        for (String fileName : COVER_FILES) {
            Bitmap bitmap = downloadBitmap(baseUrl + fileName);
            if (bitmap != null) return bitmap;
        }
        return null;
    }

    private static Bitmap downloadBitmap(String url) {
        Request request = new Request.Builder().url(url).header("User-Agent", USER_AGENT).build();

        try (Response response = CLIENT.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) return null;

            byte[] data = response.body().bytes();
            if (data.length == 0) return null;

            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);

            int sampleSize = 1;
            while (bounds.outWidth / sampleSize > 1200 || bounds.outHeight / sampleSize > 1800) sampleSize *= 2;

            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sampleSize;
            return BitmapFactory.decodeByteArray(data, 0, data.length, options);
        }
        catch (Exception e) {
            return null;
        }
    }
}
