package pt.avotuga.familia;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * The HTTP transport of family photo sync. Pure java.net (no android.*, no org.json), so the
 * self-test drives it against a local server. BLOCKING: photo executor only.
 *
 * Every request sends `apikey`, plus `Authorization: Bearer` only for keys starting with eyJ; the
 * key never goes into a URL. Redirects are never followed and nothing is cached. Every request
 * asks for `Accept-Encoding: identity` (on Android this also turns off the transparent gzip), and
 * every body is read only up to a byte cap, whatever Content-Length says.
 */
final class PhotoHttp {
    private PhotoHttp() {}

    static final int CONNECT_TIMEOUT_MS = 15_000;
    static final int READ_TIMEOUT_MS = 60_000;
    /** Cap of a JSON answer (lists, rows, errors). */
    static final int MAX_JSON_BYTES = 512 * 1024;

    /** Headers of an S1 upload: a JPEG, never overwriting (write-once paths). */
    static Map<String, String> uploadHeaders() {
        Map<String, String> h = new java.util.HashMap<>();
        h.put("Content-Type", "image/jpeg");
        h.put("x-upsert", "false");
        return h;
    }

    static final class Response {
        /** HTTP status; 0 when there was no answer (network, timeout, bad URL). */
        final int status;
        /** The body, at most cap + 1 bytes (empty when none). */
        final byte[] body;
        /** More than cap bytes were delivered (the body holds cap + 1 of them). */
        final boolean overCap;
        /** Content-Encoding of the answer other than none or identity. */
        final boolean encoded;
        /** Server Date header (epoch ms), 0 when missing. */
        final long serverDate;
        /** Content-Range header or "". */
        final String contentRange;

        Response(int status, byte[] body, boolean overCap, boolean encoded, long serverDate, String contentRange) {
            this.status = status;
            this.body = body == null ? new byte[0] : body;
            this.overCap = overCap;
            this.encoded = encoded;
            this.serverDate = serverDate;
            this.contentRange = contentRange == null ? "" : contentRange;
        }

        static Response none() {
            return new Response(0, null, false, false, 0, "");
        }

        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    /**
     * One request. url must be http(s); headers may be null; body null = no body; cap = most body
     * bytes the caller accepts (MAX_FILE_BYTES for a photo, MAX_JSON_BYTES otherwise).
     */
    static Response request(String url, String key, String method, Map<String, String> headers,
                            byte[] body, int cap) {
        HttpURLConnection conn = null;
        try {
            URL u = new URL(url);
            if (!"https".equals(u.getProtocol()) && !"http".equals(u.getProtocol())) return Response.none();
            conn = (HttpURLConnection) u.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestMethod(method);
            conn.setRequestProperty("apikey", key);
            if (key.startsWith("eyJ")) conn.setRequestProperty("Authorization", "Bearer " + key);
            conn.setRequestProperty("Accept-Encoding", "identity");
            if (headers != null) for (Map.Entry<String, String> h : headers.entrySet()) {
                conn.setRequestProperty(h.getKey(), h.getValue());
            }
            if (body != null) {
                // Buffered on purpose (bodies are at most 1 MiB): in fixed-length streaming mode a
                // 401 answer's body can be unreadable, and 401 + 42501 (RLS) must not read as BAD_KEY.
                conn.setDoOutput(true);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body);
                }
            }
            int status = conn.getResponseCode();
            String enc = conn.getHeaderField("Content-Encoding");
            boolean encoded = enc != null && !enc.trim().isEmpty() && !"identity".equalsIgnoreCase(enc.trim());
            long date = conn.getHeaderFieldDate("Date", 0L);
            String range = conn.getHeaderField("Content-Range");
            if (encoded) return new Response(status, null, false, true, date, range);
            InputStream is = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            byte[] read = readCapped(is, cap);
            boolean over = read.length > cap;
            return new Response(status, read, over, false, date, range);
        } catch (IOException | RuntimeException e) {
            return Response.none();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Reads at most cap + 1 bytes and stops (the caller treats cap + 1 as too much). */
    static byte[] readCapped(InputStream is, int cap) throws IOException {
        if (is == null) return new byte[0];
        try (InputStream in = is) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(cap + 1, 64 * 1024));
            byte[] buf = new byte[16 * 1024];
            int total = 0;
            while (total <= cap) {
                int n = in.read(buf, 0, Math.min(buf.length, cap + 1 - total));
                if (n < 0) break;
                out.write(buf, 0, n);
                total += n;
            }
            return out.toByteArray();
        }
    }
}
