package pt.avotuga.familia;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * "O telemóvel" › the buttons of her home (spec §6.1, §6.3, D15): which buttons she has, URGENCIA
 * and who it calls, their order on page 1 and on «MÁS COSAS», and the demo profile switch.
 * Redraws itself in place, so a change is seen at once even while the page is not rebuilt.
 */
final class HomeButtonsCard {
    private HomeButtonsCard() {}

    private static WeakReference<LinearLayout> live = new WeakReference<>(null);

    /** onPreview redraws the phone preview above (it follows the order). */
    static View build(MainActivity a, String elderId, Runnable onPreview) {
        LinearLayout box = Ui.vertical(a);
        box.setTag(elderId);
        live = new WeakReference<>(box);
        fill(a, elderId, box, onPreview);
        HomeV2.refresh(a.store(), elderId, false, () -> {
            LinearLayout b = live.get();
            if (b == null || !b.isAttachedToWindow() || !elderId.equals(b.getTag())) return;
            fill(a, elderId, b, onPreview);
            onPreview.run();
        });
        return box;
    }

    private static void fill(MainActivity a, String elderId, LinearLayout box, Runnable onPreview) {
        Models.Elder e = a.store().elder(elderId);
        box.removeAllViews();
        if (e == null) return;
        Runnable redraw = () -> {
            fill(a, elderId, box, onPreview);
            onPreview.run();
        };
        boolean v2 = HomeV2.supported(e);

        // 1. Which buttons -------------------------------------------------------------------
        LinearLayout tiles = Ui.card(a, 0);
        addSwitch(a, tiles, HomeOrder.RADIO, "Radio", e.showRadioTile,
                on -> setFlag(a, elderId, "show_radio_tile", on, redraw));
        tiles.addView(Ui.divider(a, 58));
        addSwitch(a, tiles, HomeOrder.BANK, "Mi banco", e.showBankTile,
                on -> setFlag(a, elderId, "show_bank_tile", on, redraw));
        tiles.addView(Ui.divider(a, 58));
        addSwitch(a, tiles, HomeOrder.WHATSAPP, "WhatsApp", e.showWhatsappTile,
                on -> setFlag(a, elderId, "show_whatsapp_tile", on, redraw));
        if (v2) {
            tiles.addView(Ui.divider(a, 58));
            addSwitch(a, tiles, HomeOrder.SOS, "Emergência", HomeV2.sosOn(e),
                    on -> setFlag(a, elderId, HomeV2.COL_SOS, on, redraw));
            if (HomeV2.sosOn(e)) {
                tiles.addView(Ui.divider(a, 58));
                tiles.addView(urgentRow(a, e, redraw));
            }
        }
        String footer = v2
                ? "Ligar, Perguntar, Fotos, Câmara e Lupa estão sempre. O WhatsApp aparece ligado. Urgência"
                + " conta 3 segundos e liga a quem escolheres (se não escolheres, à cara 1)."
                : "Ligar, Perguntar, Fotos e Câmara estão sempre. O WhatsApp vem posto no telemóvel e aparece ligado.";
        section(a, box, "Botões do ecrã", tiles, footer);
        if (!v2) return;

        // 2. Order ---------------------------------------------------------------------------
        List<String> order = HomeV2.order(e);
        LinearLayout list = Ui.card(a, 0);
        for (int i = 0; i < order.size(); i++) {
            if (i > 0) list.addView(Ui.divider(a, 58));
            list.addView(orderRow(a, elderId, order, i, redraw));
        }
        if (!HomeV2.savedOrder(e).isEmpty()) {
            list.addView(Ui.divider(a, 16));
            list.addView(Ui.linkButton(a, R.drawable.ic_refresh, "Voltar à ordem de sempre", Ui.PHOTOS_BLUE, v -> {
                a.store().setElderField(elderId, HomeV2.COL_TILE_ORDER, new org.json.JSONArray());
                redraw.run();
            }));
        }
        section(a, box, "Ordem dos botões", list, "O ecrã mostra 6 botões. Se tiver mais, o sexto é"
                + " MAIS COISAS e os outros vão lá dentro. Cabem " + HomeOrder.MAX_TILES + " no total. Os nomes"
                + " compridos são cortados em " + FamilyLabels.MAX + " letras.");

        // 3. Demo profile --------------------------------------------------------------------
        LinearLayout demo = Ui.card(a, 0);
        demo.addView(Ui.switchRow(a, R.drawable.ic_person, Ui.QUIET, "Perfil de demonstração", null,
                HomeV2.isDemo(e), (b, on) -> setFlag(a, elderId, HomeV2.COL_DEMO, on, redraw)));
        section(a, box, "Demonstração", demo, "Marca-o apenas num perfil inventado, com contactos e fotos de"
                + " exemplo, para mostrar a app ou gravar um vídeo. Nunca no telemóvel de uma pessoa real.");
    }

    private interface OnToggle {
        void set(boolean on);
    }

    private static void addSwitch(MainActivity a, LinearLayout card, String key, String title, boolean on, OnToggle t) {
        card.addView(Ui.switchRow(a, 0, 0, title, null, on, (b, checked) -> t.set(checked)));
        View last = card.getChildAt(card.getChildCount() - 1);
        if (last instanceof LinearLayout) {
            View thumb = thumb(a, Models.homeTile("", key));
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) thumb.getLayoutParams();
            lp.rightMargin = Ui.dp(a, 12);
            ((LinearLayout) last).addView(thumb, 0, lp);
        }
    }

    private static void setFlag(MainActivity a, String elderId, String column, boolean on, Runnable redraw) {
        a.store().setElderField(elderId, column, on);
        redraw.run();
    }

    // ---- URGENCIA contact ---------------------------------------------------------------------

    private static View urgentRow(MainActivity a, Models.Elder e, Runnable redraw) {
        List<Models.Contact> choices = callable(a.store(), e.id);
        String chosen = HomeV2.urgentContactId(e);
        Models.Contact who = null;
        for (Models.Contact c : choices) if (c.id.equals(chosen)) who = c;
        String subtitle;
        if (who != null) subtitle = FamilyLabels.forDisplay(who.name) + " · " + who.phone;
        else if (!choices.isEmpty()) subtitle = "A cara 1: " + faceOneName(a.store(), e.id);
        else subtitle = "Ainda não tem contactos";
        LinearLayout row = Ui.listRow(a, Ui.icon(a, R.drawable.ic_call, Ui.DANGER, 22), "Urgência liga a",
                subtitle, Ui.chevron(a), v -> pickUrgent(a, e.id, redraw));
        row.setContentDescription("Urgência liga a " + subtitle + ". Toca para mudar.");
        return row;
    }

    /**
     * Her approved contacts with a number, in her order. Never 112, 061 or 091: URGENCIA dials
     * after a 3-second countdown, and an emergency call needs its own tap (spec §6.6).
     */
    private static List<Models.Contact> callable(FamilyStore store, String elderId) {
        List<Models.Contact> out = new ArrayList<>();
        for (Models.Contact c : store.contactsFor(elderId)) {
            if (c.approved && !c.phone.trim().isEmpty() && !HomeOrder.isEmergencyNumber(c.phone)) out.add(c);
        }
        return out;
    }

    /**
     * Who «la cara 1» is on her phone: the first of her first three approved contacts that has a
     * number (avotuga AbueloStore.faceContacts), or «nadie».
     */
    private static String faceOneName(FamilyStore store, String elderId) {
        for (Models.Contact c : store.speedDialFor(elderId)) {
            if (!c.phone.trim().isEmpty()) return FamilyLabels.forDisplay(c.name);
        }
        return "nadie";
    }

    private static void pickUrgent(MainActivity a, String elderId, Runnable redraw) {
        List<Models.Contact> choices = callable(a.store(), elderId);
        if (choices.isEmpty()) {
            Ui.alert(a, "Sem contactos", "Adiciona primeiro os contactos no separador Contactos.");
            return;
        }
        String[] names = new String[choices.size() + 1];
        names[0] = "A cara 1 (" + faceOneName(a.store(), elderId) + ")";
        for (int i = 0; i < choices.size(); i++) {
            Models.Contact c = choices.get(i);
            names[i + 1] = FamilyLabels.forDisplay(c.name) + " · " + c.phone;
        }
        new AlertDialog.Builder(a).setTitle("A quem liga Urgência?")
                .setItems(names, (d, which) -> {
                    Object value = which == 0 ? JSONObject.NULL : choices.get(which - 1).id;
                    a.store().setElderField(elderId, HomeV2.COL_URGENT, value);
                    redraw.run();
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    // ---- Order rows ---------------------------------------------------------------------------

    private static View orderRow(MainActivity a, String elderId, List<String> order, int index, Runnable redraw) {
        String key = order.get(index);
        Models.HomeTile t = Models.homeTile(elderId, key);
        int page = HomeOrder.pageOf(index, order.size());
        String where = page == 1 ? "Ecrã inicial" : page == 2 ? "Dentro de MAIS COISAS" : "Não cabe: não se verá";

        LinearLayout r = Ui.row(a);
        r.setPadding(Ui.dp(a, 16), Ui.dp(a, 8), Ui.dp(a, 8), Ui.dp(a, 8));
        r.setMinimumHeight(Ui.dp(a, 56));
        View thumb = thumb(a, t);
        LinearLayout.LayoutParams tlp = (LinearLayout.LayoutParams) thumb.getLayoutParams();
        tlp.rightMargin = Ui.dp(a, 12);
        r.addView(thumb, tlp);

        LinearLayout col = Ui.vertical(a);
        col.addView(Ui.text(a, (index + 1) + ". " + t.label, 16, Ui.TEXT, true));
        TextView sub = Ui.caption(a, where);
        if (page == 0) sub.setTextColor(Ui.ORANGE);
        col.addView(sub);
        r.addView(col, Ui.weight1());

        r.addView(arrow(a, R.drawable.ic_expand_less, "Subir " + t.label, index > 0,
                () -> move(a, elderId, order, index, index - 1, redraw)));
        r.addView(arrow(a, R.drawable.ic_expand_more, "Descer " + t.label, index < order.size() - 1,
                () -> move(a, elderId, order, index, index + 1, redraw)));
        r.setContentDescription((index + 1) + ", " + t.label + ", " + where);
        r.setLayoutParams(Ui.matchWrap());
        return r;
    }

    private static void move(MainActivity a, String elderId, List<String> order, int from, int to, Runnable redraw) {
        HomeV2.saveOrder(a.store(), elderId, HomeOrder.moved(order, from, to));
        redraw.run();
    }

    private static View arrow(Context c, int iconRes, String description, boolean enabled, Runnable action) {
        FrameLayout f = new FrameLayout(c);
        ImageView iv = Ui.icon(c, iconRes, Ui.ACCENT, 26);
        f.addView(iv, new FrameLayout.LayoutParams(Ui.dp(c, 26), Ui.dp(c, 26), Gravity.CENTER));
        f.setBackground(Ui.pressable(Ui.withAlpha(Ui.ACCENT, 0.08f), Ui.dp(c, 22)));
        f.setContentDescription(description);
        f.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(c, 44), Ui.dp(c, 44));
        lp.leftMargin = Ui.dp(c, 6);
        f.setLayoutParams(lp);
        Ui.setEnabled(f, enabled);
        if (!enabled) f.setAlpha(0.25f);
        return f;
    }

    /** Small copy of a home button (art or icon on white, edge in the button colour). */
    static View thumb(Context c, Models.HomeTile t) {
        FrameLayout f = new FrameLayout(c);
        f.setBackground(Ui.roundedStroke(Color.WHITE, t.color, Math.max(1, Ui.dp(c, 1.5f)), Ui.dp(c, 8)));
        int pad = Ui.dp(c, 3);
        f.setPadding(pad, pad, pad, pad);
        Bitmap art = ArtImages.get(c, t.artRes);
        if (art != null) {
            ImageView iv = new ImageView(c);
            iv.setImageBitmap(art);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            f.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            f.addView(Ui.icon(c, t.iconRes, t.color, 20), new FrameLayout.LayoutParams(Ui.dp(c, 20), Ui.dp(c, 20), Gravity.CENTER));
        }
        f.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(c, 32), Ui.dp(c, 32)));
        f.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return f;
    }

    /** Header, card (no gap below) and grey footer, like PhoneScreen's sections. */
    private static void section(Context c, LinearLayout page, String header, LinearLayout card, String footer) {
        page.addView(Ui.sectionHeader(c, header));
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) card.getLayoutParams();
        lp.bottomMargin = 0;
        page.addView(card, lp);
        TextView f = Ui.footer(c, footer);
        LinearLayout.LayoutParams flp = Ui.matchWrap();
        flp.bottomMargin = Ui.dp(c, 20);
        page.addView(f, flp);
    }
}
