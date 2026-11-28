package fr.tangoman.freeremote;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Minimal client for the Freebox OS gateway API.
 *
 * <p>It is used for the TV guide: channels, logos and the current EPG event.
 * The TV endpoints are not part of the documented API version but have been
 * stable for years and are used by other Freebox clients. The one-time
 * application authorization is required by Freebox OS and is validated on
 * the Freebox front panel.</p>
 */
final class FreeboxOsClient {

    static final String DEFAULT_HOST = "mafreebox.freebox.fr";
    static final String APP_ID = "fr.tangoman.freeremote";

    private static final String API = "/api/v6";
    private static final String APP_NAME = "FreeRemote";
    private static final String TOKEN_KEY = "freebox_os_token";
    private static final String TRACK_KEY = "freebox_os_track";
    private static final int CONNECT_TIMEOUT_MS = 4000;
    private static final int READ_TIMEOUT_MS = 8000;
    private static final int MAX_JSON_BYTES = 4 * 1024 * 1024;
    private static final int MAX_IMAGE_BYTES = 8 * 1024 * 1024;

    private final Context context;
    private final String host;
    private final SecurePrefs preferences;
    private final String appVersion;

    private volatile String sessionToken;

    FreeboxOsClient(Context context, SecurePrefs preferences) {
        this(context, DEFAULT_HOST, preferences);
    }

    FreeboxOsClient(Context context, String host, SecurePrefs preferences) {
        this.context = context.getApplicationContext();
        this.host = host;
        this.preferences = preferences;
        this.appVersion = installedVersion(this.context);
    }

    boolean hasToken() {
        String token = preferences.getString(TOKEN_KEY, null);
        return token != null && !token.isEmpty();
    }

    void forgetToken() {
        preferences.remove(TOKEN_KEY);
        preferences.remove(TRACK_KEY);
        sessionToken = null;
    }

    /**
     * Sends the first authorization request. The Freebox displays a message
     * on its front panel, then {@link #pollAuthorization()} can be used until
     * the status becomes {@code granted}.
     */
    synchronized void requestAuthorization() throws Exception {
        JSONObject body = new JSONObject();
        body.put("app_id", APP_ID);
        body.put("app_name", APP_NAME);
        body.put("app_version", appVersion);
        String deviceName = android.os.Build.MODEL;
        body.put("device_name",
                deviceName == null || deviceName.isEmpty() ? "Android" : deviceName);
        JSONObject response = call("POST", API + "/login/authorize", body, false);
        JSONObject result = response.optJSONObject("result");
        if (result == null) {
            throw new ApiException("invalid_response",
                    "The Freebox did not return an authorization token");
        }
        String token = result.optString("app_token", "");
        int trackId = result.optInt("track_id", -1);
        if (token.isEmpty() || trackId < 0) {
            throw new ApiException("invalid_response",
                    "The Freebox did not return an authorization token");
        }
        if (!preferences.putString(TOKEN_KEY, token)
                || !preferences.putString(TRACK_KEY, Integer.toString(trackId))) {
            preferences.remove(TOKEN_KEY);
            preferences.remove(TRACK_KEY);
            throw new ApiException("storage",
                    "Could not store the Freebox authorization securely");
        }
        sessionToken = null;
    }

    String pollAuthorization() throws Exception {
        String track = preferences.getString(TRACK_KEY, null);
        if (track == null || track.isEmpty()) {
            throw new ApiException("no_track",
                    "No pending Freebox authorization");
        }
        JSONObject response = call("GET",
                API + "/login/authorize/" + track, null, false);
        JSONObject result = response.optJSONObject("result");
        return result == null ? "unknown" : result.optString("status", "unknown");
    }

    /**
     * Opens an API session using the stored application token and the current
     * challenge. The session token stays in memory only.
     */
    synchronized void openSession() throws Exception {
        String token = preferences.getString(TOKEN_KEY, null);
        if (token == null || token.isEmpty()) {
            throw new ApiException("invalid_token", "No Freebox authorization token");
        }
        JSONObject login = call("GET", API + "/login/", null, false);
        JSONObject loginResult = login.optJSONObject("result");
        String challenge = loginResult == null
                ? "" : loginResult.optString("challenge", "");
        if (challenge.isEmpty()) {
            throw new ApiException("invalid_response",
                    "The Freebox did not return an authentication challenge");
        }

        JSONObject body = new JSONObject();
        body.put("app_id", APP_ID);
        body.put("password", hmacSha1Hex(token, challenge));
        JSONObject session = call("POST", API + "/login/session", body, false);
        JSONObject sessionResult = session.optJSONObject("result");
        String newToken = sessionResult == null
                ? "" : sessionResult.optString("session_token", "");
        if (newToken.isEmpty()) {
            throw new ApiException("invalid_response",
                    "The Freebox did not return a session token");
        }
        sessionToken = newToken;
    }

    Guide loadGuide() throws Exception {
        Map<String, Channel> channels = loadChannels();
        List<Channel> ordered = loadBouquet(channels);
        Map<String, Program> programs = loadCurrentPrograms(ordered);
        return new Guide(ordered, programs);
    }

    String absoluteUrl(String path) {
        if (path == null || path.isEmpty()) {
            return null;
        }
        if (path.startsWith("http://") || path.startsWith("https://")) {
            return path;
        }
        if (path.startsWith("//")) {
            return "http:" + path;
        }
        return "http://" + host + (path.startsWith("/") ? path : "/" + path);
    }

    /**
     * Loads a channel logo or a programme picture. Freebox OS image endpoints
     * may require the session header, so requests to the Freebox host are
     * authenticated and retried once after a session refresh.
     */
    byte[] loadResource(String resource) throws Exception {
        URL url = new URL(resource);
        boolean freeboxHost = host.equalsIgnoreCase(url.getHost());
        if (!freeboxHost && !"https".equalsIgnoreCase(url.getProtocol())) {
            throw new IOException("Insecure non-Freebox image URL");
        }
        boolean authenticated = freeboxHost && url.getPath().startsWith(API);
        int attempt = 0;
        while (true) {
            HttpURLConnection connection =
                    (HttpURLConnection) url.openConnection();
            try {
                connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
                connection.setReadTimeout(READ_TIMEOUT_MS);
                connection.setRequestMethod("GET");
                connection.setUseCaches(false);
                if (authenticated) {
                    String token = sessionToken;
                    if (token == null) {
                        openSession();
                        token = sessionToken;
                    }
                    if (token != null) {
                        connection.setRequestProperty("X-Fbx-App-Auth", token);
                    }
                }
                int status = connection.getResponseCode();
                if (status == 200) {
                    return readBytes(connection.getInputStream());
                }
                if (authenticated && status == 403 && attempt++ == 0) {
                    openSession();
                    continue;
                }
                throw new IOException("HTTP " + status);
            } finally {
                connection.disconnect();
            }
        }
    }

    private Map<String, Channel> loadChannels() throws Exception {
        JSONObject response = call("GET", API + "/tv/channels", null, true);
        JSONObject result = response.optJSONObject("result");
        Map<String, Channel> channels = new HashMap<>();
        if (result == null) {
            return channels;
        }
        Iterator<String> keys = result.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            JSONObject object = result.optJSONObject(key);
            if (object == null) {
                continue;
            }
            String uuid = object.optString("uuid", key);
            String name = object.optString("name", "").trim();
            if (name.isEmpty()) {
                name = uuid;
            }
            channels.put(uuid, new Channel(
                    uuid,
                    name,
                    object.optString("logo_url", ""),
                    object.optInt("number", -1),
                    object.optBoolean("available", true),
                    object.optBoolean("has_abo", true),
                    object.optBoolean("has_service", true)));
        }
        return channels;
    }

    private List<Channel> loadBouquet(Map<String, Channel> channels) {
        List<Channel> ordered = new ArrayList<>();
        try {
            JSONObject response = call("GET",
                    API + "/tv/bouquets/freeboxtv/channels", null, true);
            JSONArray result = response.optJSONArray("result");
            if (result != null) {
                for (int i = 0; i < result.length(); i++) {
                    JSONObject entry = result.optJSONObject(i);
                    if (entry == null) {
                        continue;
                    }
                    String uuid = entry.optString("uuid", "");
                    Channel base = channels.get(uuid);
                    if (base == null || !base.available) {
                        continue;
                    }
                    if (entry.has("available")
                            && !entry.optBoolean("available", true)) {
                        continue;
                    }
                    int number = entry.optInt("number", base.number);
                    ordered.add(base.withNumber(number));
                }
            }
        } catch (Exception ignored) {
            // Older boxes may not expose the bouquet endpoint; fall back to
            // the channel map below.
        }

        if (!ordered.isEmpty()) {
            sortChannels(ordered);
            return ordered;
        }

        for (Channel channel : channels.values()) {
            if (channel.available && channel.hasAbo && channel.hasService) {
                ordered.add(channel);
            }
        }
        if (ordered.isEmpty()) {
            ordered.addAll(channels.values());
        }
        sortChannels(ordered);
        return ordered;
    }

    private static void sortChannels(List<Channel> channels) {
        Collections.sort(channels, new Comparator<Channel>() {
            @Override
            public int compare(Channel left, Channel right) {
                if (left.number >= 0 && right.number >= 0
                        && left.number != right.number) {
                    return Integer.compare(left.number, right.number);
                }
                if (left.number >= 0 && right.number < 0) {
                    return -1;
                }
                if (left.number < 0 && right.number >= 0) {
                    return 1;
                }
                return left.name.compareToIgnoreCase(right.name);
            }
        });
    }

    private Map<String, Program> loadCurrentPrograms(List<Channel> channels)
            throws Exception {
        Map<String, Program> programs = new HashMap<>();
        long now = System.currentTimeMillis() / 1000L;
        JSONObject response;
        try {
            response = call("GET", API + "/tv/epg/by_time/" + now, null, true);
        } catch (ApiException e) {
            if (isAuthenticationError(e)) {
                throw e;
            }
            return programs;
        }
        JSONObject result = response.optJSONObject("result");
        if (result == null) {
            return programs;
        }
        for (Channel channel : channels) {
            JSONObject byChannel = result.optJSONObject(channel.uuid);
            if (byChannel == null) {
                continue;
            }
            Program current = null;
            Program next = null;
            Iterator<String> keys = byChannel.keys();
            while (keys.hasNext()) {
                JSONObject object = byChannel.optJSONObject(keys.next());
                if (object == null) {
                    continue;
                }
                Program program = Program.from(object);
                if (program == null) {
                    continue;
                }
                if (program.startSeconds <= now
                        && now < program.startSeconds + program.durationSeconds) {
                    if (current == null
                            || program.startSeconds > current.startSeconds) {
                        current = program;
                    }
                } else if (program.startSeconds > now
                        && (next == null
                        || program.startSeconds < next.startSeconds)) {
                    next = program;
                }
            }
            Program selected = current != null ? current : next;
            if (selected != null) {
                programs.put(channel.uuid, selected);
            }
        }
        return programs;
    }

    private JSONObject call(String method, String path, JSONObject body,
                            boolean authenticated) throws Exception {
        int attempt = 0;
        while (true) {
            attempt++;
            HttpURLConnection connection = null;
            try {
                URL url = new URL("http://" + host + path);
                connection = (HttpURLConnection) url.openConnection();
                connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
                connection.setReadTimeout(READ_TIMEOUT_MS);
                connection.setRequestMethod(method);
                connection.setUseCaches(false);
                connection.setRequestProperty("Accept", "application/json");
                if (authenticated) {
                    String token = sessionToken;
                    if (token == null) {
                        openSession();
                        token = sessionToken;
                    }
                    if (token != null) {
                        connection.setRequestProperty("X-Fbx-App-Auth", token);
                    }
                }
                if (body != null) {
                    byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                    connection.setDoOutput(true);
                    connection.setFixedLengthStreamingMode(bytes.length);
                    connection.setRequestProperty("Content-Type", "application/json");
                    try (OutputStream output = connection.getOutputStream()) {
                        output.write(bytes);
                    }
                }

                int status = connection.getResponseCode();
                InputStream stream = status >= 400
                        ? connection.getErrorStream() : connection.getInputStream();
                String text = readString(stream);
                JSONObject response;
                if (text.isEmpty()) {
                    response = new JSONObject();
                } else {
                    try {
                        response = new JSONObject(text);
                    } catch (JSONException e) {
                        // Captive portals and proxies return HTML or plain
                        // text; report the status instead of a parser error.
                        throw new ApiException("http_" + status, "HTTP " + status);
                    }
                }

                if (status >= 200 && status < 300
                        && response.optBoolean("success", false)) {
                    return response;
                }

                String code = response.optString("error_code", "");
                String message = response.optString("msg", "HTTP " + status);
                if (authenticated && status == 403
                        && "auth_required".equals(code) && attempt <= 2) {
                    openSession();
                    continue;
                }
                throw new ApiException(
                        code.isEmpty() ? "http_" + status : code, message);
            } catch (ApiException e) {
                throw e;
            } catch (Exception e) {
                throw new ApiException("network", networkMessage(e), e);
            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }
        }
    }

    private static boolean isAuthenticationError(ApiException e) {
        return "auth_required".equals(e.code)
                || "invalid_token".equals(e.code)
                || "pending_token".equals(e.code);
    }

    private String networkMessage(Exception e) {
        if (e instanceof UnknownHostException) {
            return context.getString(R.string.fbx_server_not_found);
        }
        if (e instanceof ConnectException) {
            return context.getString(R.string.fbx_server_not_reachable);
        }
        if (e instanceof SocketTimeoutException) {
            return context.getString(R.string.fbx_server_timed_out);
        }
        return context.getString(R.string.fbx_server_unreachable);
    }

    private static String installedVersion(Context context) {
        try {
            String version = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionName;
            return version == null ? "" : version;
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String hmacSha1Hex(String key, String value) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(
                key.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
        byte[] digest = mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            hex.append(String.format(Locale.US, "%02x", b & 0xff));
        }
        return hex.toString();
    }

    private static String readString(InputStream input) throws Exception {
        if (input == null) {
            return "";
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        try (InputStream stream = input) {
            while ((count = stream.read(buffer)) != -1) {
                output.write(buffer, 0, count);
                if (output.size() > MAX_JSON_BYTES) {
                    throw new IOException("JSON response is too large");
                }
            }
        }
        return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }

    private static byte[] readBytes(InputStream input) throws Exception {
        if (input == null) {
            throw new IOException("Empty response");
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        try (InputStream stream = input) {
            while ((count = stream.read(buffer)) != -1) {
                output.write(buffer, 0, count);
                if (output.size() > MAX_IMAGE_BYTES) {
                    throw new IOException("Image is too large");
                }
            }
        }
        return output.toByteArray();
    }

    static final class ApiException extends Exception {
        final String code;

        ApiException(String code, String message) {
            super(message);
            this.code = code;
        }

        ApiException(String code, String message, Throwable cause) {
            super(message, cause);
            this.code = code;
        }
    }

    static final class Guide {
        final List<Channel> channels;
        final Map<String, Program> programs;

        Guide(List<Channel> channels, Map<String, Program> programs) {
            this.channels = channels;
            this.programs = programs;
        }
    }

    static final class Channel {
        final String uuid;
        final String name;
        final String logoPath;
        final int number;
        final boolean available;
        final boolean hasAbo;
        final boolean hasService;

        Channel(String uuid, String name, String logoPath, int number,
                boolean available, boolean hasAbo, boolean hasService) {
            this.uuid = uuid;
            this.name = name;
            this.logoPath = logoPath;
            this.number = number;
            this.available = available;
            this.hasAbo = hasAbo;
            this.hasService = hasService;
        }

        Channel withNumber(int newNumber) {
            return new Channel(uuid, name, logoPath, newNumber,
                    available, hasAbo, hasService);
        }
    }

    static final class Program {
        final String title;
        final String subtitle;
        final String description;
        final String picturePath;
        final String genre;
        final int year;
        final long startSeconds;
        final long durationSeconds;

        Program(String title, String subtitle, String description,
                String picturePath, String genre, int year,
                long startSeconds, long durationSeconds) {
            this.title = title;
            this.subtitle = subtitle;
            this.description = description;
            this.picturePath = picturePath;
            this.genre = genre;
            this.year = year;
            this.startSeconds = startSeconds;
            this.durationSeconds = durationSeconds;
        }

        static Program from(JSONObject object) {
            long start = object.optLong("date", 0);
            long duration = object.optLong("duration", 0);
            if (start <= 0 || duration <= 0) {
                return null;
            }
            String title = firstNonEmpty(
                    object.optString("title", ""),
                    object.optString("name", ""));
            String shortDescription = object.optString("short_desc", "");
            String longDescription = firstNonEmpty(
                    object.optString("long_desc", ""),
                    object.optString("desc", ""));
            String description = combineDescriptions(shortDescription, longDescription);
            String picture = firstNonEmpty(
                    object.optString("picture_big", ""),
                    object.optString("picture", ""),
                    object.optString("image", ""));
            String genre = firstNonEmpty(
                    jsonText(object, "genre"),
                    object.optString("category", ""));
            return new Program(
                    title,
                    object.optString("sub_title", ""),
                    description,
                    picture,
                    genre,
                    object.optInt("year", 0),
                    start,
                    duration);
        }

        long startMillis() {
            return startSeconds * 1000L;
        }

        long endMillis() {
            return (startSeconds + durationSeconds) * 1000L;
        }
    }

    private static String combineDescriptions(String first, String second) {
        String a = first == null ? "" : first.trim();
        String b = second == null ? "" : second.trim();
        if (a.isEmpty()) {
            return b;
        }
        if (b.isEmpty() || b.equals(a) || b.startsWith(a)) {
            return b.isEmpty() ? a : b;
        }
        if (a.startsWith(b)) {
            return a;
        }
        return a + "\n\n" + b;
    }

    private static String jsonText(JSONObject object, String key) {
        Object value = object.opt(key);
        if (value instanceof String) {
            return ((String) value).trim();
        }
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            StringBuilder builder = new StringBuilder();
            for (int i = 0; i < array.length(); i++) {
                Object entry = array.opt(i);
                if (!(entry instanceof String) || ((String) entry).trim().isEmpty()) {
                    continue;
                }
                if (builder.length() > 0) {
                    builder.append(", ");
                }
                builder.append(((String) entry).trim());
            }
            return builder.toString();
        }
        return "";
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) {
                return value.trim();
            }
        }
        return "";
    }
}
