import test from "node:test";
import assert from "node:assert/strict";
import { addTracks, countGroups, describeRecord, marketplaceUrl, recordsAsText, selectRecords } from "../../main/frontend/dist/playlist/records.js";
import { createLookupQueue } from "../../main/frontend/dist/playlist/discogs-state.js";
import { getPlaylistIdFromUrl, normalizeForSearch, recordArtist } from "../../main/frontend/dist/common/playlist-utils.js";

const VINYL = { matchType: "EXACT_MASTER", masterId: 7, pressings: 3, vinylFormatConfirmed: true, url: "https://www.discogs.com/master/7" };

function build(tracks) {
    const records = new Map();
    addTracks(records, tracks);
    return [...records.values()];
}

test("songs from editions of one album share a record, singles do not", () => {
    const records = build([
        { trackName: "Dreams", artist: "Fleetwood Mac", album: "Rumours (Super Deluxe Edition)" },
        { trackName: "The Chain", artist: "Fleetwood Mac", album: "Rumours" },
        { trackName: "Rumours", artist: "Fleetwood Mac", album: "Rumours", albumType: "single" },
    ]);
    assert.deepEqual(records.map((record) => record.tracks), [["Dreams", "The Chain"], ["Rumours"]]);
});

test("a record is filed under the album artist", () => {
    assert.equal(recordArtist({ artist: "Guest, Tyler, The Creator", albumArtist: "Tyler, The Creator" }), "Tyler, The Creator");
    assert.equal(recordArtist({ artist: "Simon & Garfunkel" }), "Simon & Garfunkel");
});

test("title words in brackets stay, edition notes go", () => {
    assert.equal(normalizeForSearch("1989 (Taylor's Version)"), "1989 (Taylor's Version)");
    assert.equal(normalizeForSearch("Abbey Road (Remastered 2009)"), "Abbey Road");
});

test("each match type has a group, and only confirmed vinyl gets a buy link", () => {
    const group = (match) => describeRecord({ match }).group;
    assert.equal(group(VINYL), "vinyl");
    assert.equal(group({ matchType: "LIKELY_MATCH" }), "check");
    assert.equal(group({ matchType: "NO_VINYL" }), "none");
    assert.equal(group({ matchType: "UNAVAILABLE" }), "pending");
    assert.equal(group(null), "pending");
    assert.match(marketplaceUrl(VINYL), /master_id=7&format=Vinyl/);
    assert.equal(marketplaceUrl({ matchType: "NO_VINYL", masterId: 7 }), null);
});

test("filter, sort and owned records", () => {
    const records = build([
        { trackName: "a", artist: "B", album: "One", discogsMatch: VINYL },
        { trackName: "b", artist: "A", album: "Two", discogsMatch: VINYL },
        { trackName: "c", artist: "A", album: "Two" },
        { trackName: "d", artist: "C", album: "Three" },
    ]);
    const names = (options) => selectRecords(records, options).map((record) => record.album);
    assert.deepEqual(names(), ["One", "Two", "Three"]);
    assert.deepEqual(names({ sort: "tracks" }), ["Two", "One", "Three"]);
    assert.deepEqual(names({ sort: "artist" }), ["Two", "One", "Three"]);
    records[0].library = "owned";
    assert.deepEqual(names({ filter: "vinyl", hideOwned: true }), ["Two"]);
    assert.deepEqual(countGroups(records), { all: 3, vinyl: 2, check: 0, none: 0, pending: 1 });
    assert.equal(recordsAsText([records[1]]), "A – Two  https://www.discogs.com/master/7");
});

test("playlist links", () => {
    const id = "37i9dQZF1DXcBWIGoYBM5M";
    for (const link of [id, `spotify:playlist:${id}`, `https://open.spotify.com/playlist/${id}?si=x`, `open.spotify.com/intl-de/playlist/${id}`])
        assert.equal(getPlaylistIdFromUrl(link), id, link);
    for (const link of ["", "https://open.spotify.com/album/" + id, `https://evil.example/playlist/${id}`, `https://notspotify.com/playlist/${id}`])
        assert.equal(getPlaylistIdFromUrl(link), null, link);
});

function queueWith(answers, options = {}) {
    const states = [];
    const requests = [];
    const queue = createLookupQueue({
        onResult() {},
        onState: (state) => states.push(state),
        pauseMs: 0,
        fetchImpl: async (_url, init) => {
            const { tracks } = JSON.parse(init.body);
            requests.push(tracks.map((track) => track.key));
            const matchType = answers.length > 1 ? answers.shift() : answers[0];
            if (matchType === "ERROR")
                return new Response("", { status: 503 });
            return Response.json({ results: tracks.map((track) => ({ key: track.key, matchType })) });
        },
        ...options,
    });
    return { queue, states, requests };
}

const thirtyRecords = () => Array.from({ length: 30 }, (_, i) => ({ key: String(i), match: null }));

test("the queue asks in batches and ends with done", async () => {
    const { queue, states, requests } = queueWith(["EXACT_MASTER"]);
    await queue.add(thirtyRecords());
    assert.deepEqual(requests.map((keys) => keys.length), [24, 6]);
    assert.equal(states.at(-1), "done");
});

test("the queue pauses on a limit and asks the same records again", async (t) => {
    t.mock.method(console, "warn", () => {});
    const { queue, states, requests } = queueWith(["UNAVAILABLE", "ERROR", "NO_VINYL"]);
    await queue.add(thirtyRecords().slice(0, 2));
    assert.equal(requests.length, 3);
    assert.equal(states.filter((state) => state === "paused").length, 2);
    assert.equal(states.at(-1), "done");
});

test("the queue stops when Discogs stays silent, and continues on request", async () => {
    const answers = ["UNAVAILABLE"];
    const { queue, states } = queueWith(answers);
    await queue.add(thirtyRecords());
    assert.equal(states.at(-1), "stopped");
    answers[0] = "EXACT_MASTER";
    await queue.resume();
    assert.equal(states.at(-1), "done");
});

test("without a Discogs connection the queue asks once and waits for a login", async () => {
    const { queue, states, requests } = queueWith(["NOT_CONNECTED"]);
    await queue.add(thirtyRecords());
    assert.equal(requests.length, 1);
    assert.equal(states.at(-1), "not-connected");
});
