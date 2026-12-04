package fr.tangoman.freeremote;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Minimal client for the legacy Freebox HTTP remote API.
 */
final class FreeboxClient {

    private static final int CONNECT_TIMEOUT_MS = 3000;
    private static final int READ_TIMEOUT_MS = 5000;

    private FreeboxClient() {
    }

    static FreeboxDevice probe(String host) {
        try {
            List<Channel> channels = loadChannels(host);
            return new FreeboxDevice(host, channels);
        } catch (Exception ignored) {
            return null;
        }
    }

    static List<Channel> loadChannels(String host) throws Exception {
        HttpURLConnection connection = open("http://" + host + "/pub/channels");
        try {
            int status = connection.getResponseCode();
            if (status != 200) {
                throw new IllegalStateException("HTTP " + status);
            }
            String body = read(connection.getInputStream());
            JSONArray array = new JSONArray(body);
            List<Channel> channels = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.getJSONObject(i);
                channels.add(new Channel(object.optInt("id"), object.optString("name")));
            }
            return channels;
        } finally {
            connection.disconnect();
        }
    }

    static boolean sendKey(String host, String code, String key, boolean longPress) {
        try {
            String encodedCode = URLEncoder.encode(code == null ? "" : code, "UTF-8");
            String url = "http://" + host + "/pub/remote_control?key="
                    + URLEncoder.encode(key, "UTF-8")
                    + "&long=" + (longPress ? "1" : "0")
                    + "&code=" + encodedCode;
            HttpURLConnection connection = open(url);
            try {
                return connection.getResponseCode() == 200;
            } finally {
                connection.disconnect();
            }
        } catch (Exception ignored) {
            return false;
        }
    }

    static boolean sendChannel(String host, String code, int channel) {
        if (channel < 0 || channel > 999) {
            return false;
        }
        String digits = Integer.toString(channel);
        for (int i = 0; i < digits.length(); i++) {
            if (!sendKey(host, code, String.valueOf(digits.charAt(i)), true)) {
                return false;
            }
        }
        return true;
    }

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(READ_TIMEOUT_MS);
        connection.setRequestMethod("GET");
        connection.setUseCaches(false);
        return connection;
    }

    private static String read(InputStream inputStream) throws Exception {
        StringBuilder builder = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
            char[] buffer = new char[4096];
            int count;
            while ((count = reader.read(buffer)) != -1) {
                builder.append(buffer, 0, count);
            }
        }
        return builder.toString();
    }

    static final class FreeboxDevice {
        final String host;
        final List<Channel> channels;

        FreeboxDevice(String host, List<Channel> channels) {
            this.host = host;
            this.channels = channels;
        }
    }

    static final class Channel {
        final int id;
        final String name;

        Channel(int id, String name) {
            this.id = id;
            this.name = name;
        }

        @Override
        public String toString() {
            return name;
        }
    }
}
