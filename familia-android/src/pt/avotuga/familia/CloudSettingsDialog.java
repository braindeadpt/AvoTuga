package pt.avotuga.familia;

import android.content.Context;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * "Ligação com os telemóveis": the Supabase address and public key (iPhone CloudSettingsView).
 * Status card, URL + key fields, "Guardar e verificar", "Desconectar" and "Volver a los datos de
 * ejemplo". The key is only ever shown masked and is never logged or put in a toast.
 */
final class CloudSettingsDialog {
    private CloudSettingsDialog() {}

    /** Opens the full-screen settings sheet. */
    static void show(MainActivity a) {
        FamilyStore store = a.store();
        Ui.Sheet s = new Ui.Sheet(a, "Ligação com os telemóveis", null);
        s.setCancelLabel("Hecho");
        LinearLayout body = s.body();
        final boolean[] busy = {false};

        // ---- Status ------------------------------------------------------------------------
        LinearLayout statusCard = Ui.card(a);
        body.addView(statusCard);
        body.addView(Ui.footer(a, "A nuvem é a caixa de correio entre esta app e os telemóveis dos avós: aqui "
                + "deixas contactos, remédios e ajustes, e o telemóvel apanha-os a cada "
                + FamilyStore.PHONE_SYNC_MINUTES + " minutos e deixa a bateria e a localização."));

        // ---- Supabase ----------------------------------------------------------------------
        body.addView(Ui.sectionHeader(a, "Supabase"));
        LinearLayout form = Ui.card(a, 0);
        EditText url = Ui.textField(a, "https://xxxx.supabase.co", store.supabaseUrl(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        url.setSingleLine(true);
        url.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        url.setContentDescription("Endereço do Supabase");
        form.addView(url);
        form.addView(Ui.divider(a, 16));
        EditText key = Ui.textField(a, "Chave pública (anon)", store.supabaseKey(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        key.setSingleLine(true);
        key.setImeOptions(EditorInfo.IME_ACTION_DONE);
        key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        key.setContentDescription("Chave pública do Supabase");
        form.addView(key);
        form.addView(Ui.divider(a, 0));
        LinearLayout buttonBox = Ui.vertical(a);
        buttonBox.setPadding(Ui.dp(a, 16), Ui.dp(a, 12), Ui.dp(a, 16), Ui.dp(a, 14));
        TextView save = Ui.primaryButton(a, "Guardar e verificar", Ui.ACCENT, null);
        buttonBox.addView(save, Ui.matchWrap());
        form.addView(buttonBox);
        body.addView(form);
        body.addView(Ui.footer(a, "Estão no Supabase, em Project Settings › API. Usa a chave pública "
                + "(anon ou publishable), nunca a secreta."));

        Runnable updateSave = () -> {
            boolean ok = !busy[0] && !trimmed(url).isEmpty() && !trimmed(key).isEmpty();
            save.setText(busy[0] ? "Comprobando…" : "Guardar e verificar");
            Ui.setEnabled(save, ok);
        };
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence t, int st, int c, int af) {}
            @Override public void onTextChanged(CharSequence t, int st, int b, int c) {}
            @Override public void afterTextChanged(Editable e) { updateSave.run(); }
        };
        url.addTextChangedListener(watcher);
        key.addTextChangedListener(watcher);

        Runnable doSave = () -> {
            if (busy[0] || trimmed(url).isEmpty() || trimmed(key).isEmpty()) return;
            hideKeyboard(a, key);
            url.clearFocus();
            key.clearFocus();
            busy[0] = true;
            updateSave.run();
            store.saveCloudCredentials(trimmed(url), trimmed(key), () -> {
                busy[0] = false;
                if (!s.dialog.isShowing()) return;
                fillStatus(a, statusCard, store, false);
                // The store may have normalised the address (https://, no /rest/v1).
                String saved = store.supabaseUrl();
                if (saved != null && !saved.isEmpty() && !saved.equals(url.getText().toString())) url.setText(saved);
                updateSave.run();
            });
        };
        save.setOnClickListener(v -> doSave.run());
        key.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                doSave.run();
                return true;
            }
            return false;
        });

        // ---- Disconnect (only when configured) ---------------------------------------------
        View disconnect = Ui.destructiveRow(a, "Desconectar", v -> {
            store.disconnectCloud();
            url.setText("");
            key.setText("");
        });
        body.addView(disconnect);

        // ---- Back to the sample family -----------------------------------------------------
        body.addView(Ui.destructiveRow(a, "Voltar aos dados de exemplo", v ->
                Ui.confirm(a, "Apagar o que adicionaste nos testes?", null, "Apagar e voltar ao exemplo",
                        store::resetToSample)));
        body.addView(Ui.footer(a, "Apaga desta app os contactos, remédios, fotos e lugares que tenhas "
                + "adicionado nos testes."));

        // ---- Live updates while shown ------------------------------------------------------
        Runnable refreshState = () -> {
            fillStatus(a, statusCard, store, busy[0]);
            disconnect.setVisibility(store.isCloudConfigured() ? View.VISIBLE : View.GONE);
            updateSave.run();
        };
        FamilyStore.Listener listener = refreshState::run;
        refreshState.run();
        store.addListener(listener);
        s.dialog.setOnDismissListener(d -> store.removeListener(listener));
        s.show();
    }

    /** Fills the status card for the current cloud state (iPhone statusRow). */
    private static void fillStatus(Context c, LinearLayout card, FamilyStore store, boolean checking) {
        card.removeAllViews();
        String title, subtitle;
        int icon, tint;
        switch (store.cloudState()) {
            case FamilyStore.CLOUD_OK:
                title = "Conectada";
                long at = store.cloudCheckedAt();
                subtitle = at > 0 ? "Comprobado " + FamilyStore.relative(at) : null;
                icon = R.drawable.ic_cloud;
                tint = Ui.CALL_GREEN;
                break;
            case FamilyStore.CLOUD_FAILED:
                title = "Não funciona";
                String why = store.cloudError();
                subtitle = why == null || why.isEmpty() ? "Não foi possível verificar a ligação." : capitalize(why);
                icon = R.drawable.ic_warning;
                tint = Ui.DANGER;
                break;
            case FamilyStore.CLOUD_UNTESTED:
                title = "Guardada, sin comprobar";
                subtitle = checking || store.isRefreshing() ? "Comprobando…" : null;
                icon = R.drawable.ic_cloud;
                tint = Ui.TEXT_SECONDARY;
                break;
            default:
                title = "Sin conectar";
                subtitle = "Tudo o que fizeres fica guardado só nesta app.";
                icon = R.drawable.ic_cloud_off;
                tint = Ui.ORANGE;
                break;
        }
        card.addView(Ui.cardHeader(c, title, subtitle, icon, tint));
    }

    private static String trimmed(EditText e) {
        return e.getText() == null ? "" : e.getText().toString().trim();
    }

    /** cloudError() is written to follow "Não ...: "; as a line of its own it starts in capitals. */
    private static String capitalize(String s) {
        if (s.isEmpty()) return s;
        return s.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + s.substring(1);
    }

    private static void hideKeyboard(Context c, View v) {
        InputMethodManager imm = (InputMethodManager) c.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }
}
