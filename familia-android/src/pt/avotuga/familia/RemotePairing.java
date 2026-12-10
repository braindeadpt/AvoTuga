package pt.avotuga.familia;

import android.content.Context;

/**
 * Pairing code per grandparent (docs/REMOTE_ORDERS.md §2): the 16 characters shown on the
 * phone in FAMILIA > Vincular la app de la familia. Kept only on this device, in this app's own
 * prefs keyed by elder id (allowBackup is off), normalized. It is the HMAC key of every order.
 */
final class RemotePairing {
    private RemotePairing() {}

    private static String key(String elderId) {
        return "pair_" + elderId;
    }

    /** Normalized code, or null when this grandparent's phone is not paired with this app. */
    static String code(Context c, String elderId) {
        String v = RemoteCloud.prefs(c).getString(key(elderId), "");
        return RemoteSigning.normalizeCode(v);
    }

    static boolean isPaired(Context c, String elderId) {
        return code(c, elderId) != null;
    }

    /** Saves the code; false when it is not a valid code (nothing saved). */
    static boolean pair(Context c, String elderId, String typed) {
        String norm = RemoteSigning.normalizeCode(typed);
        if (norm == null) return false;
        RemoteCloud.prefs(c).edit().putString(key(elderId), norm).apply();
        return true;
    }

    static void unpair(Context c, String elderId) {
        RemoteCloud.prefs(c).edit().remove(key(elderId)).apply();
    }

    /** "····-····-····-NPQR": enough to recognise it without showing the whole key. */
    static String masked(String normalized) {
        return "····-····-····-" + normalized.substring(12);
    }

    /** Spanish reason why a typed code is not valid (null when it is). */
    static String whyInvalid(String typed) {
        if (RemoteSigning.normalizeCode(typed) != null) return null;
        String t = typed == null ? "" : typed.toUpperCase(java.util.Locale.ROOT).replaceAll("[\\s-]", "");
        if (t.isEmpty()) return "Escribe el código que sale en su móvil.";
        if (t.length() != RemoteSigning.CODE_LENGTH) {
            return "El código tiene 16 letras y números; has escrito " + t.length() + ".";
        }
        return "Ese código no es válido: no lleva las letras I ni O ni los números 0 ni 1. Revísalo.";
    }
}
