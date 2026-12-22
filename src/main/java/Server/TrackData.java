package Server;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.hctamlyniv.discogs.model.DiscogsMatch;

public class TrackData {

    private final String spotifyTrackId;
    private final String trackName;
    private final String artist;
    private final String album;
    private final Integer releaseYear;
    private final String albumUrl;
    private final String discogsAlbumUrl;
    private final DiscogsMatch discogsMatch;
    private final String barcode;
    private final String coverUrl;
    private final String albumArtist;
    private final String albumType;

    @JsonCreator
    public TrackData(@JsonProperty("spotifyTrackId") String spotifyTrackId,
                     @JsonProperty("trackName") String trackName,
                     @JsonProperty("artist") String artist,
                     @JsonProperty("album") String album,
                     @JsonProperty("releaseYear") Integer releaseYear,
                     @JsonProperty("albumUrl") String albumUrl,
                     @JsonProperty("discogsAlbumUrl") String discogsAlbumUrl,
                     @JsonProperty("discogsMatch") DiscogsMatch discogsMatch,
                     @JsonProperty("barcode") String barcode,
                     @JsonProperty("coverUrl") String coverUrl,
                     @JsonProperty("albumArtist") String albumArtist,
                     @JsonProperty("albumType") String albumType) {
        this.spotifyTrackId = (spotifyTrackId != null && !spotifyTrackId.isBlank()) ? spotifyTrackId : null;
        this.trackName = (trackName != null && !trackName.isBlank()) ? trackName : "Unknown";
        this.artist = (artist != null && !artist.isBlank()) ? artist : "Unknown";
        this.album = (album != null && !album.isBlank()) ? album : "Unknown";
        this.releaseYear = releaseYear;
        this.albumUrl = albumUrl;
        this.discogsAlbumUrl = discogsAlbumUrl;
        this.discogsMatch = discogsMatch;
        this.barcode = barcode;
        this.coverUrl = coverUrl;
        this.albumArtist = albumArtist;
        this.albumType = albumType;
    }

    /** For callers without Spotify album details. */
    public TrackData(String spotifyTrackId, String trackName, String artist, String album, Integer releaseYear,
                     String albumUrl, String discogsAlbumUrl, DiscogsMatch discogsMatch, String barcode, String coverUrl) {
        this(spotifyTrackId, trackName, artist, album, releaseYear, albumUrl, discogsAlbumUrl, discogsMatch,
                barcode, coverUrl, null, null);
    }

    public TrackData(String spotifyTrackId,
                     String trackName,
                     String artist,
                     String album,
                     Integer releaseYear,
                     String albumUrl,
                     String discogsAlbumUrl,
                     String barcode,
                     String coverUrl) {
        this(spotifyTrackId, trackName, artist, album, releaseYear, albumUrl, discogsAlbumUrl, null, barcode, coverUrl, null, null);
    }

    public String getTrackName() {
        return trackName;
    }

    public String getSpotifyTrackId() {
        return spotifyTrackId;
    }

    public String getArtist() {
        return artist;
    }

    public String getAlbum() {
        return album;
    }

    public String getAlbumUrl() {
        return albumUrl;
    }

    public Integer getReleaseYear() {
        return releaseYear;
    }

    public String getAlbumArtist() {
        return albumArtist;
    }

    /** Spotify album type: "album", "single" or "compilation". */
    public String getAlbumType() {
        return albumType;
    }

    public String getCoverUrl() {
        return coverUrl;
    }

    public String getDiscogsAlbumUrl() {
        return discogsAlbumUrl;
    }

    public DiscogsMatch getDiscogsMatch() {
        return discogsMatch;
    }

    public String getBarcode() {
        return barcode;
    }

    @Override
    public String toString() {
        return "TrackData{" +
                "spotifyTrackId='" + spotifyTrackId + '\'' +
                ", trackName='" + trackName + '\'' +
                ", artist='" + artist + '\'' +
                ", album='" + album + '\'' +
                ", releaseYear='" + releaseYear + '\'' +
                ", albumUrl='" + albumUrl + '\'' +
                ", discogsAlbumUrl='" + discogsAlbumUrl + '\'' +
                ", barcode='" + barcode + '\'' +
                ", coverUrl='" + coverUrl + '\'' +
                '}';
    }

}
