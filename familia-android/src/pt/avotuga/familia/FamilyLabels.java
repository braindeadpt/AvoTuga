package pt.avotuga.familia;

import java.text.Normalizer;

/**
 * Names and button labels the family writes for her phone (spec §5.4, graft A5): at most 10
 * characters and no emoji. Her phone draws names at 22-24 sp and labels on a pill, where an 11th
 * letter or an emoji does not fit or reads as noise. Values longer than that, written before this
 * rule, are shown cut with an ellipsis and never rewritten in the cloud.
 * Pure Java, so tools/HomeV2SelfTest runs it on a JVM.
 */
final class FamilyLabels {
    private FamilyLabels() {}

    static final int MAX = 10;
    static final String ELLIPSIS = "…";

    /** Emoji and the invisible pieces emoji are built from. Letters, digits and punctuation stay. */
    static boolean isEmojiPart(int cp) {
        if (cp == 0x200D || cp == 0x20E3 || cp == 0xFE0E || cp == 0xFE0F) return true;  // ZWJ, keycap, variation
        if (cp >= 0xE0020 && cp <= 0xE007F) return true;  // tag characters (flag sequences)
        if (cp >= 0x1F3FB && cp <= 0x1F3FF) return true;  // skin tones
        if (cp >= 0x1F000 && cp <= 0x1FAFF) return true;  // pictographs, flags, symbols
        if (cp >= 0x2600 && cp <= 0x27BF) return true;    // misc symbols and dingbats
        if (cp >= 0x2B00 && cp <= 0x2BFF) return true;    // arrows and stars used as emoji
        int type = Character.getType(cp);
        return type == Character.OTHER_SYMBOL || type == Character.SURROGATE
                || type == Character.PRIVATE_USE || type == Character.UNASSIGNED
                || Character.isISOControl(cp);
    }

    /** Without emoji, NFC, spaces collapsed, trimmed. No length limit. */
    static String stripEmoji(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFC);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < n.length(); ) {
            int cp = n.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp)) out.append(' ');
            else if (!isEmojiPart(cp)) out.appendCodePoint(cp);
        }
        return out.toString().replaceAll(" {2,}", " ").trim();
    }

    /** What is saved: stripEmoji, then at most MAX characters (code points). */
    static String clean(String s) {
        return cut(stripEmoji(s), MAX).trim();
    }

    /**
     * The name to save from an editor: cleaned when the family typed it, kept as it was (only
     * trimmed) when the field still holds the stored name. A contact saved for another reason
     * (a new number, a photo) must not have «Mari Carmen» cut to «Mari Carme»: her phone says
     * that name and matches it when she asks to call someone.
     */
    static String nameToSave(String typed, String stored) {
        if (stored != null && typed != null && typed.equals(stored)) return typed.trim();
        return clean(typed);
    }

    /** While typing: emoji dropped, at most MAX characters, spaces kept as typed. */
    static String filterInput(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder();
        int count = 0;
        for (int i = 0; i < s.length() && count < MAX; ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (isEmojiPart(cp)) continue;
            out.appendCodePoint(cp);
            count++;
        }
        return out.toString();
    }

    /** How a name or label is shown: no emoji, and longer than MAX cut to MAX - 1 plus «…». */
    static String forDisplay(String s) {
        String clean = stripEmoji(s);
        if (clean.codePointCount(0, clean.length()) <= MAX) return clean;
        return cut(clean, MAX - 1).trim() + ELLIPSIS;
    }

    /** True when the stored value has emoji or more than MAX characters. */
    static boolean breaksRule(String s) {
        String clean = stripEmoji(s);
        return clean.codePointCount(0, clean.length()) > MAX || !clean.equals(s == null ? "" : s.trim());
    }

    private static String cut(String s, int max) {
        if (s.codePointCount(0, s.length()) <= max) return s;
        return s.substring(0, s.offsetByCodePoints(0, max));
    }
}
