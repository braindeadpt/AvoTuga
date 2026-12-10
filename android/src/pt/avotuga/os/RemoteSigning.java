package pt.avotuga.os;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signing rules for family orders (docs/REMOTE_ORDERS.md §2). Pure Java on purpose: no
 * android.* imports, so it can be checked on a plain JVM against the documented test vectors.
 */
final class RemoteSigning {
    static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    static final int CODE_LENGTH = 16;
    static final long MAX_AGE_MS = 48L * 60 * 60 * 1000;
    static final long MAX_FUTURE_MS = 10L * 60 * 1000;
    private static final String HMAC = "HmacSHA256";
    private static final SecureRandom RANDOM = new SecureRandom();

    private RemoteSigning() {}

    /** Upper case without spaces or dashes; null unless exactly 16 characters of the alphabet. */
    static String normalizeCode(String code) {
        if (code == null) return null;
        StringBuilder sb = new StringBuilder(CODE_LENGTH);
        String upper = code.toUpperCase(java.util.Locale.ROOT);
        for (int i = 0; i < upper.length(); i++) {
            char ch = upper.charAt(i);
            if (ch == ' ' || ch == '-') continue;
            if (ALPHABET.indexOf(ch) < 0) return null;
            sb.append(ch);
        }
        return sb.length() == CODE_LENGTH ? sb.toString() : null;
    }

    /** Shows a normalized code as XXXX-XXXX-XXXX-XXXX. */
    static String formatCode(String normalized) {
        if (normalized == null || normalized.length() != CODE_LENGTH) return "";
        return normalized.substring(0, 4) + "-" + normalized.substring(4, 8) + "-"
                + normalized.substring(8, 12) + "-" + normalized.substring(12, 16);
    }

    /** A fresh 16-character code (80 bits) from SecureRandom, already normalized. */
    static String newCode() {
        StringBuilder sb = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        return sb.toString();
    }

    static String canonical(String id, String elderId, String kind, String target, String label,
                            String args, long issuedAt) {
        return "v1\n" + id + "\n" + elderId + "\n" + kind + "\n" + target + "\n" + label + "\n"
                + args + "\n" + issuedAt;
    }

    /** Base64 (standard, padded) HMAC-SHA256 of the canonical text; null if the code is invalid. */
    static String sign(String code, String id, String elderId, String kind, String target,
                       String label, String args, long issuedAt) {
        String norm = normalizeCode(code);
        if (norm == null) return null;
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(norm.getBytes(StandardCharsets.UTF_8), HMAC));
            byte[] raw = mac.doFinal(canonical(id, elderId, kind, target, label, args, issuedAt)
                    .getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(raw);
        } catch (GeneralSecurityException e) {
            return null;
        }
    }

    /** Constant-time comparison of the expected and received signatures. */
    static boolean signatureMatches(String expected, String received) {
        if (expected == null || received == null) return false;
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                received.getBytes(StandardCharsets.US_ASCII));
    }

    /** issued_at must lie between now - 48 h and now + 10 min. */
    static boolean isFresh(long issuedAt, long nowMs) {
        return issuedAt >= nowMs - MAX_AGE_MS && issuedAt <= nowMs + MAX_FUTURE_MS;
    }
}
