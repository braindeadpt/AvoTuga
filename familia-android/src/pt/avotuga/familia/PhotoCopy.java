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
        return n == 1 ? "A enviar 1 foto…" : String.format(Locale.ROOT, "A enviar %d fotos…", n);
    }

    /** Estado card queue line when every queued photo waits for the network. */
    static String waiting(int n) {
        return n == 1 ? "1 foto à espera de ligação. É enviada sozinha."
                : String.format(Locale.ROOT, "%d fotos à espera de ligação. São enviadas sozinhas.", n);
    }

    /** Estado card backfill line: face or box photos kept only on this device. */
    static String backfill(int n) {
        return n == 1 ? "Tens 1 foto de uma cara ou de uma caixa guardada só neste telemóvel."
                : String.format(Locale.ROOT, "Tens %d fotos de caras ou caixas guardadas só neste telemóvel.", n);
    }

    /** The backfill button. */
    static String backfillButton(int n) {
        return n == 1 ? "Enviá-la para o telemóvel" : "Enviá-las para o telemóvel";
    }
}
