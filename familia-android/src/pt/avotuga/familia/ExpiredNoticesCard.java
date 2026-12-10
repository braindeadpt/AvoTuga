package pt.avotuga.familia;

import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.TimeZone;

/**
 * Estado card «Avisos que ya no ve» (spec D27): missed calls and messages that left her screens
 * in the last 7 days. Her phone hides a notice after 12-48 h, or 2 h after she opened it; a
 * message from a clinic she does not have in her contacts would otherwise be lost for good.
 * Each row says who and when («Mensaje de Pilar · ayer 10:32»), never the text: the cloud does not
 * keep it. Tap a contact's row to call them from this phone; hold a row to remove it from this list.
 */
final class ExpiredNoticesCard {
    private ExpiredNoticesCard() {}

    private static WeakReference<LinearLayout> live = new WeakReference<>(null);

    static View build(MainActivity a, FamilyStore store, Models.Elder e) {
        LinearLayout card = Ui.card(a);
        card.setTag(e.id);
        // Only clouds with migration 012 have the list; before the first answer nothing is shown.
        if (!store.isCloudConfigured() || e.isSample || !HomeV2.supported(e)) {
            card.setVisibility(View.GONE);
            return card;
        }
        live = new WeakReference<>(card);
        fill(a, store, e.id, card);
        HomeV2.refresh(store, e.id, false, () -> refill(e.id));
        return card;
    }

    private static void refill(String elderId) {
        LinearLayout card = live.get();
        if (card == null || !card.isAttachedToWindow() || !elderId.equals(card.getTag())) return;
        if (!(card.getContext() instanceof MainActivity)) return;
        MainActivity a = (MainActivity) card.getContext();
        fill(a, a.store(), elderId, card);
    }

    private static void fill(MainActivity a, FamilyStore store, String elderId, LinearLayout card) {
        card.removeAllViews();
        List<HomeV2.ExpiredNotice> list = HomeV2.notices(elderId);
        String error = HomeV2.noticesError(elderId);
        card.setVisibility(list == null && error == null ? View.GONE : View.VISIBLE);
        card.addView(Ui.cardHeader(a, "Avisos que ya no ve",
                "Llamadas perdidas y mensajes que ya se quitaron de su pantalla (últimos 7 días).",
                R.drawable.ic_bell, Ui.ORANGE));
        if (error != null) {
            line(a, card, "No se pudieron leer: " + error);
            return;
        }
        if (list == null) return;
        if (list.isEmpty()) {
            line(a, card, "Ninguno en los últimos 7 días.");
            return;
        }
        for (HomeV2.ExpiredNotice n : list) {
            card.addView(Ui.divider(a, 0));
            card.addView(row(a, store, elderId, n));
        }
    }

    private static View row(MainActivity a, FamilyStore store, String elderId, HomeV2.ExpiredNotice n) {
        String title = NoticeText.line(n.isCall(), n.known, n.sender, n.phone, n.count, n.happenedAt,
                System.currentTimeMillis(), TimeZone.getDefault());
        LinearLayout r = Ui.row(a);
        r.setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 10));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(a, 22), Ui.dp(a, 22));
        ilp.rightMargin = Ui.dp(a, 12);
        r.addView(Ui.icon(a, n.isCall() ? R.drawable.ic_call : R.drawable.ic_message,
                n.known ? Ui.CALL_GREEN : Ui.ORANGE, 22), ilp);

        LinearLayout col = Ui.vertical(a);
        col.addView(Ui.text(a, title, 15, Ui.TEXT, true));
        String meta = (n.known ? "De sus contactos" : "Número que no conoce") + (n.seenAt > 0 ? " · Lo vio" : " · No lo abrió");
        col.addView(Ui.caption(a, meta));
        r.addView(col, Ui.weight1());

        // Call back only a contact: a stranger's number is never shown or dialled.
        String digits = NoticeText.dialable(n.known, n.phone);
        if (!digits.isEmpty()) {
            Ui.makePressable(r, v -> a.startExternal(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", digits, null)),
                    "No hay ninguna app de teléfono en este móvil."));
        }
        r.setOnLongClickListener(v -> {
            Ui.confirm(a, "¿Quitar este aviso de la lista?", "Se quita de esta lista en todos los móviles de la familia. En su móvil no cambia nada.",
                    "Quitar", () -> HomeV2.deleteNotice(store, elderId, n.id, () -> refill(elderId)));
            return true;
        });
        r.setContentDescription(title + ". " + meta + (digits.isEmpty() ? "" : ". Toca para llamar."));
        r.setLayoutParams(Ui.matchWrap());
        return r;
    }

    private static void line(MainActivity a, LinearLayout card, String text) {
        TextView t = Ui.caption(a, text);
        t.setPadding(0, Ui.dp(a, 6), 0, 0);
        card.addView(t, Ui.matchWrap());
    }
}
