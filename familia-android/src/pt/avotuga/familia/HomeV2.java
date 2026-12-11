package pt.avotuga.familia;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Data of the new home screen settings (migration 012): the button order, URGENCIA and who it
 * calls, the demo profile flag, the family buttons on her home, and the notices that already left
 * her screens (last 7 days).
 *
 * The elders columns live in Elder.extras, so a save never drops them and a cloud without 012
 * simply has none: supported(e) is false there and the screens hide these controls instead of
 * sending columns the cloud would refuse.
 */
final class HomeV2 {
    private HomeV2() {}

    static final String COL_TILE_ORDER = "tile_order";
    static final String COL_SOS = "show_sos_tile";
    static final String COL_URGENT = "urgent_contact_id";
    static final String COL_DEMO = "is_demo";
    private static final String[] COLUMNS = {COL_TILE_ORDER, COL_SOS, COL_URGENT, COL_DEMO};

    private static final long TTL_MS = 15_000;
    private static final int NOTICES_SHOWN = 60;
    /** Never the body column: the family apps show who and when, not the text of a message. */
    private static final String NOTICE_COLUMNS = "id,kind,sender,phone,known,call_count,happened_at,seen_at,expired_at";

    static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService NET = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "familia-home");
        t.setDaemon(true);
        return t;
    });

    // ------------------------------------------------------------------------------------------
    // Elder columns

    /** The cloud row of this grandparent had the 012 columns (or it is the sample family). */
    static boolean supported(Models.Elder e) {
        return e != null && e.extras.has(COL_TILE_ORDER);
    }

    /** Defaults for the sample family (Models.Seed), like the SQL defaults. */
    static void seed(Models.Elder e) {
        try {
            e.extras.put(COL_TILE_ORDER, new JSONArray());
            e.extras.put(COL_SOS, false);
            e.extras.put(COL_URGENT, JSONObject.NULL);
            e.extras.put(COL_DEMO, false);
        } catch (JSONException ignored) {
            // never for these values
        }
    }

    /** Takes the 012 columns from an elders row, except the ones still waiting to be sent. */
    static void mergeCloudRow(Models.Elder e, JSONObject row, Set<String> blocked) {
        try {
            for (String col : COLUMNS) {
                if (!row.has(col) || blocked.contains(col)) continue;
                Object v = row.opt(col);
                e.extras.put(col, v == null ? JSONObject.NULL : v);
            }
        } catch (JSONException ignored) {
            // never for JSON values
        }
    }

    static List<String> savedOrder(Models.Elder e) {
        List<String> out = new ArrayList<>();
        JSONArray arr = e.extras.optJSONArray(COL_TILE_ORDER);
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            String k = arr.optString(i, "");
            if (HomeOrder.validKey(k)) out.add(k);
        }
        return out;
    }

    static boolean sosOn(Models.Elder e) {
        return e.extras.optBoolean(COL_SOS, false);
    }

    static boolean isDemo(Models.Elder e) {
        return e.extras.optBoolean(COL_DEMO, false);
    }

    /** The contact URGENCIA calls ("" = face 1). */
    static String urgentContactId(Models.Elder e) {
        return e.extras.isNull(COL_URGENT) ? "" : e.extras.optString(COL_URGENT, "");
    }

    /** The order her phone uses now, from what the family saved and the buttons she has. */
    static List<String> order(Models.Elder e) {
        return HomeOrder.resolve(savedOrder(e), HomeOrder.available(e.showRadioTile, e.showBankTile,
                e.showWhatsappTile, sosOn(e), customKeys(e.id)));
    }

    /**
     * Saves a new order (the buttons shown, in the order given). Saved keys the list does not show
     * keep their place: switched-off buttons, and family buttons until their list has loaded.
     */
    static void saveOrder(FamilyStore store, String elderId, List<String> order) {
        Models.Elder e = store.elder(elderId);
        List<String> saved = e == null ? Collections.emptyList() : savedOrder(e);
        List<String> full = HomeOrder.keepHidden(saved, order, cache(elderId).buttonsLoaded);
        store.setElderField(elderId, COL_TILE_ORDER, new JSONArray(HomeOrder.toSave(full)));
    }

    // ------------------------------------------------------------------------------------------
    // Family buttons on her home (elder_apps, on_home) and expired notices (elder_expired_notices)

    /** A button the family put on her home: its tile key and the label her phone shows. */
    static final class HomeButton {
        final String key;
        final String label;

        HomeButton(String key, String label) {
            this.key = key;
            this.label = label;
        }
    }

    /**
     * A missed call or message that left her screens (it expired), from the last 7 days. Who and
     * when only: the cloud never keeps the text of a message (migration 012).
     */
    static final class ExpiredNotice {
        String id = "";
        /** "call" or "sms" */
        String kind = "call";
        String sender = "";
        String phone = "";
        boolean known;
        int count = 1;
        long happenedAt;
        long seenAt;
        long expiredAt;

        boolean isCall() {
            return "call".equals(kind);
        }
    }

    private static final class Cache {
        List<HomeButton> buttons = Collections.emptyList();
        /** True once the family buttons were read: until then a custom key may still exist. */
        boolean buttonsLoaded;
        /** null = not read yet or the cloud has no such table. */
        List<ExpiredNotice> notices;
        String noticesError;
        long askedAt;
    }

    private static final Map<String, Cache> CACHE = new HashMap<>();

    private static Cache cache(String elderId) {
        Cache c = CACHE.get(elderId);
        if (c == null) {
            c = new Cache();
            CACHE.put(elderId, c);
        }
        return c;
    }

    static List<HomeButton> buttons(String elderId) {
        return cache(elderId).buttons;
    }

    static List<String> customKeys(String elderId) {
        List<String> keys = new ArrayList<>();
        for (HomeButton b : buttons(elderId)) keys.add(b.key);
        return keys;
    }

    /** Label of a family button key ("" when unknown). */
    static String buttonLabel(String elderId, String key) {
        for (HomeButton b : buttons(elderId)) if (b.key.equals(key)) return b.label;
        return "";
    }

    /** Expired notices of the last 7 days, newest first; null until read (or with no such table). */
    static List<ExpiredNotice> notices(String elderId) {
        return cache(elderId).notices;
    }

    static String noticesError(String elderId) {
        return cache(elderId).noticesError;
    }

    /**
     * Reads the family buttons and the expired notices of one grandparent, at most every 15 s
     * (force skips the wait). onChanged runs on the main thread after an answer.
     */
    static void refresh(FamilyStore store, String elderId, boolean force, Runnable onChanged) {
        if (!store.isCloudConfigured() || elderId == null || elderId.isEmpty()) return;
        Models.Elder e = store.elder(elderId);
        if (e == null || e.isSample) return;
        Cache c = cache(elderId);
        long now = System.currentTimeMillis();
        if (!force && now - c.askedAt < TTL_MS) return;
        c.askedAt = now;
        String url = store.supabaseUrl(), key = store.supabaseKey();
        String id = CloudClient.enc(elderId);
        NET.execute(() -> {
            CloudClient.Response apps = CloudClient.request(url, key, "GET", "elder_apps?elder_id=eq." + id
                    + "&on_home=eq.true&select=item_id,kind,label,button_label&order=item_id.asc", null, null);
            CloudClient.Response notices = CloudClient.request(url, key, "GET", "elder_expired_notices?elder_id=eq."
                    + id + "&select=" + NOTICE_COLUMNS + "&order=expired_at.desc&limit=" + NOTICES_SHOWN, null, null);
            List<HomeButton> buttons = apps.ok() ? parseButtons(apps.rows()) : null;
            List<ExpiredNotice> list = notices.ok() ? parseNotices(notices.rows()) : null;
            String error = notices.ok() || notices.status == 404 ? null
                    : (notices.error != null ? notices.error : "HTTP " + notices.status);
            MAIN.post(() -> {
                Cache live = cache(elderId);
                if (buttons != null) {
                    live.buttons = buttons;
                    live.buttonsLoaded = true;
                }
                if (list != null || notices.status == 404) live.notices = list;
                live.noticesError = error;
                if (onChanged != null) onChanged.run();
            });
        });
    }

    /** Removes one notice from the cloud list every family device reads (her phone is not affected). */
    static void deleteNotice(FamilyStore store, String elderId, String noticeId, Runnable onDone) {
        Cache c = cache(elderId);
        if (c.notices != null) {
            List<ExpiredNotice> kept = new ArrayList<>();
            for (ExpiredNotice n : c.notices) if (!n.id.equals(noticeId)) kept.add(n);
            c.notices = kept;
        }
        if (!store.isCloudConfigured()) return;
        String url = store.supabaseUrl(), key = store.supabaseKey();
        String path = "elder_expired_notices?elder_id=eq." + CloudClient.enc(elderId) + "&id=eq." + CloudClient.enc(noticeId);
        NET.execute(() -> {
            CloudClient.Response r = CloudClient.request(url, key, "DELETE", path, null, null);
            MAIN.post(() -> {
                if (!r.ok()) store.showToast("Não foi possível tirar o aviso: " + RemoteCloud.reason(r), FamilyStore.TOAST_WARNING);
                if (onDone != null) onDone.run();
            });
        });
    }

    private static List<HomeButton> parseButtons(JSONArray rows) {
        List<HomeButton> out = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject o = CloudClient.Response.row(rows, i);
            String key = HomeOrder.customKey(FamilyStore.str(o, "item_id", ""));
            if (key == null) continue;
            String label = FamilyStore.str(o, "button_label", "");
            if (label.trim().isEmpty()) label = FamilyStore.str(o, "label", "");
            out.add(new HomeButton(key, FamilyLabels.forDisplay(label).toUpperCase(java.util.Locale.forLanguageTag("pt-PT"))));
        }
        return out;
    }

    private static List<ExpiredNotice> parseNotices(JSONArray rows) {
        List<ExpiredNotice> out = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject o = CloudClient.Response.row(rows, i);
            ExpiredNotice n = new ExpiredNotice();
            n.id = FamilyStore.str(o, "id", "");
            if (n.id.isEmpty()) continue;
            n.kind = FamilyStore.str(o, "kind", "call");
            n.sender = FamilyStore.str(o, "sender", "");
            n.phone = FamilyStore.str(o, "phone", "");
            n.known = o.optBoolean("known", false);
            n.count = Math.max(1, o.optInt("call_count", 1));
            n.happenedAt = Models.parseTimestamp(FamilyStore.str(o, "happened_at", ""));
            n.seenAt = Models.parseTimestamp(FamilyStore.str(o, "seen_at", ""));
            n.expiredAt = Models.parseTimestamp(FamilyStore.str(o, "expired_at", ""));
            out.add(n);
        }
        return out;
    }
}
