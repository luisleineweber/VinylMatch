package com.hctamlyniv.discogs.model;

import java.util.Set;

/** Releases in a Discogs wantlist or collection, and the masters they belong to. */
public record LibraryIds(Set<Integer> releases, Set<Integer> masters) {
    public static final LibraryIds EMPTY = new LibraryIds(Set.of(), Set.of());

    public boolean contains(DiscogsRef ref) {
        return ref.master() ? masters.contains(ref.id()) : releases.contains(ref.id());
    }
}
