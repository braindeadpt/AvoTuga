package pt.avotuga.familia;

import android.net.Uri;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * "Botón con enlace web" of the "Apps de su móvil" sheet: a home button on the grandparent's phone
 * that opens an https page full screen. Built once, so what is being typed survives the 5 s
 * refresh. Also the small form helpers the sheet's other forms share.
 */
final class RemoteWebButtonForm {
    private RemoteWebButtonForm() {}

    static void addWebSection(RemoteAppsSheet s, LinearLayout body) {
        MainActivity a = s.a;
        body.addView(Ui.sectionHeader(a, "Botón con enlace web"));
        LinearLayout card = Ui.card(a);
        EditText label = RemoteAppsList.labelField(a, "");
        label.setBackground(Ui.rounded(Ui.FILL, Ui.dp(a, 10)));
        EditText url = field(a, "https://www.rtve.es/play/radio/", InputType.TYPE_TEXT_VARIATION_URI);
        card.addView(label);
        card.addView(Ui.vspace(a, 8));
        card.addView(url);
        card.addView(spaced(a, Ui.primaryButton(a, "Poner botón", Ui.PHOTOS_BLUE, v -> {
            String l = FamilyLabels.clean(label.getText().toString());
            String u = httpsUrl(url.getText().toString());
            if (l.isEmpty()) {
                Ui.alert(a, "Falta el texto", "Escribe lo que pondrá el botón, por ejemplo RADIO.");
                return;
            }
            if (u == null) {
                Ui.alert(a, "Enlace no válido", "Tiene que ser un enlace seguro que empiece por https://.");
                return;
            }
            if (!buttonRoom(s)) return;
            s.sendFrom((TextView) v, "add_button", u, l, "{}", "Pedido poner el botón «" + l + "» en su inicio.", () -> {
                label.setText("");
                url.setText("");
            });
        })));
        body.addView(card);
        body.addView(Ui.footer(a, "Al tocarlo, su móvil abre la página a pantalla completa con un botón gigante"
                + " para volver al inicio."));
    }

    // ------------------------------------------------------------------------------------------
    // Small helpers

    /** https URL with a host, or null. */
    static String httpsUrl(String input) {
        String t = input == null ? "" : input.trim();
        Uri u = Uri.parse(t);
        if (!"https".equalsIgnoreCase(u.getScheme()) || u.getHost() == null || u.getHost().isEmpty()) return null;
        return t;
    }

    /** True while there is room for one more own button; else explains it and returns false. */
    static boolean buttonRoom(RemoteAppsSheet s) {
        if (s.homeButtonCount() < RemoteAppsSheet.MAX_HOME_BUTTONS) return true;
        Ui.alert(s.a, "Ya tiene " + RemoteAppsSheet.MAX_HOME_BUTTONS + " botones propios",
                "Quita uno en «En su pantalla de inicio» antes de poner otro.");
        return false;
    }

    static EditText field(MainActivity a, String hint, int variation) {
        EditText f = Ui.textField(a, hint, "", InputType.TYPE_CLASS_TEXT | variation
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        f.setBackground(Ui.rounded(Ui.FILL, Ui.dp(a, 10)));
        return f;
    }

    static TextView spaced(MainActivity a, TextView button) {
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.topMargin = Ui.dp(a, 12);
        button.setLayoutParams(lp);
        return button;
    }
}
