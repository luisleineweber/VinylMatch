/** Text and album helpers shared by the playlist page, the shop links, and the curation page. */

const EDITION_WORDS = "deluxe|expanded|remaster(?:ed)?|anniversary|edition|reissue|bonus|explicit|mono|stereo|special|collector'?s";
const NOISE_BRACKETS = new RegExp(
    `\\s*[([{](?:(?:feat\\.?|ft\\.?|featuring|with)\\s[^)\\]}]*|(?:original|music from)\\b[^)\\]}]*|[^)\\]}]*\\b(?:${EDITION_WORDS})\\b[^)\\]}]*)[)\\]}]`,
    "gi");
const NOISE_SUFFIX = new RegExp(`\\s+-\\s+[^-]*\\b(?:${EDITION_WORDS}|single|ep)\\b.*$`, "i");

function normalize(value) {
    return (value || "").toString().trim().toLowerCase();
}

/**
 * Returns the first name of a Spotify artist list. Spotify joins artists with commas only,
 * so "&", "and" and "/" belong to names such as "Simon & Garfunkel" or "AC/DC".
 */
function primaryArtist(artist) {
    if (!artist)
        return "";
    const first = artist.replace(/\s+(?:feat\.?|featuring|ft\.?)\s+.*$/i, "").split(/\s*[,;]\s+/)[0].trim();
    return first || artist.trim();
}

/** The artist a record is filed under. Playlists saved before albumArtist existed fall back to the track artist. */
function recordArtist(track) {
    return track?.albumArtist || primaryArtist(track?.artist);
}

/** Removes edition notes and guest credits, but keeps title words such as "(Taylor's Version)". */
function normalizeForSearch(value) {
    if (!value)
        return "";
    const core = value.replace(NOISE_BRACKETS, "").replace(NOISE_SUFFIX, "").replace(/\s+/g, " ").trim();
    return core || value.trim();
}

function buildAlbumKey(track) {
    const year = typeof track?.releaseYear === "number" ? track.releaseYear : "";
    return `${normalize(recordArtist(track))}|${normalize(normalizeForSearch(track?.album))}|${year}`;
}

/** Lists each album once. Albums without a Discogs link come first. */
function buildCurationQueue(tracks) {
    if (!Array.isArray(tracks))
        return [];
    const queue = new Map();
    for (const track of tracks) {
        if (!track?.album)
            continue;
        const key = buildAlbumKey(track);
        if (queue.has(key))
            continue;
        queue.set(key, {
            artist: recordArtist(track),
            album: track.album,
            releaseYear: typeof track.releaseYear === "number" ? track.releaseYear : null,
            trackName: track.trackName,
            coverUrl: track.coverUrl,
            discogsAlbumUrl: track.discogsAlbumUrl,
            missing: track.discogsAlbumUrl ? [] : ["Discogs"],
        });
    }
    return [...queue.values()].sort((a, b) => Number(Boolean(a.discogsAlbumUrl)) - Number(Boolean(b.discogsAlbumUrl)));
}

/** Reads the playlist ID from a Spotify link, a spotify: URI, or a bare ID. */
function getPlaylistIdFromUrl(value) {
    const text = (value || "").trim();
    const direct = /^(?:spotify:playlist:)?([A-Za-z0-9]{22})$/.exec(text);
    if (direct)
        return direct[1];
    try {
        const parsed = new URL(/^(?:open|play)\.spotify\.com\//i.test(text) ? `https://${text}` : text);
        const host = parsed.hostname.toLowerCase();
        if (!/^https?:$/.test(parsed.protocol) || !(host === "spotify.com" || host.endsWith(".spotify.com")))
            return null;
        // Shared links can carry a language prefix: /intl-de/playlist/…
        return /^\/(?:intl-[a-z-]+\/)?playlist\/([A-Za-z0-9]{22})\/?$/i.exec(parsed.pathname)?.[1] ?? null;
    }
    catch (_a) {
        return null;
    }
}

export { buildAlbumKey, buildCurationQueue, getPlaylistIdFromUrl, normalizeForSearch, primaryArtist, recordArtist };
