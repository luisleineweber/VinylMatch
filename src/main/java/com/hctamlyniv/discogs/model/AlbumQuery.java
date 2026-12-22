package com.hctamlyniv.discogs.model;

/**
 * The album to look up. {@code artist} is the album artist when Spotify supplies one, otherwise the track artists.
 *
 * @param albumType Spotify album type ("album", "single", "compilation"), or null when unknown
 */
public record AlbumQuery(String artist, String album, Integer year, String albumType, String barcode) {
    public AlbumQuery(String artist, String album, Integer year) {
        this(artist, album, year, null, null);
    }
}
