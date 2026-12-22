package com.hctamlyniv.discogs.model;

import java.util.List;

/** One page of Discogs search rows and the number of rows Discogs found in total. */
public record SearchPage(List<SearchHit> hits, int total) {
    public boolean truncated() {
        return total > hits.size();
    }

    /** Keeps the vinyl rows. Rows that Discogs left off this page stay counted. */
    public SearchPage vinylOnly() {
        List<SearchHit> vinyl = hits.stream().filter(hit -> hit.formats().contains("Vinyl")).toList();
        return new SearchPage(vinyl, vinyl.size() + total - hits.size());
    }
}
