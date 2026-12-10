package pt.avotuga.familia;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signs orders for the grandparent's phone exactly like scripts/remote_order.py
 * (docs/REMOTE_ORDERS.md section 2). Pure JDK on purpose: tools/RemoteSigningSelfTest.java
 * runs it on a plain JVM against the contract's test vectors.
 */
final class RemoteSigning {
    private RemoteSigning() {}

    static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    static final int CODE_LENGTH = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Upper case, spaces and dashes removed; null when it is not 16 characters of the alphabet. */
    static String normalizeCode(String code) {
        if (code == null) return null;
        StringBuilder sb = new StringBuilder(CODE_LENGTH);
        for (char ch : code.toUpperCase(Locale.ROOT).toCharArray()) {
            if (ch == '-' || ch == ' ') continue;
            if (ALPHABET.indexOf(ch) < 0) return null;
            sb.append(ch);
        }
        return sb.length() == CODE_LENGTH ? sb.toString() : null;
    }

    /** "ABCDEFGHJKLMNPQR" -> "ABCD-EFGH-JKLM-NPQR". */
    static String displayCode(String normalized) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < normalized.length(); i++) {
            if (i > 0 && i % 4 == 0) sb.append('-');
            sb.append(normalized.charAt(i));
        }
        return sb.toString();
    }

    /** The signed text: v1, id, elder_id, kind, target, label, args, issued_at joined by \n. */
    static String canonical(String id, String elderId, String kind, String target, String label,
                            String args, long issuedAt) {
        return String.join("\n", "v1", id, elderId, kind, target, label, args, Long.toString(issuedAt));
    }

    /** Base64 (with padding) of HMAC-SHA256(normalized code, canonical text). */
    static String sign(String normalizedCode, String id, String elderId, String kind, String target,
                       String label, String args, long issuedAt) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(normalizedCode.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(canonical(id, elderId, kind, target, label, args, issuedAt)
                    .getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(digest);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    /** Random UUID v4 in lower case. */
    static String newId() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        b[6] = (byte) ((b[6] & 0x0f) | 0x40);
        b[8] = (byte) ((b[8] & 0x3f) | 0x80);
        String h = hex(b);
        return h.substring(0, 8) + "-" + h.substring(8, 12) + "-" + h.substring(12, 16) + "-"
                + h.substring(16, 20) + "-" + h.substring(20);
    }

    static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte x : bytes) sb.append(String.format(Locale.ROOT, "%02x", x & 0xff));
        return sb.toString();
    }

    static String sha256Hex(byte[] bytes) {
        try {
            return hex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * Deterministic JSON object text for the args column: keys in the given order, no spaces,
     * non-ASCII kept as is (like json.dumps(..., ensure_ascii=False, separators=(",", ":"))).
     * pairs = key1, value1, key2, value2...; values are String or Boolean; null values are skipped.
     */
    static String argsJson(Object... pairs) {
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            Object v = pairs[i + 1];
            if (v == null) continue;
            if (sb.length() > 1) sb.append(',');
            quote(sb, String.valueOf(pairs[i]));
            sb.append(':');
            if (v instanceof Boolean) sb.append(((Boolean) v) ? "true" : "false");
            else quote(sb, String.valueOf(v));
        }
        return sb.append('}').toString();
    }

    private static void quote(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (ch < 0x20) sb.append(String.format(Locale.ROOT, "\\u%04x", (int) ch));
                    else sb.append(ch);
            }
        }
        sb.append('"');
    }

    /** One-line text: newlines and repeated spaces collapsed, trimmed, cut to max characters. */
    static String oneLine(String s, int max) {
        String t = s == null ? "" : s.replaceAll("\\s+", " ").trim();
        if (t.codePointCount(0, t.length()) <= max) return t;
        return t.substring(0, t.offsetByCodePoints(0, max)).trim();
    }
}
