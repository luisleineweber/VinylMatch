package com.hctamlyniv.discogs.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A Discogs destination together with the server-side evidence used to select it.
 *
 * @param releaseId       the most-owned vinyl release, used when an action needs one concrete pressing
 * @param masterId        the master that groups the pressings, when Discogs has one
 * @param pressings       number of vinyl pressings seen for this album
 * @param pressingsCapped true when Discogs has more pressings than the lookup read
 * @param checkedAt       epoch millis of the vinyl lookup; null for entries that predate it
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DiscogsMatch(
        String url,
        String matchType,
        String confidence,
        String source,
        String reason,
        boolean vinylFormatConfirmed,
        Integer releaseId,
        Integer masterId,
        Integer pressings,
        boolean pressingsCapped,
        Long checkedAt
) {
    /** The album is on Discogs, but no vinyl pressing is listed. */
    public static final String NO_VINYL = "NO_VINYL";
    public static final String SEARCH_ONLY = "SEARCH_ONLY";
    /** No Discogs credentials exist, so nothing was checked. Like UNAVAILABLE, this is not a result. */
    public static final String NOT_CONNECTED = "NOT_CONNECTED";
    /** Discogs could not be asked right now. This is not a result: callers retry and never cache it. */
    public static final String UNAVAILABLE = "UNAVAILABLE";

    public DiscogsMatch(String url, String matchType, String confidence, String source, String reason,
                        boolean vinylFormatConfirmed) {
        this(url, matchType, confidence, source, reason, vinylFormatConfirmed, null, null, null, false, null);
    }

    public static DiscogsMatch legacyCache(String url) {
        return new DiscogsMatch(
                url,
                "MANUAL_REVIEW",
                "LOW",
                "LEGACY_CACHE",
                "Saved before match evidence was recorded; verify the release on Discogs.",
                false
        );
    }

    public static DiscogsMatch curated(String url) {
        return new DiscogsMatch(
                url,
                url != null && url.toLowerCase().contains("/master/") ? "EXACT_MASTER" : "EXACT_RELEASE",
                "HIGH",
                "MANUAL_CURATION",
                "A VinylMatch curator selected this Discogs entry.",
                false
        );
    }

    public DiscogsMatch checkedAt(long millis) {
        return new DiscogsMatch(url, matchType, confidence, source, reason, vinylFormatConfirmed,
                releaseId, masterId, pressings, pressingsCapped, millis);
    }

    public DiscogsMatch withUrl(String newUrl) {
        return new DiscogsMatch(newUrl, matchType, confidence, source, reason, vinylFormatConfirmed,
                releaseId, masterId, pressings, pressingsCapped, checkedAt);
    }

    public Map<String, Object> asMap() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("url", url);
        values.put("matchType", matchType);
        values.put("confidence", confidence);
        values.put("source", source);
        values.put("reason", reason);
        values.put("vinylFormatConfirmed", vinylFormatConfirmed);
        values.put("releaseId", releaseId);
        values.put("masterId", masterId);
        values.put("pressings", pressings);
        values.put("pressingsCapped", pressingsCapped);
        return values;
    }
}
