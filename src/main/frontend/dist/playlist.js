/** Playlist page: loads all tracks, groups them into records, and shows which records exist on vinyl. */

import { fetchWithTimeout, getPlaylistLoadErrorMessage, readApiError } from "./common/api-errors.js";
import { loadCustomVendors } from "./common/vendors.js";
import { addToWantlist, loadLibraryFlags, setupDiscogsPanel } from "./playlist/discogs-ui.js";
import { createLookupQueue } from "./playlist/discogs-state.js";
import { createRecordElement } from "./playlist/record-view.js";
import { addTracks, countGroups, FILTERS, recordsAsText, selectRecords } from "./playlist/records.js";
import { initViewToggle } from "./playlist/view-mode.js";
import { readCachedPlaylist, storePlaylistChunk } from "./storage.js";

const PAGE_SIZE = 50;
const LIBRARY_DELAY_MS = 400;
const FILTER_LABELS = { all: "All", vinyl: "On vinyl", check: "To check", none: "No vinyl found" };

const byId = (id) => document.getElementById(id);

const records = new Map();
const elements = new Map();
const view = { filter: "all", hideOwned: false, sort: "playlist" };
let playlist = null;
let loadingTracks = false;
let lookupState = "running";
let messageTimer = null;
let libraryTimer = null;
let discogs = null;
let queue = null;

function showMessage(message, tone = "neutral") {
    const node = byId("playlist-status");
    clearTimeout(messageTimer);
    node.textContent = message;
    node.className = `status-message ${tone}`;
    node.classList.toggle("hidden", !message);
    if (tone === "success")
        messageTimer = setTimeout(() => showMessage(""), 3000);
}

// ---------------------------------------------------------------------------
// Rendering
// ---------------------------------------------------------------------------

function renderHeader() {
    const title = document.createElement("h1");
    title.className = "playlist-title";
    if (playlist.playlistUrl) {
        const link = document.createElement("a");
        link.href = playlist.playlistUrl;
        link.target = "_blank";
        link.rel = "noopener noreferrer";
        link.textContent = playlist.playlistName;
        title.append(link);
    }
    else {
        title.textContent = playlist.playlistName;
    }
    const summary = document.createElement("p");
    summary.className = "playlist-subtitle";
    summary.id = "playlist-summary";
    const text = document.createElement("div");
    text.className = "header-info";
    text.append(title, summary);
    const parts = [text];
    if (playlist.playlistCoverUrl) {
        const cover = document.createElement("img");
        cover.src = playlist.playlistCoverUrl;
        cover.alt = "";
        parts.unshift(cover);
    }
    byId("playlist-header").replaceChildren(...parts);
    document.title = `${playlist.playlistName} – VinylMatch`;
}

function plural(count, word) {
    return `${count} ${word}${count === 1 ? "" : "s"}`;
}

function summaryText(counts) {
    const tracks = loadingTracks
        ? `${playlist.loadedTracks} of ${plural(playlist.totalTracks, "track")} loaded`
        : plural(playlist.totalTracks, "track");
    return `${plural(counts.all, "record")} from ${tracks}`;
}

/** One line that says what the page is doing, with an action when the user can help. */
function renderProgress(counts) {
    const node = byId("match-progress");
    const checked = counts.all - counts.pending;
    const texts = {
        "running": `Checking Discogs: ${checked} of ${counts.all}`,
        "paused": `Discogs allows about 60 requests per minute. ${checked} of ${counts.all} checked, the rest follows shortly.`,
        "stopped": `Discogs does not respond. ${checked} of ${counts.all} checked.`,
        "not-connected": "Connect Discogs to see which records exist on vinyl.",
    };
    const done = lookupState === "done" || (!counts.pending && !loadingTracks);
    node.classList.toggle("hidden", done || !counts.all);
    if (done)
        return;
    const text = document.createElement("p");
    text.textContent = texts[lookupState];
    const parts = [text];
    if (lookupState === "stopped" || lookupState === "not-connected") {
        const button = document.createElement("button");
        button.type = "button";
        button.className = "btn";
        button.textContent = lookupState === "stopped" ? "Try again" : "Connect Discogs";
        button.addEventListener("click", () => lookupState === "stopped" ? queue.resume() : discogs.openPanel());
        parts.push(button);
    }
    else {
        const bar = document.createElement("progress");
        bar.max = counts.all;
        bar.value = checked;
        bar.setAttribute("aria-label", "Records checked");
        parts.push(bar);
    }
    node.replaceChildren(...parts);
}

function renderFilters(counts) {
    for (const filter of FILTERS) {
        const button = document.querySelector(`#record-filters [data-filter="${filter}"]`);
        if (!button)
            continue;
        button.textContent = `${FILTER_LABELS[filter]} ${counts[filter]}`;
        button.setAttribute("aria-pressed", String(view.filter === filter));
    }
}

function emptyText() {
    if (!records.size)
        return "This playlist has no songs that VinylMatch can use.";
    return lookupState === "done" ? "No records in this view." : "No records in this view yet.";
}

function elementFor(record) {
    let node = elements.get(record.key);
    if (!node) {
        node = createRecordElement(record, {
            canAddToWantlist: discogs.isLoggedIn(),
            onAddToWantlist: saveToWantlist,
        });
        elements.set(record.key, node);
    }
    return node;
}

function renderCounts() {
    const counts = countGroups(records.values());
    const summary = byId("playlist-summary");
    if (summary)
        summary.textContent = summaryText(counts);
    renderFilters(counts);
    renderProgress(counts);
    byId("copy-list")?.toggleAttribute("disabled", counts.vinyl === 0);
}

function renderList() {
    if (!playlist)
        return;
    const visible = selectRecords(records.values(), view);
    const container = byId("playlist");
    if (visible.length) {
        const wanted = visible.map(elementFor);
        // Moving nodes that are already in place would drop the keyboard focus.
        if (wanted.length !== container.children.length || wanted.some((node, i) => container.children[i] !== node))
            container.replaceChildren(...wanted);
    }
    else if (!loadingTracks || records.size) {
        const empty = document.createElement("li");
        empty.className = "playlist-empty";
        empty.textContent = emptyText();
        container.replaceChildren(empty);
    }
    renderCounts();
}

/** Redraws changed records. A record the user is on keeps the focus on its first control. */
function redraw(changed) {
    for (const record of changed) {
        const old = elements.get(record.key);
        elements.delete(record.key);
        if (!old?.isConnected)
            continue;
        const hadFocus = old.contains(document.activeElement);
        const node = elementFor(record);
        old.replaceWith(node);
        if (hadFocus)
            node.querySelector("a, button")?.focus();
    }
    renderList();
}

// ---------------------------------------------------------------------------
// Discogs account
// ---------------------------------------------------------------------------

function scheduleLibraryFlags() {
    if (!discogs.isLoggedIn())
        return;
    clearTimeout(libraryTimer);
    libraryTimer = setTimeout(async () => {
        try {
            redraw(await loadLibraryFlags([...records.values()]));
        }
        catch (error) {
            showMessage(`Your Discogs collection could not be read: ${error.message}`, "error");
        }
    }, LIBRARY_DELAY_MS);
}

async function saveToWantlist(record) {
    try {
        await addToWantlist(record);
        record.library = "wanted";
        showMessage(`${record.album} is on your wantlist.`, "success");
    }
    catch (error) {
        showMessage(`Could not add ${record.album} to your wantlist: ${error.message}`, "error");
    }
    redraw([record]);
}

function onAccountChange(loggedIn) {
    byId("hide-owned-option")?.classList.toggle("hidden", !loggedIn);
    if (!loggedIn) {
        view.hideOwned = false;
        for (const record of records.values())
            record.library = null;
    }
    redraw([...records.values()]);
    if (loggedIn) {
        queue.resume();
        scheduleLibraryFlags();
    }
}

// ---------------------------------------------------------------------------
// Loading
// ---------------------------------------------------------------------------

async function requestPage(id, offset) {
    const query = new URLSearchParams({ id, offset: String(offset), limit: String(PAGE_SIZE) });
    const response = await fetchWithTimeout(`/api/playlist?${query}`, { cache: "no-cache" });
    if (!response.ok) {
        const apiError = await readApiError(response);
        const error = new Error(getPlaylistLoadErrorMessage(response, apiError, "The playlist could not be loaded. Please try again."));
        error.needsLogin = response.status === 401;
        throw error;
    }
    return response.json();
}

function showLoadError(id, error) {
    byId("record-toolbar")?.classList.add("hidden");
    const text = document.createElement("p");
    text.textContent = error.message;
    const actions = document.createElement("div");
    actions.className = "playlist-empty__actions";
    if (error.needsLogin) {
        const login = document.createElement("button");
        login.type = "button";
        login.className = "btn";
        login.textContent = "Log in with Spotify";
        login.addEventListener("click", () => byId("spotify-login-btn")?.click());
        actions.append(login);
        const retry = (event) => {
            if (!event.detail?.loggedIn)
                return;
            window.removeEventListener("vm:auth-state", retry);
            loadTracks(id);
        };
        window.addEventListener("vm:auth-state", retry);
    }
    else if (id) {
        const retry = document.createElement("button");
        retry.type = "button";
        retry.className = "btn";
        retry.textContent = "Try again";
        retry.addEventListener("click", () => loadTracks(id));
        actions.append(retry);
    }
    const home = document.createElement("a");
    home.className = "btn ghost";
    home.href = "/home.html";
    home.textContent = "Choose another playlist";
    actions.append(home);
    const item = document.createElement("li");
    item.className = "playlist-empty";
    item.append(text, actions);
    byId("playlist").replaceChildren(item);
}

function showPage(id, page) {
    const loadedTracks = (playlist?.loadedTracks ?? 0) + (page.tracks?.length ?? 0);
    const stored = storePlaylistChunk(id, page, playlist?.stored);
    const isFirst = !playlist;
    playlist = {
        playlistName: stored.playlistName,
        playlistUrl: stored.playlistUrl,
        playlistCoverUrl: stored.playlistCoverUrl,
        totalTracks: stored.totalTracks,
        loadedTracks,
        stored,
    };
    if (isFirst)
        renderHeader();
    const trackCounts = new Map([...records].map(([key, record]) => [key, record.tracks.length]));
    addTracks(records, page.tracks ?? []);
    // A later page can add songs to a record that is already on screen.
    redraw([...records.values()].filter((record) => trackCounts.has(record.key) && trackCounts.get(record.key) !== record.tracks.length));
    queue.add([...records.values()]);
    scheduleLibraryFlags();
}

async function loadTracks(id) {
    records.clear();
    elements.clear();
    playlist = null;
    loadingTracks = true;
    byId("record-toolbar")?.classList.remove("hidden");
    const loading = document.createElement("li");
    loading.className = "playlist-empty";
    loading.textContent = "Loading playlist…";
    byId("playlist").replaceChildren(loading);
    let offset = 0;
    try {
        while (loadingTracks) {
            const page = await requestPage(id, offset);
            const next = page.nextOffset ?? offset + (page.tracks?.length ?? 0);
            loadingTracks = Boolean(page.hasMore) && next > offset;
            offset = next;
            showPage(id, page);
        }
    }
    catch (error) {
        console.warn("Playlist load failed:", error);
        loadingTracks = false;
        if (playlist) {
            showMessage(`Only ${playlist.loadedTracks} of ${playlist.totalTracks} tracks were loaded. ${error.message}`, "error");
            renderList();
        }
        else {
            showLoadError(id, error);
        }
    }
}

// ---------------------------------------------------------------------------
// Page setup
// ---------------------------------------------------------------------------

async function copyVinylList() {
    const selected = selectRecords(records.values(), { ...view, filter: "vinyl" });
    try {
        await navigator.clipboard.writeText(recordsAsText(selected));
        showMessage(`${plural(selected.length, "record")} copied.`, "success");
    }
    catch (_a) {
        showMessage("Your browser did not allow copying.", "error");
    }
}

function setupToolbar() {
    byId("record-filters")?.addEventListener("click", (event) => {
        const filter = event.target.closest("[data-filter]")?.dataset.filter;
        if (!filter)
            return;
        view.filter = filter;
        renderList();
    });
    byId("record-sort")?.addEventListener("change", (event) => {
        view.sort = event.target.value;
        renderList();
    });
    byId("hide-owned")?.addEventListener("change", (event) => {
        view.hideOwned = event.target.checked;
        renderList();
    });
    byId("copy-list")?.addEventListener("click", copyVinylList);
}

export async function loadPlaylist(requestedId) {
    queue = createLookupQueue({
        onResult: (record) => {
            // Results for a playlist that was replaced in the meantime are dropped.
            if (records.get(record.key) !== record)
                return;
            redraw([record]);
            scheduleLibraryFlags();
        },
        onState: (state) => {
            lookupState = state;
            renderCounts();
        },
    });
    discogs = setupDiscogsPanel({ onAccountChange, onMessage: showMessage });
    initViewToggle(byId("playlist"));
    setupToolbar();
    const id = requestedId || readCachedPlaylist()?.id;
    if (!id) {
        showLoadError(null, new Error("No playlist is open yet."));
        return;
    }
    await Promise.all([loadCustomVendors(), discogs.ready]);
    await loadTracks(id);
}
