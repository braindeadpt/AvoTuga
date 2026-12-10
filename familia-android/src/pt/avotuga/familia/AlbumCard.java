package pt.avotuga.familia;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Estado card «Fotos para su móvil»: album counter, sending queue, send and backfill buttons. */
final class AlbumCard {
    private AlbumCard() {}

    static View build(MainActivity a, FamilyStore store, Models.Elder e) {
        LinearLayout card = Ui.card(a);
        card.addView(Ui.cardHeader(a, "Fotos para su móvil",
                "Salen en su álbum FOTOS y, mientras se carga el móvil, como marco de fotos.",
                R.drawable.ic_smartphone, Ui.PHOTOS_BLUE));
        if (!store.isCloudConfigured() || e.isSample || !PhotoRules.isValidElderId(e.id)) {
            line(a, card, "Conecta la nube para mandarle fotos.");
            return card;
        }
        PhotoOutbox o = PhotoOutbox.get(a);
        PhotoFetches.AlbumState st = o.fetches.album(e.id);
        if (st != null && st.cat == PhotoRules.Cat.NOT_READY) {
            line(a, card, "La nube todavía no está preparada para fotos.");
            return card;
        }

        int shown = 0;
        Set<String> listed = new HashSet<>();
        if (st != null) {
            for (PhotoCloud.AlbumRow r : st.rows) {
                if (o.fetches.isHidden(r.id)) continue;
                shown++;
                listed.add(r.id);
            }
        }
        int sending = o.preparing(e.id);
        int offline = 0;
        boolean full = PhotoRules.albumFull(shown);
        for (PhotoJob j : o.jobsFor(e.id)) {
            if (!PhotoJob.OP_ALBUM_ADD.equals(j.op)) continue;
            // Already in her album (R2 landed, its answer was lost): counted once, as an album photo.
            if (j.isFinished() || listed.contains(j.uuid())) continue;
            sending++;
            if (PhotoRules.Cat.OFFLINE.name().equals(j.error)) offline++;
        }
        if (st != null && st.cat == PhotoRules.Cat.OK) {
            line(a, card, shown == 0 ? "Todavía no le has mandado fotos."
                    : String.format(Locale.ROOT, "%d de 60 fotos en su álbum", shown));
        }
        if (sending > 0) {
            line(a, card, offline == sending ? PhotoCopy.waiting(sending) : PhotoCopy.sending(sending));
        }
        if (full) line(a, card, "Su álbum ya tiene 60 fotos. Quita alguna para mandar más.");

        LinearLayout buttons = Ui.row(a);
        buttons.addView(Ui.primaryButton(a, "Mandar fotos", Ui.PHOTOS_BLUE, v -> AlbumSheet.startSend(a, e.id)), Ui.weight1());
        buttons.addView(Ui.hspace(a, 10));
        buttons.addView(Ui.secondaryButton(a, "Ver y quitar", Ui.PHOTOS_BLUE, v -> AlbumSheet.show(a, e.id)), Ui.wrap());
        LinearLayout.LayoutParams blp = Ui.matchWrap();
        blp.topMargin = Ui.dp(a, 12);
        card.addView(buttons, blp);

        int local = o.localOnlyCount(store, e.id);
        if (local > 0) {
            line(a, card, PhotoCopy.backfill(local));
            LinearLayout.LayoutParams llp = Ui.wrap();
            llp.topMargin = Ui.dp(a, 6);
            card.addView(Ui.secondaryButton(a, PhotoCopy.backfillButton(local), Ui.PHOTOS_BLUE,
                    v -> o.sendLocalOnly(store, e.id)), llp);
        }
        line(a, card, "Las verá de la más nueva a la más antigua. Sin wifi, cada foto gasta en su móvil como medio mega de datos.");
        line(a, card, "Las fotos viajan sin la ubicación ni los datos de la cámara y se guardan en vuestra nube familiar. Manda solo fotos de personas que estén de acuerdo.");
        return card;
    }

    private static void line(MainActivity a, LinearLayout card, String text) {
        TextView t = Ui.caption(a, text);
        t.setPadding(0, Ui.dp(a, 8), 0, 0);
        card.addView(t, Ui.matchWrap());
    }
}
