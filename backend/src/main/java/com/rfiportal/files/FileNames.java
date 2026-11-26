package com.rfiportal.files;

import java.util.regex.Pattern;

public final class FileNames {

    private static final int MAX_LENGTH = 255;
    /** ASCII and C1 controls, bidi controls (override/isolate/marks), ALM and quotes: nothing that can disguise a name. */
    private static final Pattern STRIP = Pattern.compile(
            "[\\p{Cntrl}\\x{0080}-\\x{009F}\\x{200E}\\x{200F}\\x{202A}-\\x{202E}\\x{2066}-\\x{2069}\\x{061C}\"]");

    private FileNames() {}

    /** Strips directories and unsafe characters and caps the length; for metadata only, never for a path. */
    public static String sanitize(String original) {
        String n = original == null ? "" : original;
        n = n.substring(Math.max(n.lastIndexOf('/'), n.lastIndexOf('\\')) + 1);
        n = STRIP.matcher(n).replaceAll("").strip();
        if (n.length() > MAX_LENGTH) {
            int dot = n.lastIndexOf('.');
            String ext = dot >= 0 && n.length() - dot <= 10 ? n.substring(dot) : "";
            int cut = MAX_LENGTH - ext.length();
            if (cut > 0 && Character.isHighSurrogate(n.charAt(cut - 1))) {
                cut--; // never split a surrogate pair
            }
            n = n.substring(0, cut) + ext;
        }
        return n.isBlank() ? "document" : n;
    }

    public static String extension(String sanitizedName) {
        int dot = sanitizedName.lastIndexOf('.');
        return dot < 0 ? "" : sanitizedName.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
    }
}
