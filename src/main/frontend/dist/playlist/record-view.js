/** Renders one record. The sleeve shows a disc as soon as a vinyl pressing is known. */

import { buildVendorUrl, getVendors } from "../common/vendors.js";
import { describeRecord, isAnswer, marketplaceUrl, safeDiscogsUrl } from "./records.js";

const SHOWN_TRACKS = 2;

function element(tag, className, text) {
    const node = document.createElement(tag);
    if (className)
        node.className = className;
    if (text)
        node.textContent = text;
    return node;
}

function externalLink(className, text, href, label) {
    const link = element("a", className, text);
    link.href = href;
    link.target = "_blank";
    link.rel = "noopener noreferrer";
    if (label)
        link.setAttribute("aria-label", label);
    return link;
}

function sleeve(record) {
    const node = element("div", "record__sleeve");
    if (record.coverUrl) {
        const image = element("img");
        image.src = record.coverUrl;
        image.alt = "";
        image.loading = "lazy";
        image.decoding = "async";
        node.append(image);
    }
    return node;
}

function trackLine(record) {
    const names = [...new Set(record.tracks)];
    const line = element("p", "record__tracks", names.slice(0, SHOWN_TRACKS).join(", "));
    if (names.length > SHOWN_TRACKS) {
        line.append(` and ${names.length - SHOWN_TRACKS} more`);
        line.title = names.join("\n");
    }
    return line;
}

function info(record) {
    const node = element("div", "record__info");
    const title = element("h3", "record__title");
    title.append(record.albumUrl
        ? externalLink("", record.album, record.albumUrl, `${record.album}, open on Spotify`)
        : record.album);
    node.append(title, element("p", "record__artist", [record.artist, record.releaseYear].filter(Boolean).join(" · ")), trackLine(record));
    return node;
}

function status(record) {
    const { label, detail } = describeRecord(record);
    const node = element("div", "record__status");
    node.append(element("span", "record__label", label));
    if (detail)
        node.append(element("span", "record__detail", detail));
    if (record.library)
        node.append(element("span", "record__library", record.library === "owned" ? "In your collection" : "On your wantlist"));
    return node;
}

function viewLabel(match) {
    if (match.matchType === "SEARCH_ONLY")
        return "Search Discogs";
    return match.vinylFormatConfirmed && match.masterId ? "View pressings" : "View on Discogs";
}

function actions(record, { canAddToWantlist, onAddToWantlist }) {
    const node = element("div", "record__actions");
    const name = `${record.album} by ${record.artist}`;
    const offers = marketplaceUrl(record.match);
    const discogs = safeDiscogsUrl(record.match?.url);
    // An unclear match is opened first and bought second.
    const isUnclear = describeRecord(record).group === "check";
    const view = discogs && externalLink(isUnclear ? "action action--main" : "action", viewLabel(record.match), discogs, `${name}: ${viewLabel(record.match)}`);
    const buy = offers && externalLink(isUnclear ? "action" : "action action--main", "Buy on Discogs", offers, `Buy ${name} on Discogs`);
    node.append(...(isUnclear ? [view, buy] : [buy, view]).filter(Boolean));
    // A shop search is pointless when Discogs lists the album without vinyl.
    if (isAnswer(record.match) && record.match.matchType !== "NO_VINYL") {
        for (const vendor of getVendors()) {
            const url = buildVendorUrl(vendor, record);
            if (url)
                node.append(externalLink("action", vendor.name, url, `Search ${vendor.name} for ${name}`));
        }
    }
    if (canAddToWantlist && record.match?.vinylFormatConfirmed && !record.library) {
        const button = element("button", "action", "Add to wantlist");
        button.type = "button";
        button.setAttribute("aria-label", `Add ${name} to your Discogs wantlist`);
        button.addEventListener("click", async () => {
            button.disabled = true;
            button.textContent = "Adding…";
            await onAddToWantlist(record);
        });
        node.append(button);
    }
    return node;
}

/** Builds the list item for a record. Call again to show a changed record. */
export function createRecordElement(record, options) {
    const node = element("li", "record");
    node.dataset.key = record.key;
    node.dataset.group = describeRecord(record).group;
    node.append(sleeve(record), info(record), status(record), actions(record, options));
    return node;
}
