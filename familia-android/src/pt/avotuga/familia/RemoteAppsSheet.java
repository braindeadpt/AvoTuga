package pt.avotuga.familia;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * "Apps de su móvil": full-screen sheet to manage the apps of the grandparent's phone from here
 * (docs/REMOTE_ORDERS.md). Reads elder_apps / elder_commands every 5 s while open and redraws only
 * the parts whose data changed, so the forms keep what is being typed. Sections: status and
 * pairing, buttons on the home screen, the app list (RemoteAppsList), the web button form
 * (RemoteWebButtonForm), latest orders and "Actualizar lista".
 */
final class RemoteAppsSheet {
    static final long POLL_MS = 5_000;
    static final int MAX_HOME_BUTTONS = 4;

    final MainActivity a;
    final String elderId;
    final String name;
    final Ui.Sheet sheet;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poll = this::pollNow;
    private boolean open = true;
    /** The app is in the background (MainActivity.onPause): no polling until it comes back. */
    private boolean paused;
    /** The activity is going away: closing must not rebuild it. */
    private boolean closedByActivity;
    /** An order is on its way to the cloud: further sends wait, so a double tap never queues it twice. */
    private boolean sending;
    private boolean loading;
    private boolean iconsAsked;

    RemoteCloud.SheetData data;
    private String loadError;
    private final Map<String, String> iconStamps = new HashMap<>();
    private final Map<String, Bitmap> icons = new HashMap<>();

    private final LinearLayout statusBox;
    private final LinearLayout homeBox;
    private final LinearLayout appsBox;
    private final LinearLayout ordersBox;
    private final Map<LinearLayout, String> shown = new HashMap<>();
    private final RemoteAppsList list;

    /** The sheet on screen, so MainActivity can pause, resume and close it (through RemoteSection). */
    private static RemoteAppsSheet current;

    static void show(MainActivity a, String elderId) {
        // A double tap on the card opens it once (two sheets would both poll).
        if (current != null && current.open) return;
        current = new RemoteAppsSheet(a, elderId);
        current.sheet.show();
    }

    /** MainActivity.onPause: stops the 5 s poll while the app is in the background. */
    static void pauseOpen() {
        if (current == null) return;
        current.paused = true;
        current.handler.removeCallbacks(current.poll);
    }

    /** MainActivity.onResume: polls again at once. */
    static void resumeOpen() {
        if (current == null || !current.paused) return;
        current.paused = false;
        current.pollNow();
    }

    /** MainActivity.onDestroy: closes the sheet so it neither polls nor keeps the activity alive. */
    static void closeOpen() {
        RemoteAppsSheet s = current;
        current = null;
        if (s == null) return;
        s.closedByActivity = true;
        s.stop();
        try {
            s.sheet.dialog.dismiss();
        } catch (RuntimeException ignored) {
            // the window is already gone
        }
    }

    private RemoteAppsSheet(MainActivity a, String elderId) {
        this.a = a;
        this.elderId = elderId;
        Models.Elder e = a.store().elder(elderId);
        this.name = e != null ? e.name : "su móvil";
        sheet = new Ui.Sheet(a, "Apps de su móvil", null);
        sheet.setCancelLabel("Hecho");
        list = new RemoteAppsList(this);
        LinearLayout body = sheet.body();
        statusBox = box(body);
        body.addView(Ui.sectionHeader(a, "En su pantalla de inicio"));
        homeBox = box(body);
        body.addView(Ui.sectionHeader(a, "Sus apps"));
        appsBox = box(body);
        RemoteWebButtonForm.addWebSection(this, body);
        body.addView(Ui.sectionHeader(a, "Últimas órdenes"));
        ordersBox = box(body);
        LinearLayout.LayoutParams rlp = Ui.matchWrap();
        rlp.topMargin = Ui.dp(a, 4);
        rlp.bottomMargin = Ui.dp(a, 24);
        body.addView(Ui.primaryButton(a, "Actualizar lista", Ui.ACCENT, v -> sendFrom((TextView) v, "refresh_apps", "",
                "", "{}", "Pedido a su móvil que vuelva a enviar sus apps.", null)), rlp);
        renderAll();
        sheet.dialog.setOnDismissListener(d -> {
            if (current == this) current = null;
            stop();
            RemoteCloud.invalidateSummary(elderId);
            if (!closedByActivity) a.rebuild();
        });
        pollNow();
    }

    private void stop() {
        open = false;
        handler.removeCallbacksAndMessages(null);
    }

    LinearLayout box(LinearLayout body) {
        LinearLayout b = Ui.vertical(a);
        body.addView(b, Ui.matchWrap());
        return b;
    }

    // ------------------------------------------------------------------------------------------
    // Polling

    void pollNow() {
        handler.removeCallbacks(poll);
        if (!open || paused) return;
        RemoteCloud.Creds creds = RemoteCloud.Creds.of(a.store());
        if (creds == null) {
            loadError = "Conecta la nube en «Conexión con los móviles» para ver y manejar sus apps.";
            renderAll();
            return;
        }
        if (loading) {
            handler.postDelayed(poll, POLL_MS);
            return;
        }
        loading = true;
        RemoteCloud.loadSheet(a, creds, elderId, iconsToFetch(), (d, error) -> {
            loading = false;
            if (!open) return;
            if (error == null) {
                data = d;
                takeIcons(d);
            }
            loadError = error;
            renderAll();
            if (!paused) handler.postDelayed(poll, POLL_MS);
        });
    }

    private List<String> iconsToFetch() {
        List<String> out = new ArrayList<>();
        if (data == null) return out;
        for (RemoteCloud.AppItem it : data.apps) {
            if (!it.updatedAt.equals(iconStamps.get(it.itemId))) out.add(it.itemId);
        }
        return out;
    }

    private void takeIcons(RemoteCloud.SheetData d) {
        for (RemoteCloud.AppItem it : d.apps) {
            if (!d.icons.containsKey(it.itemId)) continue;
            iconStamps.put(it.itemId, it.updatedAt);
            icons.put(it.itemId, decodeIcon(d.icons.get(it.itemId)));
        }
        // First load: the icons come on the next poll (the ids were not known yet).
        if (!iconsAsked && !d.apps.isEmpty()) {
            iconsAsked = true;
            handler.post(this::pollNow);
        }
    }

    private static Bitmap decodeIcon(String b64) {
        if (b64 == null || b64.isEmpty()) return null;
        try {
            byte[] bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    Bitmap icon(String itemId) {
        return icons.get(itemId);
    }

    // ------------------------------------------------------------------------------------------
    // Rendering (each box only when its content changed)

    private void renderAll() {
        render(statusBox, statusKey(), this::fillStatus);
        render(homeBox, "home|" + (data == null ? "" : list.homeKey()) + "|" + loadError, () -> list.fillHome(homeBox));
        render(appsBox, appsRenderKey(), () -> list.fillApps(appsBox));
        render(ordersBox, "orders|" + ordersKey() + "|" + loadError, this::fillOrders);
    }

    private String appsRenderKey() {
        String key = "apps|" + (data == null ? "" : list.appsKey()) + "|" + loadError;
        return key;
    }

    /** Redraws a box only when its key changed. */
    void render(LinearLayout box, String key, Runnable fill) {
        if (key.equals(shown.get(box))) return;
        shown.put(box, key);
        box.removeAllViews();
        fill.run();
    }

    /** Forces the app list to redraw (an app row was opened or closed). */
    void redrawApps() {
        shown.remove(appsBox);
        renderAll();
    }

    private String statusKey() {
        String key = "status|" + RemotePairing.code(a, elderId) + "|" + loadError + "|"
                + (data == null ? -1 : data.apps.size());
        return key;
    }

    private void fillStatus() {
        LinearLayout card = Ui.card(a);
        String code = RemotePairing.code(a, elderId);
        int apps = 0;
        if (data != null) for (RemoteCloud.AppItem it : data.apps) if (!it.isWeb()) apps++;
        String sub = (code != null ? "Vinculado" : "Sin vincular") + (data != null ? " · " + apps + " apps" : "");
        card.addView(Ui.cardHeader(a, "Móvil de " + name, sub, R.drawable.ic_smartphone,
                code != null ? Ui.CALL_GREEN : Ui.ORANGE));
        if (loadError != null) {
            TextView err = Ui.text(a, loadError, 14, Ui.DANGER, false);
            err.setPadding(0, Ui.dp(a, 10), 0, 0);
            card.addView(err, Ui.matchWrap());
        }
        card.addView(Ui.divider(a, 0));
        if (code != null) fillPaired(card, code);
        else fillPairing(card);
        statusBox.addView(card);
    }

    private void fillPaired(LinearLayout card, String code) {
        TextView t = Ui.caption(a, "Código de vinculación: " + RemotePairing.masked(code)
                + ". Las órdenes van firmadas con él y su móvil solo hace caso a las que coinciden.");
        t.setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 4));
        card.addView(t, Ui.matchWrap());
        card.addView(Ui.linkButton(a, R.drawable.ic_close, "Desvincular", Ui.DANGER, v -> Ui.confirm(a,
                "¿Desvincular el móvil de " + name + "?",
                "Esta app dejará de poder mandarle órdenes hasta que vuelvas a escribir el código.", "Desvincular",
                () -> {
                    RemotePairing.unpair(a, elderId);
                    renderAll();
                })));
    }

    private void fillPairing(LinearLayout card) {
        TextView how = Ui.body(a, "En su móvil: mantén pulsada 4 segundos la fecha de arriba para abrir la"
                + " pantalla FAMILIA, toca «Vincular la app de la familia» y escribe aquí el código que sale.");
        how.setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 4));
        card.addView(how, Ui.matchWrap());
        EditText field = Ui.textField(a, "ABCD-EFGH-JKLM-NPQR", "", InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        field.setBackground(Ui.rounded(Ui.FILL, Ui.dp(a, 10)));
        card.addView(field);
        TextView msg = Ui.text(a, "", 14, Ui.DANGER, false);
        card.addView(msg, Ui.matchWrap());
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.topMargin = Ui.dp(a, 8);
        card.addView(Ui.primaryButton(a, "Vincular", Ui.CALL_GREEN, v -> {
            String typed = field.getText().toString();
            String why = RemotePairing.whyInvalid(typed);
            if (why != null) {
                msg.setText(why);
                return;
            }
            RemotePairing.pair(a, elderId, typed);
            renderAll();
            // The first order checks the code: if it does not match, it comes back «Rechazada».
            send("refresh_apps", "", "", "{}", "Vinculado. Su móvil enviará su lista de apps enseguida.");
        }), lp);
    }

    // ------------------------------------------------------------------------------------------
    // Orders

    private String ordersKey() {
        if (data == null) return "";
        StringBuilder sb = new StringBuilder();
        for (RemoteCloud.Order o : data.orders) sb.append(o.id).append(o.status).append(o.result).append(';');
        return sb.toString();
    }

    private void fillOrders() {
        LinearLayout card = Ui.card(a, 0);
        if (data == null || data.orders.isEmpty()) {
            TextView t = Ui.caption(a, data == null ? "Cargando…" : "Todavía no has mandado ninguna orden.");
            t.setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 14));
            card.addView(t, Ui.matchWrap());
            ordersBox.addView(card);
            return;
        }
        boolean first = true;
        for (RemoteCloud.Order o : data.orders) {
            if (!first) card.addView(Ui.divider(a, 16));
            first = false;
            card.addView(orderRow(o));
        }
        ordersBox.addView(card);
        ordersBox.addView(Ui.footer(a, "Su móvil recoge las órdenes en unos segundos si tiene la pantalla"
                + " encendida, y en un minuto si está apagada."));
    }

    private View orderRow(RemoteCloud.Order o) {
        String when = o.createdAt > 0 ? FamilyStore.relative(o.createdAt) : "";
        String sub = when + (o.result.isEmpty() ? "" : " · " + o.result);
        View trailing = statusPill(o.status);
        LinearLayout row = Ui.listRow(a, null, list.describe(o), sub, trailing, null);
        if (!"pending".equals(o.status)) return row;
        LinearLayout box = Ui.vertical(a);
        box.addView(row);
        LinearLayout.LayoutParams lp = Ui.wrap();
        lp.setMargins(Ui.dp(a, 16), 0, Ui.dp(a, 16), Ui.dp(a, 12));
        box.addView(Ui.secondaryButton(a, "Cancelar", Ui.DANGER, v -> cancel(o)), lp);
        return box;
    }

    private View statusPill(String status) {
        String text = RemoteAppsList.statusText(status);
        switch (status) {
            case "pending": return Ui.pill(a, R.drawable.ic_clock, text, Ui.ORANGE);
            case "running": return Ui.pill(a, R.drawable.ic_refresh, text, Ui.PHOTOS_BLUE);
            case "done": return Ui.pill(a, R.drawable.ic_check, text, Ui.CALL_GREEN);
            case "failed": return Ui.pill(a, R.drawable.ic_warning, text, Ui.DANGER);
            case "rejected": return Ui.pill(a, R.drawable.ic_close, text, Ui.DANGER);
            default: return Ui.pill(a, 0, text, Ui.TEXT_TERTIARY);
        }
    }

    private void cancel(RemoteCloud.Order o) {
        RemoteCloud.Creds creds = RemoteCloud.Creds.of(a.store());
        if (creds == null) return;
        RemoteCloud.cancelOrder(creds, o.id, (ok, error) -> {
            if (error != null) {
                say("No se pudo cancelar: " + error, FamilyStore.TOAST_WARNING);
            } else if (!ok) {
                say("Su móvil ya la había recogido; no se puede cancelar.", FamilyStore.TOAST_INFO);
            } else {
                say("Orden cancelada.", FamilyStore.TOAST_SUCCESS);
            }
            pollNow();
        });
    }

    // ------------------------------------------------------------------------------------------
    // Actions shared by the list and the forms

    /**
     * Signs and queues one order. Checks the cloud and the pairing first and explains what is
     * missing. okText is the toast when the cloud accepted it; onSent (may be null) runs then.
     */
    void send(String kind, String target, String label, String args, String okText) {
        send(kind, target, label, args, okText, null);
    }

    void send(String kind, String target, String label, String args, String okText, Runnable onSent) {
        sendFrom(null, kind, target, label, args, okText, onSent);
    }

    /**
     * Same as send; button (may be null) shows «Enviando…» and stays disabled until the cloud
     * answered.
     */
    void sendFrom(TextView button, String kind, String target, String label, String args, String okText,
                  Runnable onSent) {
        if (sending) {
            say("Espera un momento: todavía se está enviando la orden anterior.", FamilyStore.TOAST_INFO);
            return;
        }
        RemoteCloud.Creds creds = RemoteCloud.Creds.of(a.store());
        if (creds == null) {
            Ui.alert(a, "Falta conectar la nube", "Conecta la nube en «Conexión con los móviles» y vuelve a intentarlo.");
            return;
        }
        String code = RemotePairing.code(a, elderId);
        if (code == null) {
            Ui.alert(a, "Falta vincular su móvil", "Arriba del todo tienes cómo hacerlo: escribe el código que"
                    + " sale en su móvil, en la pantalla FAMILIA › «Vincular la app de la familia».");
            return;
        }
        sending = true;
        CharSequence idleText = button == null ? null : button.getText();
        if (button != null) {
            Ui.setEnabled(button, false);
            button.setText("Enviando…");
        }
        RemoteCloud.sendOrder(creds, elderId, code, kind, target, label, args, (id, error) -> {
            sending = false;
            if (button != null) {
                button.setText(idleText);
                Ui.setEnabled(button, true);
            }
            if (error != null) {
                say("No se pudo enviar la orden: " + error, FamilyStore.TOAST_WARNING);
                return;
            }
            say(okText, FamilyStore.TOAST_SUCCESS);
            if (onSent != null) onSent.run();
            pollNow();
        });
    }

    /**
     * Feedback for an action. The app's own toasts sit under this full-screen sheet, so while it is
     * open the system toast is used.
     */
    void say(String text, int kind) {
        if (open) android.widget.Toast.makeText(a, text, android.widget.Toast.LENGTH_LONG).show();
        else a.store().showToast(text, kind);
    }

    int homeButtonCount() {
        int n = 0;
        if (data != null) for (RemoteCloud.AppItem it : data.apps) if (it.onHome) n++;
        return n;
    }
}
