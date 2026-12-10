package pt.avotuga.os;

import android.content.Context;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Minimal PostgREST client for the remote-control tables (elder_commands, elder_apps) and the
 * family alert call, with the same cloud the sync uses. Never logs keys, hosts, filter values
 * or bodies: only path + status.
 */
final class CloudApi {
    static final String TAG = "AbueloRemote";
    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 20000;
    private static final int MAX_RESPONSE_BYTES = 4 * 1024 * 1024;

    /** HTTP status (or -1 on a network error) and the response text ("" when none). */
    static final class Response {
        final int code;
        final String body;

        Response(int code, String body) {
            this.code = code;
            this.body = body == null ? "" : body;
        }

        boolean ok() {
            return code >= 200 && code < 300;
        }

        /** PostgREST's answer for a table this cloud does not have (PGRST205; 42P01 on older servers). */
        boolean missingTable() {
            return code == 404 && (body.contains("PGRST205") || body.contains("42P01"));
        }
    }

    private CloudApi() {}

    static boolean isConfigured(Context c) {
        return !AbueloStore.supabaseUrl(c).isEmpty() && !AbueloStore.supabaseAnonKey(c).isEmpty()
                && !AbueloStore.elderId(c).isEmpty();
    }

    static String enc(String v) {
        try {
            return URLEncoder.encode(v, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            return v;
        }
    }

    /** Calls <supabase_url>/rest/v1/<pathAndQuery>. Must run off the main thread. */
    static Response rest(Context c, String method, String pathAndQuery, String jsonBody, String prefer) {
        return send(c, method, "/rest/v1/" + pathAndQuery, jsonBody, prefer);
    }

    /** Calls <supabase_url><pathAndQuery> with the cloud's key. Must run off the main thread. */
    static Response send(Context c, String method, String pathAndQuery, String jsonBody, String prefer) {
        String base = AbueloStore.supabaseUrl(c);
        String key = AbueloStore.supabaseAnonKey(c);
        if (base.isEmpty() || key.isEmpty()) return new Response(-1, "");
        String path = pathAndQuery.split("\\?", 2)[0];
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(base + pathAndQuery).openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestMethod(method);
            conn.setRequestProperty("apikey", key);
            // Legacy anon keys are JWTs and also go as Bearer; sb_publishable_ keys only in apikey.
            if (key.startsWith("eyJ")) conn.setRequestProperty("Authorization", "Bearer " + key);
            conn.setRequestProperty("Content-Type", "application/json");
            if (prefer != null) conn.setRequestProperty("Prefer", prefer);
            if (jsonBody != null) {
                conn.setDoOutput(true);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = conn.getResponseCode();
            InputStream is = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            String body = is == null ? "" : readCapped(is);
            if (code < 200 || code >= 300) Log.w(TAG, method + " " + path + " -> HTTP " + code);
            return new Response(code, body);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, method + " " + path + " failed: " + e.getClass().getSimpleName());
            return new Response(-1, "");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readCapped(InputStream is) throws IOException {
        try (InputStream in = is) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (out.size() + n > MAX_RESPONSE_BYTES) throw new IOException("response too large");
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
