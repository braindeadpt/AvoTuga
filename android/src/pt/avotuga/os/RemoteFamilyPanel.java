package pt.avotuga.os;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Family panel section: pairing code («Vincular la app de la familia»), the custom home buttons
 * with «Quitar», and the last 3 remote orders with their result. Same views as FamilyActivity (FamilyPanelViews).
 */
final class RemoteFamilyPanel {
    private RemoteFamilyPanel() {}

    static void add(Activity a, LinearLayout col, Runnable rerender) {
        col.addView(header(a, "App da família (à distância)"));
        addPairing(a, col);
        addButtonsList(a, col, rerender);
        addRecentOrders(a, col);
        addCredits(a, col);
    }

    // ---- Data credits (weather and news sources) ----

    private static void addCredits(Activity a, LinearLayout col) {
        col.addView(FamilyPanelViews.paragraph(a, AskWeather.CREDIT
                + ". Notícias: títulos RSS da RTP, do Público ou do Observador."), FamilyPanelViews.params(a, 16));
    }

    // ---- Pairing code ----

    private static void addPairing(Activity a, LinearLayout col) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setVisibility(View.GONE);
        int pad = Ui.dp(a, 14);
        box.setPadding(pad, pad, pad, pad);
        box.setBackground(Ui.rounded(a, R.color.attention_bg, 16));

        TextView help = Ui.text(a, "Na app da família, toca em «Ligar ao telemóvel» e escreve este código:",
                Ui.Type.CAPTION, R.color.attention_ink);
        box.addView(help);
        // The size comes from the autosize range below (18-34 dp), as before.
        TextView code = Ui.text(a, "", Ui.Type.HERO, R.color.ink);
        code.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        code.setGravity(Gravity.CENTER);
        code.setMaxLines(1);
        code.setAutoSizeTextTypeUniformWithConfiguration(18, 34, 1, android.util.TypedValue.COMPLEX_UNIT_DIP);
        code.setTextIsSelectable(true);
        code.setPadding(0, Ui.dp(a, 12), 0, Ui.dp(a, 12));
        box.addView(code, matchWrap());
        TextView note = FamilyPanelViews.paragraph(a, "Quem tiver este código pode mandar ordens a este telemóvel. "
                + "Não o partilhes fora da família.");
        box.addView(note);
        addBtn(a, box, "Gerar um código novo", () -> confirmNewCode(a, code));

        addBtn(a, col, "Ligar a app da família", () -> {
            if (RemoteStore.pairingCode(a).isEmpty()) RemoteStore.regeneratePairingCode(a);
            code.setText(RemoteSigning.formatCode(RemoteStore.pairingCode(a)));
            box.setVisibility(box.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        });
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = Ui.dp(a, 8);
        col.addView(box, lp);
    }

    private static void confirmNewCode(Activity a, TextView code) {
        FamilyActivity panel = a instanceof FamilyActivity ? (FamilyActivity) a : null;
        AlertDialog dialog = new AlertDialog.Builder(a)
                .setTitle("Gerar um código novo?")
                .setMessage("A app da família deixará de poder mandar ordens a este telemóvel "
                        + "até escreverem o código novo nela.")
                .setPositiveButton("Sim, gerar", (d, w) -> {
                    if (panel != null && !panel.panelOpen()) return;
                    RemoteStore.regeneratePairingCode(a);
                    code.setText(RemoteSigning.formatCode(RemoteStore.pairingCode(a)));
                })
                .setNegativeButton("Cancelar", null)
                .create();
        // The panel closes it when it locks again (screen off, a call), so it never sits on the gate.
        if (panel != null) panel.showTracked(dialog);
        else dialog.show();
    }

    // ---- Custom buttons ----

    private static void addButtonsList(Activity a, LinearLayout col, Runnable rerender) {
        List<RemoteStore.CustomButton> buttons = RemoteStore.buttons(a);
        col.addView(subHeader(a, "Botões próprios no início (" + buttons.size() + " de "
                + RemoteStore.MAX_BUTTONS + "):"));
        if (buttons.isEmpty()) {
            col.addView(FamilyPanelViews.paragraph(a, "Nenhum. A família põe-nos a partir da app."));
            return;
        }
        for (RemoteStore.CustomButton b : buttons) {
            String what = b.isWeb() ? b.url : PackageOps.appLabel(a, b.packageName);
            addBtn(a, col, "Tirar «" + b.label + "» · " + what, () -> {
                RemoteStore.removeButton(a, b.itemId);
                RemoteState.changed(a);
                RemoteInventory.requestUploadIfChanged(a);
                rerender.run();
            });
        }
    }

    // ---- Last orders ----

    private static void addRecentOrders(Activity a, LinearLayout col) {
        List<RemoteStore.RecentOrder> orders = RemoteStore.recentOrders(a);
        col.addView(subHeader(a, "Últimas ordens recebidas:"));
        if (orders.isEmpty()) {
            col.addView(FamilyPanelViews.paragraph(a, "Ainda nenhuma."));
            return;
        }
        SimpleDateFormat hm = new SimpleDateFormat("dd/MM HH:mm", new Locale("pt", "PT"));
        for (RemoteStore.RecentOrder o : orders) {
            String line = statusWord(o.status) + " · " + hm.format(new Date(o.atMs)) + " · " + kindName(o.kind)
                    + (o.target.isEmpty() ? "" : " " + o.target) + "\n" + o.result;
            TextView t = Ui.text(a, line, Ui.Type.CAPTION, R.color.ink);
            int pad = Ui.dp(a, 12);
            t.setPadding(pad, pad, pad, pad);
            t.setBackground(Ui.rounded(a, R.color.surface, 16));
            LinearLayout.LayoutParams lp = matchWrap();
            lp.topMargin = Ui.dp(a, 6);
            col.addView(t, lp);
        }
    }

    private static String statusWord(String status) {
        switch (status) {
            case RemoteOrder.Outcome.DONE:
                return "Feito";
            case RemoteOrder.Outcome.REJECTED:
                return "Rechazado";
            default:
                return "Não foi possível";
        }
    }

    static String kindName(String kind) {
        switch (kind) {
            case "hide_app": return "Ocultar";
            case "show_app": return "Mostrar";
            case "open_app": return "Abrir";
            case "add_button": return "Pôr botão";
            case "remove_button": return "Tirar botão";
            case "refresh_apps": return "Atualizar a lista";
            default: return kind;
        }
    }

    // ---- Small views (same look as FamilyActivity) ----

    private static TextView header(Activity a, String title) {
        return FamilyPanelViews.sectionHeader(a, title);
    }

    private static TextView subHeader(Activity a, String title) {
        TextView t = Ui.text(a, title, Ui.Type.CAPTION, R.color.ink);
        t.setTypeface(Ui.font(a, Ui.WEIGHT_HEAVY));
        t.setPadding(0, Ui.dp(a, 16), 0, Ui.dp(a, 4));
        return t;
    }

    private static void addBtn(Activity a, LinearLayout col, String label, Runnable action) {
        col.addView(FamilyPanelViews.button(a, label, action), FamilyPanelViews.params(a, 10));
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }
}
