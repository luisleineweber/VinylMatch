package com.hctamlyniv.discogs;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** Text rules for comparing Spotify album metadata with Discogs titles. */
public final class DiscogsNormalizer {

    private static final String EDITION_WORDS =
            "deluxe|expanded|remaster(?:ed)?|anniversary|edition|reissue|bonus|explicit|mono|stereo|special|collector'?s";

    /** Brackets that describe an edition or guests. Others, such as "(Taylor's Version)", belong to the title. */
    private static final Pattern NOISE_BRACKETS = Pattern.compile(
            "\\s*[(\\[{](?:(?:feat\\.?|ft\\.?|featuring|with)\\s[^)\\]}]*"
                    + "|(?:original|music from)\\b[^)\\]}]*"
                    + "|[^)\\]}]*\\b(?:" + EDITION_WORDS + ")\\b[^)\\]}]*)[)\\]}]",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NOISE_SUFFIX = Pattern.compile(
            "\\s+-\\s+[^-]*\\b(?:" + EDITION_WORDS + "|single|ep)\\b.*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern TRAILING_EDITION = Pattern.compile(
            "(?<=\\S)\\s+(?:\\d+(?:st|nd|rd|th)\\s+)?(?:super\\s+|special\\s+|limited\\s+)*"
                    + "(?:deluxe|expanded|anniversary|remastered|collector'?s|special|limited)(?:\\s+(?:edition|version))?$"
                    + "|(?<=\\S)\\s+ep$",
            Pattern.CASE_INSENSITIVE);
    private DiscogsNormalizer() {}

    /** Removes edition notes, guest credits and format suffixes, but keeps words that belong to the title. */
    public static String coreTitle(String title) {
        if (title == null) return "";
        String core = NOISE_BRACKETS.matcher(title).replaceAll("");
        core = NOISE_SUFFIX.matcher(core).replaceFirst("");
        core = TRAILING_EDITION.matcher(core.trim()).replaceFirst("");
        core = canonicalizeWhitespace(core).trim();
        return core.isEmpty() ? title.trim() : core;
    }

    /** Folds case, accents and punctuation. "R.O.O.T.S." and "ROOTS" give the same key. */
    public static String compareKey(String value) {
        if (value == null) return "";
        return stripDiacritics(value).toLowerCase(java.util.Locale.ROOT)
                .replace("&", " and ")
                .replaceAll("['’`.]", "")
                .replaceAll("[^\\p{L}\\p{N}]+", " ")
                .trim()
                .replaceFirst("^the (?=.)", "");
    }

    public static String stripDiacritics(String s) {
        if (s == null) return null;
        String norm = Normalizer.normalize(s, Normalizer.Form.NFD);
        return norm.replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
    }

    public static String canonicalizeWhitespace(String s) {
        return s == null ? null : s.replaceAll("\\s+", " ");
    }
}
