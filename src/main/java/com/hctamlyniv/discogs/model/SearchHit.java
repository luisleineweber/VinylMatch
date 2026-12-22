package com.hctamlyniv.discogs.model;

import java.util.List;

/** One row of a Discogs database search. {@code title} is the combined "Artist - Album" text. */
public record SearchHit(
        int id,
        Integer masterId,
        String title,
        Integer year,
        List<String> formats,
        int owners,
        String url
) {}
