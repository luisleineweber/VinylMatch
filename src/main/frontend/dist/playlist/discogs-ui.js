/** Discogs account: login, wantlist preview, and owned/wanted flags. The server owns all library data. */

import { readApiError } from "../common/api-errors.js";
import { safeDiscogsUrl } from "./records.js";

const TOKEN_KEY = "vinylmatch_discogs_token";
const OLD_LIBRARY_CACHE_KEY = "vinylmatch_discogs_library_cache_v1";
const TOKEN_HELP_URL = "https://www.discogs.com/settings/developers";
const WANTLIST_PAGE_SIZE = 12;
const LIBRARY_BATCH_SIZE = 100;

const byId = (id) => document.getElementById(id);

async function request(path, options = {}) {
    const response = await fetch(path, { cache: "no-cache", credentials: "include", ...options });
    if (!response.ok) {
        const error = new Error((await readApiError(response))?.message || `HTTP ${response.status}`);
        error.status = response.status;
        throw error;
    }
    return response.status === 204 ? null : response.json();
}

function postJson(path, body) {
    return request(path, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) });
}

const storedToken = {
    read: () => { try { return localStorage.getItem(TOKEN_KEY)?.trim() || null; } catch (_a) { return null; } },
    write: (token) => { try { localStorage.setItem(TOKEN_KEY, token); } catch (_a) { /* Login still works for this session. */ } },
    clear: () => { try { localStorage.removeItem(TOKEN_KEY); localStorage.removeItem(OLD_LIBRARY_CACHE_KEY); } catch (_a) { /* Nothing stored. */ } },
};

/** Sets record.library to "owned", "wanted" or null. Returns the records that changed. */
export async function loadLibraryFlags(records) {
    const byUrl = Map.groupBy(records.filter((record) => record.match?.masterId || record.match?.releaseId || record.match?.source === "MANUAL_CURATION"),
        (record) => safeDiscogsUrl(record.match.url));
    byUrl.delete(null);
    const urls = [...byUrl.keys()];
    const changed = [];
    for (let start = 0; start < urls.length; start += LIBRARY_BATCH_SIZE) {
        const { results = [] } = await postJson("/api/discogs/library-status", { urls: urls.slice(start, start + LIBRARY_BATCH_SIZE) });
        for (const item of results) {
            const library = item.inCollection ? "owned" : item.inWishlist ? "wanted" : null;
            for (const record of byUrl.get(safeDiscogsUrl(item.url)) ?? []) {
                if (record.library !== library) {
                    record.library = library;
                    changed.push(record);
                }
            }
        }
    }
    return changed;
}

export function addToWantlist(record) {
    return postJson("/api/discogs/wishlist/add", { url: record.match.url, releaseId: record.match.releaseId ?? null });
}

/** Opens and closes the side panel and keeps the keyboard focus inside it. */
function setupDrawer() {
    const page = document.querySelector(".playlist-page");
    const panel = byId("discogs-sidebar");
    const toggle = byId("discogs-toggle");
    const backdrop = byId("discogs-backdrop");
    let returnFocus = null;
    const setOpen = (open) => {
        page.classList.toggle("sidebar-open", open);
        document.body.classList.toggle("drawer-open", open);
        toggle.setAttribute("aria-expanded", String(open));
        backdrop.classList.toggle("hidden", !open);
        panel.inert = !open;
        if (open) {
            returnFocus = document.activeElement;
            [...panel.querySelectorAll("button:not([disabled]), input, a[href]")].find((node) => node.offsetParent)?.focus();
        }
        else {
            returnFocus?.focus();
            returnFocus = null;
        }
    };
    const isOpen = () => page.classList.contains("sidebar-open");
    toggle.addEventListener("click", () => setOpen(!isOpen()));
    backdrop.addEventListener("click", () => setOpen(false));
    byId("discogs-close")?.addEventListener("click", () => setOpen(false));
    window.addEventListener("keydown", (event) => {
        if (!isOpen())
            return;
        if (event.key === "Escape")
            setOpen(false);
        if (event.key !== "Tab")
            return;
        const nodes = [...panel.querySelectorAll("button:not([disabled]), input, a[href]")].filter((node) => node.offsetParent);
        const edge = event.shiftKey ? nodes[0] : nodes.at(-1);
        if (document.activeElement === edge) {
            event.preventDefault();
            (event.shiftKey ? nodes.at(-1) : nodes[0]).focus();
        }
    });
    panel.inert = true;
    return { open: () => setOpen(true) };
}

function wantlistCard(item) {
    const card = document.createElement("article");
    card.className = "discogs-wishlist__item";
    const thumb = safeDiscogsUrl(item.thumb);
    if (thumb) {
        const image = document.createElement("img");
        image.src = thumb;
        image.alt = "";
        image.loading = "lazy";
        card.append(image);
    }
    const title = document.createElement("h5");
    const url = safeDiscogsUrl(item.url);
    if (url) {
        const link = document.createElement("a");
        link.href = url;
        link.target = "_blank";
        link.rel = "noopener noreferrer";
        link.textContent = item.title || "Release";
        title.append(link);
    }
    else {
        title.textContent = item.title || "Release";
    }
    const meta = document.createElement("p");
    meta.className = "discogs-wishlist__meta";
    meta.textContent = [item.artist, item.year || null].filter(Boolean).join(" · ");
    card.append(title, meta);
    return card;
}

/**
 * @param {object} options
 * @param {(loggedIn: boolean) => void} options.onAccountChange called after each login or logout
 * @param {(message: string, tone?: string) => void} options.onMessage
 */
export function setupDiscogsPanel({ onAccountChange, onMessage }) {
    const drawer = setupDrawer();
    let account = { loggedIn: false };
    let page = 1;
    let loginPoll = null;

    async function showWantlist() {
        const grid = byId("discogs-wishlist-grid");
        const empty = byId("discogs-wishlist-empty");
        const count = byId("discogs-wishlist-count");
        const previous = byId("discogs-wishlist-prev");
        const next = byId("discogs-wishlist-next");
        empty.textContent = "Loading…";
        empty.classList.remove("hidden");
        try {
            const data = await request(`/api/discogs/wishlist?page=${page}&limit=${WANTLIST_PAGE_SIZE}`);
            grid.replaceChildren(...data.items.map(wantlistCard));
            count.textContent = data.total ? `${data.total} records` : "";
            empty.textContent = "Your wantlist is empty.";
            empty.classList.toggle("hidden", data.items.length > 0);
            if (previous && next) {
                previous.disabled = page <= 1;
                next.disabled = !data.hasMore;
            }
        }
        catch (error) {
            grid.replaceChildren();
            empty.textContent = `Your wantlist could not be loaded: ${error.message}`;
        }
    }

    async function refreshAccount() {
        const wasLoggedIn = account.loggedIn;
        try {
            account = await request("/api/discogs/status");
        }
        catch (error) {
            console.warn("Discogs status could not be read:", error);
            return account.loggedIn;
        }
        byId("discogs-login").classList.toggle("hidden", account.loggedIn);
        byId("discogs-dashboard").classList.toggle("hidden", !account.loggedIn);
        byId("discogs-status").textContent = account.loggedIn ? "Connected" : "Not connected";
        byId("discogs-user").textContent = account.name || account.username || "";
        // OAuth is the simple path. Without server keys only the token path can work, so the button is not offered.
        byId("discogs-oauth-connect").classList.toggle("hidden", !account.oauthConfigured);
        if (account.loggedIn !== wasLoggedIn) {
            page = 1;
            onAccountChange(account.loggedIn);
            if (account.loggedIn)
                await showWantlist();
        }
        return account.loggedIn;
    }

    async function loginWithToken(token) {
        await postJson("/api/discogs/login", { token });
        storedToken.write(token);
        await refreshAccount();
    }

    async function submitToken() {
        const input = byId("discogs-token");
        const token = input.value.trim();
        if (!token) {
            onMessage("Paste a Discogs token first.", "error");
            input.focus();
            return;
        }
        try {
            await loginWithToken(token);
            input.value = "";
            onMessage("Discogs connected.", "success");
        }
        catch (error) {
            onMessage(`Discogs login failed: ${error.message}`, "error");
        }
    }

    async function startOAuth() {
        // The window must open during the click, before the request, or the browser blocks it.
        const popup = window.open("about:blank", "vinylmatch-discogs-oauth", "popup,width=640,height=780");
        if (!popup) {
            onMessage("Your browser blocked the Discogs window. Allow popups for this site and try again.", "error");
            return;
        }
        try {
            popup.location.href = (await request("/api/discogs/oauth/start", { method: "POST" })).authorizeUrl;
        }
        catch (error) {
            popup.close();
            onMessage(`Discogs login could not start: ${error.message}`, "error");
            return;
        }
        clearInterval(loginPoll);
        const startedAt = Date.now();
        loginPoll = setInterval(async () => {
            if (await refreshAccount() || Date.now() - startedAt > 90_000)
                clearInterval(loginPoll);
        }, 1500);
    }

    async function disconnect() {
        try {
            await request("/api/discogs/logout", { method: "POST" });
        }
        catch (error) {
            onMessage(`Discogs logout failed: ${error.message}`, "error");
            return;
        }
        storedToken.clear();
        await refreshAccount();
        onMessage("Discogs disconnected.", "success");
    }

    byId("discogs-popup")?.addEventListener("click", () => window.open(TOKEN_HELP_URL, "_blank", "noopener"));
    byId("discogs-oauth-connect").addEventListener("click", startOAuth);
    byId("discogs-connect").addEventListener("click", submitToken);
    byId("discogs-token").addEventListener("keydown", (event) => {
        if (event.key === "Enter")
            submitToken();
    });
    byId("discogs-refresh").addEventListener("click", showWantlist);
    byId("discogs-disconnect").addEventListener("click", disconnect);
    byId("discogs-wishlist-prev")?.addEventListener("click", () => { page -= 1; showWantlist(); });
    byId("discogs-wishlist-next")?.addEventListener("click", () => { page += 1; showWantlist(); });
    window.addEventListener("message", (event) => {
        if (event.origin !== window.location.origin || event.data?.type !== "discogs-auth-callback")
            return;
        if (event.data.success)
            refreshAccount();
        else
            onMessage(event.data.message || "Discogs login failed.", "error");
    });

    const ready = refreshAccount().then(async (loggedIn) => {
        const token = storedToken.read();
        if (loggedIn || !token)
            return;
        try {
            await loginWithToken(token);
        }
        catch (error) {
            if (error.status === 401)
                storedToken.clear();
            onMessage(`Your saved Discogs login did not work: ${error.message}`, "error");
        }
    });

    return { ready, openPanel: drawer.open, isLoggedIn: () => account.loggedIn };
}
