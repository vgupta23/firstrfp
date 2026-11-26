package com.rfiportal.response;

/**
 * Makes one exported cell safe for spreadsheets: values that a spreadsheet could take for a formula (or a DDE
 * command) get a leading single quote so they stay visible but inert, and characters that are invalid in XML 1.0
 * (which POI refuses) or are control characters are removed. Applied to every cell that holds user-controlled text.
 */
final class CellSanitizer {

    static final int MAX_CELL = 32_000;
    static final String TRUNCATED = "\u2026 [truncated]";

    private CellSanitizer() {}

    /** Neutralises formula prefixes and strips control and XML-invalid characters; never returns null. */
    static String safe(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String cleaned = clean(value);
        return dangerous(cleaned) ? "'" + cleaned : cleaned;
    }

    /** {@link #safe} plus the 32,000 character cap (Excel's limit is 32,767) with a trailing marker. */
    static String cell(String value) {
        String s = safe(value);
        if (s.length() <= MAX_CELL) {
            return s;
        }
        int cut = MAX_CELL - TRUNCATED.length();
        if (Character.isHighSurrogate(s.charAt(cut - 1))) {
            cut--;
        }
        return s.substring(0, cut) + TRUNCATED;
    }

    private static boolean dangerous(String v) {
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '\t' || c == '\r') {
                return true; // a tab or CR led value can hide the real first character from a spreadsheet
            }
            if (ignorable(c)) {
                continue;
            }
            return c == '=' || c == '+' || c == '-' || c == '@';
        }
        return false;
    }

    /** Whitespace, control and invisible format characters a spreadsheet may skip before reading a formula. */
    private static boolean ignorable(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || Character.isISOControl(c)
                || c == '\uFEFF' || c == '\u180E' || c == '\u00AD' || (c >= '\u200B' && c <= '\u200F') || (c >= '\u202A' && c <= '\u202E')
                || (c >= '\u2060' && c <= '\u2064') || (c >= '\u2066' && c <= '\u2069') || c == '\u061C';
    }

    private static String clean(String v) {
        StringBuilder sb = new StringBuilder(v.length());
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 < v.length() && Character.isLowSurrogate(v.charAt(i + 1))) {
                    sb.append(c).append(v.charAt(++i));
                }
            } else if (c == '\t' || c == '\n'
                    || (c >= 0x20 && c <= 0xD7FF && c != 0x7F && !(c >= 0x80 && c <= 0x9F))
                    || (c >= 0xE000 && c <= 0xFFFD)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
