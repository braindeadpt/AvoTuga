package pt.avotuga.familia;

import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * The two lists of the "Apps do telemóvel" sheet, from elder_apps: the custom buttons on the home
 * screen ("En su pantalla de inicio") and every app of the phone with its actions (open, button,
 * hide/show). Also turns an order into a Spanish line for "Últimas órdenes".
 */
final class RemoteAppsList {
    /** Her home pill fits 10 characters (spec §5.4, graft A5). */
    static final int BUTTON_LABEL_MAX = FamilyLabels.MAX;
    /** Apps the family asks for most, with their package names (also names them in the orders list). */
    static final String[] PICK_NAMES = {"WhatsApp", "YouTube", "Google Fotos", "Google Maps", "Google Meet"};
    static final String[] PICK_PACKAGES = {"com.whatsapp", "com.google.android.youtube",
            "com.google.android.apps.photos", "com.google.android.apps.maps", "com.google.android.apps.tachyon"};
    /**
     * Their home button text, whole words of at most 10 characters (cutting «Google Fotos» gives
     * «GOOGLE FOT»). Not «FOTOS»: her home already has a FOTOS button, her family album.
     */
    static final String[] PICK_LABELS = {"WHATSAPP", "YOUTUBE", "GALERÍA", "MAPAS", "MEET"};

    /** Never hidden (contract §3); the phone refuses them too. */
    private static final String[] PROTECTED = {
            "pt.avotuga.os", "com.android.vending", "com.google.android.gms", "com.google.android.gsf",
            "com.android.phone", "com.android.server.telecom", "com.google.android.dialer", "com.android.dialer",
            "com.android.settings", "com.android.systemui", "com.google.android.permissioncontroller",
            "com.android.permissioncontroller", "com.google.android.tts"};
    /** Would take the grandparent out of the kiosk: the phone never opens, shows or buttons them. */
    private static final String[] NEVER_IN_KIOSK = {"com.android.settings", "com.android.vending", "com.android.systemui"};

    private final RemoteAppsSheet s;
    private final MainActivity a;
    /** item_id of the app whose actions are open, or null. */
    private String expanded;

    RemoteAppsList(RemoteAppsSheet sheet) {
        this.s = sheet;
        this.a = sheet.a;
    }

    static String quickPickName(String pkg) {
        for (int i = 0; i < PICK_PACKAGES.length; i++) if (PICK_PACKAGES[i].equals(pkg)) return PICK_NAMES[i];
        return null;
    }

    /** Button text to suggest for an app: the quick pick's own, else its name cleaned and in capitals. */
    static String suggestedLabel(String pkg, String title) {
        for (int i = 0; i < PICK_PACKAGES.length; i++) if (PICK_PACKAGES[i].equals(pkg)) return PICK_LABELS[i];
        return FamilyLabels.clean(title).toUpperCase(Locale.forLanguageTag("pt-PT"));
    }

    static boolean isProtected(String pkg) {
        if (pkg.startsWith("com.android.providers.") || pkg.startsWith("com.google.android.providers.")) return true;
        for (String p : PROTECTED) if (p.equals(pkg)) return true;
        return looksLikeDialer(pkg) || looksLikeLauncher(pkg);
    }

    /** Never opened, shown or put on a button from here (the phone refuses them too). */
    static boolean isNeverInKiosk(String pkg) {
        for (String p : NEVER_IN_KIOSK) if (p.equals(pkg)) return true;
        return looksLikeLauncher(pkg);
    }

    // The phone knows its dialers and factory home screen exactly; from here the package name is
    // the best guess (com.samsung.android.dialer, com.motorola.launcher3, …nexuslauncher).
    private static boolean looksLikeDialer(String pkg) {
        return pkg.toLowerCase(Locale.ROOT).contains("dialer");
    }

    private static boolean looksLikeLauncher(String pkg) {
        return pkg.toLowerCase(Locale.ROOT).contains("launcher");
    }

    // ------------------------------------------------------------------------------------------
    // Keys: the sheet redraws a list only when its key changes

    String homeKey() {
        StringBuilder sb = new StringBuilder();
        for (RemoteCloud.AppItem it : s.data.apps) {
            if (it.onHome) {
                sb.append(it.itemId).append(it.buttonLabel).append(it.updatedAt).append(s.icon(it.itemId) != null).append(';');
            }
        }
        return sb.toString();
    }

    String appsKey() {
        StringBuilder sb = new StringBuilder(expanded == null ? "-" : expanded);
        for (RemoteCloud.AppItem it : s.data.apps) {
            if (!it.isWeb()) sb.append(it.itemId).append(it.updatedAt).append(s.icon(it.itemId) != null).append(';');
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------------------------------
    // "En su pantalla de inicio"

    void fillHome(LinearLayout box) {
        LinearLayout card = Ui.card(a, 0);
        int n = 0;
        if (s.data != null) {
            for (RemoteCloud.AppItem it : s.data.apps) {
                if (!it.onHome) continue;
                if (n++ > 0) card.addView(Ui.divider(a, 68));
                String title = it.buttonLabel.isEmpty() ? it.title() : FamilyLabels.forDisplay(it.buttonLabel);
                String sub = it.isWeb() ? "Enlace: " + it.url : "Abre " + it.title();
                TextView quitar = Ui.secondaryButton(a, "Tirar", Ui.DANGER, v -> Ui.confirm(a,
                        "Tirar o botão «" + title + "»?", "Deixará de aparecer no ecrã inicial.", "Tirar",
                        () -> s.send("remove_button", it.itemId, "", "{}", "Pedido para tirar o botão «" + title + "».")));
                card.addView(Ui.listRow(a, leading(it), title, sub, quitar, null));
            }
        }
        if (n == 0) {
            TextView t = Ui.caption(a, s.data == null ? "A carregar…"
                    : "Nenhum botão próprio ainda. Podes pôr uma das aplicações ou uma ligação web.");
            t.setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 14));
            card.addView(t, Ui.matchWrap());
        }
        box.addView(card);
        box.addView(Ui.footer(a, "Aparecem no início, por baixo dos botões fixos. No máximo "
                + RemoteAppsSheet.MAX_HOME_BUTTONS + " botones propios."));
    }

    // ------------------------------------------------------------------------------------------
    // "Sus apps"

    void fillApps(LinearLayout box) {
        LinearLayout card = Ui.card(a, 0);
        int n = 0;
        if (s.data != null) {
            for (RemoteCloud.AppItem it : s.data.apps) {
                if (it.isWeb()) continue;
                if (n++ > 0) card.addView(Ui.divider(a, 68));
                card.addView(appRow(it));
                if (it.itemId.equals(expanded)) card.addView(actions(it));
            }
        }
        if (n == 0) {
            String msg = s.data == null ? "A carregar…" : "O telemóvel ainda não enviou as aplicações. Carrega em"
                    + " «Atualizar lista» em baixo (é preciso estar ligado).";
            TextView t = Ui.caption(a, msg);
            t.setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 14));
            card.addView(t, Ui.matchWrap());
        }
        box.addView(card);
        box.addView(Ui.footer(a, "Toca numa app para veres o que podes fazer com ela. As que aprovares, o telemóvel"
                + " pode abrir."));
    }

    private View appRow(RemoteCloud.AppItem it) {
        LinearLayout col = Ui.vertical(a);
        LinearLayout badges = Ui.row(a);
        if (it.approved) badge(badges, Ui.pill(a, R.drawable.ic_check, "Aprobada", Ui.CALL_GREEN));
        if (it.hidden) badge(badges, Ui.pill(a, 0, "Oculta", Ui.TEXT_SECONDARY));
        if (it.onHome) badge(badges, Ui.pill(a, R.drawable.ic_smartphone, "No início", Ui.PHOTOS_BLUE));
        LinearLayout row = Ui.listRow(a, leading(it), it.title(), it.packageName,
                it.itemId.equals(expanded) ? Ui.icon(a, R.drawable.ic_expand_less, Ui.TEXT_TERTIARY, 20) : Ui.chevron(a),
                v -> {
                    expanded = it.itemId.equals(expanded) ? null : it.itemId;
                    s.redrawApps();
                });
        col.addView(row);
        if (badges.getChildCount() > 0) {
            badges.setPadding(Ui.dp(a, 68), 0, Ui.dp(a, 16), Ui.dp(a, 10));
            col.addView(badges, Ui.matchWrap());
        }
        return col;
    }

    private void badge(LinearLayout badges, View pill) {
        LinearLayout.LayoutParams lp = Ui.wrap();
        lp.rightMargin = Ui.dp(a, 6);
        badges.addView(pill, lp);
    }

    private View leading(RemoteCloud.AppItem it) {
        int size = Ui.dp(a, 40);
        Bitmap b = s.icon(it.itemId);
        View v;
        if (b != null) {
            ImageView iv = new ImageView(a);
            iv.setImageBitmap(b);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            v = iv;
        } else {
            FrameLayout f = new FrameLayout(a);
            f.setBackground(Ui.rounded(Ui.FILL, Ui.dp(a, 10)));
            int res = it.isWeb() ? R.drawable.ic_cloud : R.drawable.ic_smartphone;
            f.addView(Ui.icon(a, res, Ui.TEXT_SECONDARY, 22), new FrameLayout.LayoutParams(Ui.dp(a, 22),
                    Ui.dp(a, 22), android.view.Gravity.CENTER));
            v = f;
        }
        v.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        return v;
    }

    private View actions(RemoteCloud.AppItem it) {
        String title = it.title();
        String pkg = it.packageName.isEmpty() ? it.itemId : it.packageName;
        boolean locked = isProtected(pkg);
        boolean kiosk = isNeverInKiosk(pkg);
        LinearLayout box = Ui.vertical(a);
        box.setPadding(Ui.dp(a, 68), 0, Ui.dp(a, 16), Ui.dp(a, 12));
        if (!kiosk) {
            TextView open = Ui.secondaryButton(a, "Abrir agora no telemóvel", Ui.CALL_GREEN, v -> s.send("open_app",
                    pkg, "", "{}", "Pedido abrir " + title + " no telemóvel."));
            Ui.setEnabled(open, !it.hidden);
            addAction(box, open);
        }
        if (it.onHome) {
            addAction(box, Ui.secondaryButton(a, "Tirar botão do início", Ui.PHOTOS_BLUE, v -> s.send(
                    "remove_button", it.itemId, "", "{}", "Pedido para tirar o botão de " + title + ".")));
        } else if (!kiosk) {
            addAction(box, Ui.secondaryButton(a, "Pôr botão no início", Ui.PHOTOS_BLUE, v -> askButton(it)));
        }
        if (it.hidden && !kiosk) {
            addAction(box, Ui.secondaryButton(a, "Mostrar", Ui.ACCENT, v -> s.send("show_app", pkg, "", "{}",
                    "Pedido mostrar " + title + " no telemóvel.")));
        } else if (!it.hidden && !locked) {
            addAction(box, Ui.secondaryButton(a, "Ocultar", Ui.ACCENT, v -> Ui.confirm(a, "Esconder " + title + "?",
                    "Deixará de se ver no telemóvel até a voltares a mostrar. Não se apaga nada.", "Ocultar",
                    () -> s.send("hide_app", pkg, "", "{}", "Pedido ocultar " + title + "."))));
        }
        if (locked) {
            TextView t = Ui.caption(a, kiosk ? "É uma app do sistema que o tiraria do ecrã simples: daqui"
                    + " não se abre, nem se lhe põe botão, nem se esconde."
                    : "É uma app do sistema: não se pode esconder.");
            t.setPadding(0, Ui.dp(a, 6), 0, 0);
            box.addView(t, Ui.matchWrap());
        }
        return box;
    }

    void addAction(LinearLayout box, View button) {
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.topMargin = Ui.dp(a, 6);
        box.addView(button, lp);
    }

    private void askButton(RemoteCloud.AppItem it) {
        if (s.homeButtonCount() >= RemoteAppsSheet.MAX_HOME_BUTTONS) {
            Ui.alert(a, "Já tem " + RemoteAppsSheet.MAX_HOME_BUTTONS + " botones propios",
                    "Tira um em «No ecrã inicial» antes de pôr outro.");
            return;
        }
        EditText field = labelField(a, suggestedLabel(it.packageName, it.title()));
        new AlertDialog.Builder(a).setTitle("Texto do botão").setView(field)
                .setPositiveButton("Pôr botão", (d, w) -> {
                    String label = FamilyLabels.clean(field.getText().toString());
                    if (label.isEmpty()) label = suggestedLabel(it.packageName, it.title());
                    String pkg = it.packageName.isEmpty() ? it.itemId : it.packageName;
                    s.send("add_button", pkg, label, "{}", "Pedido para pôr o botão «" + label + "» no início.");
                })
                .setNegativeButton("Cancelar", null).show();
    }

    /** Field for a home button text: capitals, at most 10 characters, no emoji. */
    static EditText labelField(MainActivity a, String suggestion) {
        String value = FamilyLabels.clean(suggestion).toUpperCase(Locale.forLanguageTag("pt-PT"));
        EditText f = Ui.textField(a, "TEXTO DEL BOTÓN", value, InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        f.setFilters(new InputFilter[]{new InputFilter.LengthFilter(BUTTON_LABEL_MAX), new InputFilter.AllCaps()});
        return f;
    }

    // ------------------------------------------------------------------------------------------
    // Orders as Spanish lines

    String describe(RemoteCloud.Order o) {
        return describe(o, s.data == null ? null : s.data.apps);
    }

    /** "Abrir YouTube", "Pôr botão «RADIO»"… apps (may be null) gives the app names. */
    static String describe(RemoteCloud.Order o, java.util.List<RemoteCloud.AppItem> apps) {
        String app = appName(o.target, apps);
        switch (o.kind) {
            case "open_app": return "Abrir " + app;
            case "add_button": return "Pôr botão «" + o.label + "»";
            case "remove_button": return "Tirar botão de " + app;
            case "hide_app": return "Ocultar " + app;
            case "show_app": return "Mostrar " + app;
            case "refresh_apps": return "Atualizar a lista de apps";
            default: break;
        }
        return "Orden: " + o.kind;
    }

    /** Spanish status word of an order. */
    static String statusText(String status) {
        switch (status) {
            case "pending": return "Pendiente";
            case "running": return "A caminho";
            case "done": return "Hecha";
            case "failed": return "Falló";
            case "rejected": return "Rejeitada";
            case "cancelled": return "Cancelada";
            default: return status;
        }
    }

    private static String appName(String target, java.util.List<RemoteCloud.AppItem> apps) {
        if (apps != null) {
            for (RemoteCloud.AppItem it : apps) {
                if (target.equals(it.itemId) || target.equals(it.packageName)) return it.title();
            }
        }
        String known = quickPickName(target);
        return known != null ? known : target;
    }
}
