package pt.avotuga.familia;

import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * «Su álbum de fotos»: the photos sent to her FOTOS album (R4 rows plus this device's pending
 * sends), the signature, «Mandar fotos», and «Quitar». Full-screen sheet; the family app may scroll.
 */
final class AlbumSheet {
    private AlbumSheet() {}

    private static final int COLUMNS = 3;
    private static final String[] MONTHS = {"ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic"};

    private static Ui.Sheet open;
    private static FamilyStore.Listener openListener;

    /** Called when the activity goes away. */
    static void close() {
        Ui.Sheet s = open;
        open = null;
        if (s != null) {
            try {
                s.dialog.dismiss();
            } catch (RuntimeException ignored) {
                // the window is already gone
            }
        }
    }

    // ==========================================================================================
    // «Mandar fotos» (card and sheet)

    /** Asks for the signature on the first send with an empty name, then opens the picker. */
    static void startSend(MainActivity a, String elderId) {
        PhotoOutbox o = PhotoOutbox.get(a);
        if (!PhotoRules.cleanSender(o.senderName()).isEmpty() || o.senderAsked()) {
            pick(a, elderId);
            return;
        }
        EditText field = signatureField(a, "");
        LinearLayout box = Ui.vertical(a);
        box.setPadding(Ui.dp(a, 8), Ui.dp(a, 4), Ui.dp(a, 8), 0);
        box.addView(field);
        TextView helper = Ui.footer(a, helperText(""));
        box.addView(helper);
        field.addTextChangedListener(new SimpleWatcher(s -> helper.setText(helperText(s))));
        new AlertDialog.Builder(a)
                .setTitle("¿Con qué nombre las mandas?")
                .setView(box)
                .setPositiveButton("Seguir", (d, w) -> {
                    o.setSenderName(field.getText().toString());
                    o.markSenderAsked();
                    pick(a, elderId);
                })
                .setNegativeButton("Sin nombre", (d, w) -> {
                    o.markSenderAsked();
                    pick(a, elderId);
                })
                .show();
    }

    private static void pick(MainActivity a, String elderId) {
        a.pickImages(PhotoRules.PICK_MAX, uris -> PhotoOutbox.get(a).sendAlbum(a.store(), elderId, uris));
    }

    private static EditText signatureField(MainActivity a, String value) {
        EditText f = Ui.textField(a, "Por ejemplo, Pilar", value,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PERSON_NAME | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        // Only what her phone can show: letters, space, . ' - and at most 10 of them.
        f.addTextChangedListener(new TextWatcher() {
            private boolean busy;
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int af) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                if (busy) return;
                String kept = PhotoRules.filterSenderInput(s.toString());
                if (kept.equals(s.toString())) return;
                busy = true;
                s.replace(0, s.length(), kept);
                busy = false;
            }
        });
        return f;
    }

    private static String helperText(String typed) {
        String name = PhotoRules.cleanSender(typed);
        return name.isEmpty() ? "Si lo dejas vacío pondrá «Te la mandó tu familia»."
                : "Máximo 10 letras. En su móvil pondrá «Te la mandó " + name + "».";
    }

    // ==========================================================================================
    // The sheet

    static void show(MainActivity a, String elderId) {
        if (open != null && open.dialog.isShowing()) return;
        FamilyStore store = a.store();
        PhotoOutbox o = PhotoOutbox.get(a);
        Ui.Sheet sheet = new Ui.Sheet(a, "Su álbum de fotos", null);
        sheet.setCancelLabel("Hecho");
        open = sheet;
        LinearLayout body = sheet.body();

        LinearLayout signCard = Ui.card(a, 0);
        TextView signLabel = Ui.text(a, "Tu nombre en las fotos", 15, Ui.TEXT, true);
        signLabel.setPadding(Ui.dp(a, 16), Ui.dp(a, 12), Ui.dp(a, 16), 0);
        signCard.addView(signLabel);
        EditText field = signatureField(a, o.senderName());
        signCard.addView(field);
        LinearLayout.LayoutParams sclp = Ui.matchWrap();
        sclp.bottomMargin = 0;
        body.addView(signCard, sclp);
        TextView helper = Ui.footer(a, helperText(o.senderName()));
        body.addView(helper);
        field.addTextChangedListener(new SimpleWatcher(s -> {
            o.setSenderName(s);
            helper.setText(helperText(s));
        }));

        LinearLayout.LayoutParams blp = Ui.matchWrap();
        blp.topMargin = Ui.dp(a, 14);
        blp.bottomMargin = Ui.dp(a, 8);
        body.addView(Ui.primaryButton(a, "Mandar fotos", Ui.PHOTOS_BLUE, v -> startSend(a, elderId)), blp);
        TextView status = Ui.caption(a, "");
        status.setPadding(Ui.dp(a, 4), 0, Ui.dp(a, 4), Ui.dp(a, 8));
        body.addView(status);
        LinearLayout grid = Ui.vertical(a);
        body.addView(grid, Ui.matchWrap());
        body.addView(Ui.footer(a, "Las verá de la más nueva a la más antigua. Sin wifi, cada foto gasta en su móvil como medio mega de datos."));
        body.addView(Ui.footer(a, "Las fotos viajan sin la ubicación ni los datos de la cámara y se guardan en vuestra nube familiar. Manda solo fotos de personas que estén de acuerdo."));

        Runnable render = () -> renderGrid(a, store, o, elderId, grid, status);
        FamilyStore.Listener listener = render::run;
        openListener = listener;
        store.addListener(listener);
        o.fetches.setVisibleSheet(elderId);
        sheet.dialog.setOnDismissListener(d -> {
            store.removeListener(listener);
            if (openListener == listener) openListener = null;
            o.fetches.setVisibleSheet(null);
            if (open == sheet) open = null;
        });
        render.run();
        o.fetches.requestAlbum(elderId);
        o.kick(store);
        sheet.show();
    }

    /** One tile of the grid: a pending send of this device, a «Preparando…» placeholder, or a row. */
    private static final class Tile {
        String uuid;
        String caption;
        boolean failed;
        boolean removable;
        boolean pendingJob;
    }

    private static void renderGrid(MainActivity a, FamilyStore store, PhotoOutbox o, String elderId,
                                   LinearLayout grid, TextView status) {
        grid.removeAllViews();
        PhotoFetches.AlbumState st = o.fetches.album(elderId);
        List<Tile> tiles = new ArrayList<>();
        for (int i = 0; i < o.preparing(elderId); i++) {
            Tile t = new Tile();
            t.caption = "Preparando…";
            tiles.add(t);
        }
        Set<String> listed = new HashSet<>();
        if (st != null) for (PhotoCloud.AlbumRow r : st.rows) if (!o.fetches.isHidden(r.id)) listed.add(r.id);
        List<PhotoJob> jobs = o.jobsFor(elderId);
        for (int i = jobs.size() - 1; i >= 0; i--) {
            PhotoJob j = jobs.get(i);
            if (!PhotoJob.OP_ALBUM_ADD.equals(j.op) || PhotoJob.DONE.equals(j.state)) continue;
            // Already in her album (R2 landed, its answer was lost): one tile, the album's.
            if (listed.contains(j.uuid())) continue;
            Tile t = new Tile();
            t.uuid = j.uuid();
            t.pendingJob = true;
            t.removable = true;
            boolean offline = PhotoRules.Cat.OFFLINE.name().equals(j.error);
            if (j.isFinished() || (!j.error.isEmpty() && !offline)) {
                t.failed = true;
                t.caption = "No se pudo enviar. Toca para reintentar.";
            } else {
                t.caption = offline ? "Esperando conexión" : "Enviando…";
            }
            tiles.add(t);
        }
        int shown = 0;
        if (st != null) {
            for (PhotoCloud.AlbumRow r : st.rows) {
                if (o.fetches.isHidden(r.id)) continue;
                shown++;
                Tile t = new Tile();
                t.uuid = r.id;
                t.removable = true;
                t.caption = o.fetches.isSent(r.id) ? "Enviada" : rowCaption(r);
                tiles.add(t);
            }
        }
        if (st != null && st.cat == PhotoRules.Cat.NOT_READY) status.setText("La nube todavía no está preparada para fotos.");
        else if (PhotoRules.albumFull(shown)) status.setText("Su álbum ya tiene 60 fotos. Quita alguna para mandar más.");
        else if (st != null && st.cat == PhotoRules.Cat.OK) status.setText(shown == 0 ? "Todavía no le has mandado fotos." : shown + " de 60 fotos en su álbum");
        else status.setText("");

        LinearLayout row = null;
        for (int i = 0; i < tiles.size(); i++) {
            if (i % COLUMNS == 0) {
                row = Ui.row(a);
                row.setGravity(Gravity.TOP);
                LinearLayout.LayoutParams lp = Ui.matchWrap();
                lp.bottomMargin = Ui.dp(a, 10);
                grid.addView(row, lp);
            }
            row.addView(tileView(a, store, o, elderId, tiles.get(i)), tileParams(a, i % COLUMNS));
        }
        if (tiles.size() % COLUMNS != 0 && row != null) {
            for (int i = tiles.size() % COLUMNS; i < COLUMNS; i++) row.addView(new View(a), tileParams(a, i));
        }
    }

    private static LinearLayout.LayoutParams tileParams(MainActivity a, int column) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        if (column > 0) lp.leftMargin = Ui.dp(a, 8);
        return lp;
    }

    private static View tileView(MainActivity a, FamilyStore store, PhotoOutbox o, String elderId, Tile t) {
        LinearLayout col = Ui.vertical(a);
        SquareFrame frame = new SquareFrame(a);
        frame.setBackground(Ui.rounded(Ui.FILL, Ui.dp(a, 10)));
        frame.setClipToOutline(true);
        Bitmap thumb = t.uuid == null ? null : o.fetches.thumb(store, o, elderId, t.uuid);
        if (thumb != null) {
            ImageView iv = new ImageView(a);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(thumb);
            frame.addView(iv, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }
        if (t.failed) frame.setAlpha(0.55f);
        col.addView(frame, Ui.matchWrap());
        TextView cap = Ui.text(a, t.caption, 12, t.failed ? Ui.DANGER : Ui.TEXT_SECONDARY, false);
        cap.setPadding(0, Ui.dp(a, 4), 0, 0);
        col.addView(cap, Ui.matchWrap());
        col.setContentDescription(t.caption);
        if (t.uuid == null) return col;
        String uuid = t.uuid;
        if (t.failed) {
            Ui.makePressable(col, v -> o.retryAlbum(store, uuid));
        } else if (t.removable && !t.pendingJob) {
            Ui.makePressable(col, v -> confirmRemove(a, store, o, elderId, uuid));
        }
        if (t.pendingJob) {
            col.setOnLongClickListener(v -> {
                confirmRemove(a, store, o, elderId, uuid);
                return true;
            });
        }
        return col;
    }

    private static void confirmRemove(MainActivity a, FamilyStore store, PhotoOutbox o, String elderId, String uuid) {
        Ui.confirm(a, "¿Quitar esta foto de su móvil?", "Desaparecerá de su álbum la próxima vez que su móvil se conecte.",
                "Quitar", () -> o.removeAlbum(store, elderId, uuid));
    }

    /** «Pilar · 8 dic», or «8 dic» with no name. */
    private static String rowCaption(PhotoCloud.AlbumRow r) {
        String day = "";
        if (r.createdAt > 0) {
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(r.createdAt);
            day = c.get(Calendar.DAY_OF_MONTH) + " " + MONTHS[c.get(Calendar.MONTH)];
        }
        if (r.sender.isEmpty()) return day;
        return day.isEmpty() ? r.sender : r.sender + " · " + day;
    }

    /** A frame as tall as it is wide. */
    private static final class SquareFrame extends FrameLayout {
        SquareFrame(android.content.Context c) {
            super(c);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec, widthSpec);
        }
    }

    private interface TextSink {
        void accept(String s);
    }

    private static final class SimpleWatcher implements TextWatcher {
        private final TextSink sink;

        SimpleWatcher(TextSink sink) {
            this.sink = sink;
        }

        @Override public void beforeTextChanged(CharSequence s, int st, int c, int af) {}
        @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
        @Override public void afterTextChanged(Editable s) { sink.accept(s.toString()); }
    }
}
