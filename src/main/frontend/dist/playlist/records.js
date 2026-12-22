/** Turns playlist tracks into records and describes what is known about each one. No DOM access here. */

import { normalizeForSearch, recordArtist } from "../common/playlist-utils.js";

export const FILTERS = ["all", "vinyl", "check", "none"];

export function safeDiscogsUrl(url) {
    try {
        const parsed = new URL(url);
        const host = parsed.hostname.toLowerCase();
        const isDiscogs = host === "discogs.com" || host.endsWith(".discogs.com");
        return isDiscogs && /^https?:$/.test(parsed.protocol) ? parsed.href : null;
    }
    catch (_a) {
        return null;
    }
}

/** Editions of one album share a record. A single keeps its own record, because it is a different disc. */
function recordKey(track) {
    const fold = (text) => text.normalize("NFD").replace(/\p{M}+/gu, "").toLowerCase().trim();
    const type = track.albumType === "single" ? "single" : "album";
    return [fold(recordArtist(track)), fold(normalizeForSearch(track.album)), type].join("|");
}

/** Adds tracks to the records map and returns the records that are new. */
export function addTracks(records, tracks) {
    const added = [];
    for (const track of tracks) {
        if (!track?.album)
            continue;
        const key = recordKey(track);
        let record = records.get(key);
        if (!record) {
            record = {
                key,
                position: records.size,
                artist: recordArtist(track),
                album: track.album,
                albumType: track.albumType ?? null,
                releaseYear: track.releaseYear ?? null,
                albumUrl: track.albumUrl ?? null,
                coverUrl: track.coverUrl ?? null,
                barcode: track.barcode ?? null,
                tracks: [],
                match: null,
                library: null,
            };
            records.set(key, record);
            added.push(record);
        }
        record.tracks.push(track.trackName || "Unknown track");
        record.match ??= isAnswer(track.discogsMatch) ? track.discogsMatch : null;
    }
    return added;
}

/** False when Discogs was not asked, so the record still needs a lookup. */
export function isAnswer(match) {
    return Boolean(match?.matchType) && !["UNAVAILABLE", "NOT_CONNECTED"].includes(match.matchType);
}

/** Group decides the filter; label and detail are shown on the record. */
export function describeRecord(record) {
    const match = record.match;
    switch (match?.matchType) {
        case undefined:
        case "UNAVAILABLE":
            return { group: "pending", label: "Checking…", detail: "" };
        case "NOT_CONNECTED":
            return { group: "pending", label: "Not checked", detail: "" };
        case "NO_VINYL":
            return { group: "none", label: "No vinyl listed", detail: "" };
        case "EXACT_MASTER":
        case "EXACT_RELEASE":
            return {
                group: "vinyl",
                label: "On vinyl",
                detail: match.source === "MANUAL_CURATION" ? "Picked by a curator" : pressingText(match),
            };
        case "LIKELY_MATCH":
            return { group: "check", label: "Check this one", detail: match.reason || "" };
        default:
            return { group: "none", label: "Not found on Discogs", detail: "" };
    }
}

function pressingText(match) {
    if (!match.pressings)
        return "";
    return match.pressings === 1 && !match.pressingsCapped
        ? "1 pressing"
        : `${match.pressings}${match.pressingsCapped ? "+" : ""} pressings`;
}

/** Vinyl offers on the Discogs marketplace, or null when no vinyl entry is known. */
export function marketplaceUrl(match) {
    if (!match?.vinylFormatConfirmed)
        return null;
    if (match.masterId)
        return `https://www.discogs.com/sell/list?master_id=${match.masterId}&format=Vinyl`;
    return match.releaseId ? `https://www.discogs.com/sell/release/${match.releaseId}` : null;
}

export function countGroups(records) {
    const counts = { all: 0, vinyl: 0, check: 0, none: 0, pending: 0 };
    for (const record of records) {
        counts.all += 1;
        counts[describeRecord(record).group] += 1;
    }
    return counts;
}

export function selectRecords(records, { filter = "all", hideOwned = false, sort = "playlist" } = {}) {
    const visible = [...records].filter((record) =>
        (filter === "all" || describeRecord(record).group === filter) && !(hideOwned && record.library === "owned"));
    const byPosition = (a, b) => a.position - b.position;
    if (sort === "tracks")
        return visible.sort((a, b) => b.tracks.length - a.tracks.length || byPosition(a, b));
    if (sort === "artist")
        return visible.sort((a, b) => a.artist.localeCompare(b.artist) || a.album.localeCompare(b.album));
    return visible.sort(byPosition);
}

export function recordsAsText(records) {
    return records
        .map((record) => {
            const year = record.releaseYear ? ` (${record.releaseYear})` : "";
            return [`${record.artist} – ${record.album}${year}`, safeDiscogsUrl(record.match?.url)].filter(Boolean).join("  ");
        })
        .join("\n");
}
