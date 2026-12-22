package com.hctamlyniv.discogs.model;

/** A Discogs master or release. The two ID ranges overlap, so the kind is part of the identity. */
public record DiscogsRef(boolean master, int id) {}
