/** Start page: opens a pasted playlist, a recent one, or one of the user's own. */

import { readApiError } from "./common/api-errors.js";
import { injectHeader } from "./common/header.js";
import { getPlaylistIdFromUrl } from "./common/playlist-utils.js";
import { readRecents } from "./storage.js";

const OWN_PAGE_SIZE = 50;
const byId = (id) => document.getElementById(id);

let ownPlaylists = [];
let loadRun = 0;

function playlistItem({ id, name, coverUrl, trackCount }) {
    const item = document.createElement("li");
    const link = document.createElement("a");
    link.className = "shelf__item";
    link.href = `/playlist.html?id=${encodeURIComponent(id)}`;
    const cover = document.createElement(coverUrl ? "img" : "span");
    if (coverUrl) {
        cover.src = coverUrl;
        cover.alt = "";
        cover.loading = "lazy";
    }
    else {
        cover.className = "shelf__blank";
    }
    const text = document.createElement("span");
    const title = document.createElement("span");
    title.className = "shelf__name";
    title.textContent = name || "Untitled playlist";
    text.append(title);
    if (trackCount > 0) {
        const meta = document.createElement("span");
        meta.className = "shelf__meta";
        meta.textContent = `${trackCount} ${trackCount === 1 ? "track" : "tracks"}`;
        text.append(meta);
    }
    link.append(cover, text);
    item.append(link);
    return item;
}

function renderRecents() {
    const recents = readRecents().filter((item) => item?.id);
    byId("recent-section").classList.toggle("hidden", !recents.length);
    byId("recent-list").replaceChildren(...recents.map(playlistItem));
}

function renderOwn(note = "") {
    const query = byId("own-search").value.trim().toLowerCase();
    const visible = ownPlaylists.filter((item) => (item.name || "").toLowerCase().includes(query));
    byId("own-list").replaceChildren(...visible.map(playlistItem));
    byId("own-note").textContent = note || (visible.length ? "" : query ? "No playlist with this name." : "Your Spotify account has no playlists.");
}

/** Loads all pages. A login change starts a new run, and the old one stops. */
async function loadOwn(loggedIn) {
    const run = ++loadRun;
    ownPlaylists = [];
    byId("own-section").classList.toggle("hidden", !loggedIn);
    if (!loggedIn)
        return;
    renderOwn("Loading your playlists…");
    try {
        for (let offset = 0, total = 1; offset < total; offset += OWN_PAGE_SIZE) {
            const response = await fetch(`/api/user/playlists?offset=${offset}&limit=${OWN_PAGE_SIZE}`, { cache: "no-cache" });
            if (!response.ok)
                throw new Error((await readApiError(response))?.message || `HTTP ${response.status}`);
            const page = await response.json();
            if (run !== loadRun)
                return;
            total = page.total ?? 0;
            ownPlaylists.push(...(page.items ?? []).filter((item) => item?.id));
            renderOwn(offset + OWN_PAGE_SIZE < total ? "Loading your playlists…" : "");
        }
    }
    catch (error) {
        if (run === loadRun)
            renderOwn(`Not all of your playlists could be loaded: ${error.message}`);
    }
}

function showStatus(message) {
    byId("home-status").textContent = message;
    byId("home-status").classList.toggle("error", Boolean(message));
    byId("playlist-url").setAttribute("aria-invalid", String(Boolean(message)));
}

byId("playlist-form").addEventListener("submit", (event) => {
    event.preventDefault();
    const input = byId("playlist-url");
    const id = getPlaylistIdFromUrl(input.value);
    if (id) {
        location.href = `/playlist.html?id=${encodeURIComponent(id)}`;
        return;
    }
    showStatus(input.value.trim()
        ? "This is not a Spotify playlist link. In Spotify, open a playlist and choose Share, then Copy link."
        : "Paste a playlist link first.");
    input.focus();
});
byId("playlist-url").addEventListener("input", () => showStatus(""));
byId("own-search").addEventListener("input", () => renderOwn());
window.addEventListener("vm:auth-state", (event) => loadOwn(Boolean(event.detail?.loggedIn)));
// The browser can show this page from memory after Back; the list may be longer by then.
window.addEventListener("pageshow", renderRecents);
injectHeader();
