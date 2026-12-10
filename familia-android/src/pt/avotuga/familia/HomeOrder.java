package pt.avotuga.familia;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pure rules of her home buttons (no Android classes, so tools/HomeV2SelfTest runs them on a JVM).
 *
 * The family stores the order in elders.tile_order (migration 012) as tile keys. Her phone shows
 * page 1 with 6 cells: the first 6 buttons, or the first 5 and «MÁS COSAS» when there are more.
 * The rest go on page 2 («MÁS COSAS»). At most MAX_TILES buttons are shown in all.
 */
final class HomeOrder {
    private HomeOrder() {}

    static final String PHONE = "phone";
    static final String WHATSAPP = "whatsapp";
    static final String PHOTOS = "photos";
    /** PREGUNTAR. */
    static final String ASK = "ask";
    static final String RADIO = "radio";
    static final String CAMERA = "camera";
    static final String LUPA = "lupa";
    static final String BANK = "bank";
    /** URGENCIA. */
    static final String SOS = "sos";
    /** Not a button of hers: the cell that opens page 2. Never stored. */
    static final String MORE = "more";
    /** A family button: custom:&lt;item_id of elder_apps&gt;. */
    static final String CUSTOM_PREFIX = "custom:";

    /** Default order (spec D15): page 1 LLAMAR, WHATSAPP, FOTOS, PREGUNTAR, RADIO; page 2 the rest. */
    static final List<String> DEFAULT = Collections.unmodifiableList(Arrays.asList(
            PHONE, WHATSAPP, PHOTOS, ASK, RADIO, CAMERA, LUPA, BANK, SOS));

    static final int PAGE_CELLS = 6;
    /** Most buttons her phone shows, both pages together (MÁS COSAS not counted). */
    static final int MAX_TILES = 10;
    /** Most keys the cloud accepts in tile_order (012). */
    static final int MAX_KEYS = 24;

    private static final Pattern KEY = Pattern.compile("^([a-z][a-z0-9_]{0,23}|custom:[A-Za-z0-9._:-]{1,160})$");

    /** Same shape the cloud checks (012 tile_order_ok). */
    static boolean validKey(String key) {
        return key != null && KEY.matcher(key).matches();
    }

    static boolean isCustom(String key) {
        return key != null && key.startsWith(CUSTOM_PREFIX);
    }

    /** custom:&lt;itemId&gt;, or null when itemId cannot make a valid key. */
    static String customKey(String itemId) {
        String k = CUSTOM_PREFIX + (itemId == null ? "" : itemId);
        return validKey(k) ? k : null;
    }

    /**
     * The buttons she has, in default order: the fixed ones, then the ones the family switched on,
     * then the family buttons (custom keys) in the order given.
     */
    static List<String> available(boolean radio, boolean bank, boolean whatsapp, boolean sos, List<String> customKeys) {
        List<String> out = new ArrayList<>();
        for (String k : DEFAULT) {
            if (RADIO.equals(k) && !radio) continue;
            if (BANK.equals(k) && !bank) continue;
            if (WHATSAPP.equals(k) && !whatsapp) continue;
            if (SOS.equals(k) && !sos) continue;
            out.add(k);
        }
        if (customKeys != null) {
            for (String k : customKeys) if (isCustom(k) && validKey(k) && !out.contains(k)) out.add(k);
        }
        return out;
    }

    /**
     * The order her phone uses: the saved keys she has, in saved order, then the buttons the saved
     * order does not mention, in default order. Unknown or switched-off keys are skipped.
     */
    static List<String> resolve(List<String> saved, List<String> available) {
        Set<String> out = new LinkedHashSet<>();
        if (saved != null) for (String k : saved) if (available.contains(k)) out.add(k);
        out.addAll(available);
        return new ArrayList<>(out);
    }

    /** Buttons of page 1 (the cell for MÁS COSAS not included). */
    static int firstPageCount(int total) {
        int shown = Math.min(total, MAX_TILES);
        return shown <= PAGE_CELLS ? shown : PAGE_CELLS - 1;
    }

    static boolean needsMore(int total) {
        return Math.min(total, MAX_TILES) > PAGE_CELLS;
    }

    /** Page 1 as her phone draws it: the first buttons, then MORE when page 2 is needed. */
    static List<String> firstPage(List<String> order) {
        List<String> page = new ArrayList<>(order.subList(0, firstPageCount(order.size())));
        if (needsMore(order.size())) page.add(MORE);
        return page;
    }

    /** 1 = page 1, 2 = page 2 (MÁS COSAS), 0 = does not fit (beyond MAX_TILES). */
    static int pageOf(int index, int total) {
        if (index >= MAX_TILES) return 0;
        return index < firstPageCount(total) ? 1 : 2;
    }

    /** A copy of order with the button at from moved to to (both clamped). */
    static List<String> moved(List<String> order, int from, int to) {
        List<String> out = new ArrayList<>(order);
        if (from < 0 || from >= out.size()) return out;
        int dest = Math.max(0, Math.min(out.size() - 1, to));
        String k = out.remove(from);
        out.add(dest, k);
        return out;
    }

    /**
     * The order to save after the family moved a button: order (the buttons shown in the list)
     * plus the saved keys the list does not show, each put back right after the key it followed
     * in saved. Those are buttons switched off now (RADIO, MI BANCO…), which get their place back
     * when switched on again, and family buttons while their list has not loaded (customKnown
     * false): without this one tap would drop them from the order. Once the list has loaded
     * (customKnown true), a custom key it does not have is a removed button and is dropped.
     */
    static List<String> keepHidden(List<String> saved, List<String> order, boolean customKnown) {
        List<String> out = new ArrayList<>(order);
        if (saved == null) return out;
        String previous = null;
        for (String k : saved) {
            if (out.contains(k)) {
                previous = k;
                continue;
            }
            if (!validKey(k) || MORE.equals(k) || (isCustom(k) && customKnown)) continue;
            out.add(previous == null ? 0 : out.indexOf(previous) + 1, k);
            previous = k;
        }
        return out;
    }

    /** Spanish emergency services, as on her phone (TelecomHelper): URGENCIA never dials them. */
    private static final Set<String> EMERGENCY_NUMBERS = new java.util.HashSet<>(Arrays.asList("112", "061", "091"));

    /** True when phone, digits only, is 112, 061 or 091. */
    static boolean isEmergencyNumber(String phone) {
        if (phone == null) return false;
        StringBuilder d = new StringBuilder();
        for (int i = 0; i < phone.length(); i++) if (Character.isDigit(phone.charAt(i))) d.append(phone.charAt(i));
        return EMERGENCY_NUMBERS.contains(d.toString());
    }

    /** What goes into tile_order: valid keys only, no repeats, never MORE, at most MAX_KEYS. */
    static List<String> toSave(List<String> order) {
        Set<String> out = new LinkedHashSet<>();
        for (String k : order) if (validKey(k) && !MORE.equals(k)) out.add(k);
        List<String> list = new ArrayList<>(out);
        return list.size() > MAX_KEYS ? new ArrayList<>(list.subList(0, MAX_KEYS)) : list;
    }
}
