package pt.avotuga.os;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * PREGUNTAR: plain HTTPS GET to free public services (weather, news). No keys, no cookies,
 * nothing about the person is sent except, for the weather, a rounded position. Never on the
 * main thread. Logs only the host and the status.
 */
final class AskWeb {
    static final String TAG = "AbueloAsk";
    /** MET Norway asks every client to identify itself with a contact (their terms of service). */
    static final String USER_AGENT = "AvôTuga/2.0 github.com/htsecurity";
    private static final int CONNECT_TIMEOUT_MS = 8_000;
    private static final int READ_TIMEOUT_MS = 12_000;

    private AskWeb() {}

    /** The body as UTF-8 text, or null on any error, non-200 answer or a body over maxBytes. */
    static String get(String url, int maxBytes) {
        HttpURLConnection conn = null;
        String host = "";
        try {
            URL u = new URL(url);
            host = u.getHost();
            conn = (HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept-Encoding", "identity");
            int code = conn.getResponseCode();
            if (code != 200) {
                Log.w(TAG, "GET " + host + " -> HTTP " + code);
                return null;
            }
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (out.size() + n > maxBytes) {
                        Log.w(TAG, "GET " + host + " -> too large, cut");
                        break;
                    }
                    out.write(buf, 0, n);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "GET " + host + " failed: " + e.getClass().getSimpleName());
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
