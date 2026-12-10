package pt.avotuga.familia;

import java.util.Locale;

/**
 * Count-dependent copy of photo sync (es-ES, spec §3.5): one photo is singular. Pure Java, so
 * tools/photo_rules_selftest.sh checks it on a plain JVM.
 */
final class PhotoCopy {
    private PhotoCopy() {}

    /** Estado card queue line while photos are being prepared or sent. */
    static String sending(int n) {
        return n == 1 ? "Enviando 1 foto…" : String.format(Locale.ROOT, "Enviando %d fotos…", n);
    }

    /** Estado card queue line when every queued photo waits for the network. */
    static String waiting(int n) {
        return n == 1 ? "1 foto esperando conexión. Se enviará sola."
                : String.format(Locale.ROOT, "%d fotos esperando conexión. Se enviarán solas.", n);
    }

    /** Estado card backfill line: face or box photos kept only on this device. */
    static String backfill(int n) {
        return n == 1 ? "Tienes 1 foto de una cara o de una caja guardada solo en este móvil."
                : String.format(Locale.ROOT, "Tienes %d fotos de caras o cajas guardadas solo en este móvil.", n);
    }

    /** The backfill button. */
    static String backfillButton(int n) {
        return n == 1 ? "Mandarla a su móvil" : "Mandarlas a su móvil";
    }
}
