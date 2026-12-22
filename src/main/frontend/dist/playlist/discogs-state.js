/** Asks the server which records exist on vinyl. Discogs allows few requests per minute, so the queue can pause. */

import { isAnswer } from "./records.js";

/** The server asks Discogs for several albums at once, so larger batches need fewer requests. */
const BATCH_SIZE = 24;
const PAUSE_MS = 15_000;
const MAX_PAUSES_WITHOUT_RESULT = 8;

/**
 * @param {object} options
 * @param {(record: object) => void} options.onResult called after record.match changed
 * @param {(state: "running"|"paused"|"stopped"|"not-connected"|"done") => void} options.onState
 */
export function createLookupQueue({ onResult, onState, fetchImpl = (...args) => fetch(...args), pauseMs = PAUSE_MS }) {
    const waiting = new Set();
    let running = false;
    let wake = null;

    async function lookUp(batch) {
        const response = await fetchImpl("/api/discogs/batch", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            credentials: "include",
            body: JSON.stringify({
                tracks: batch.map(({ key, artist, album, releaseYear, albumType, barcode }) =>
                    ({ key, artist, album, releaseYear, albumType, barcode })),
            }),
        });
        if (!response.ok)
            throw new Error(`HTTP ${response.status}`);
        const results = (await response.json()).results ?? [];
        return new Map(results.map((result) => [result.key, result]));
    }

    async function run() {
        if (running)
            return;
        running = true;
        let pauses = 0;
        try {
            while (waiting.size) {
                onState("running");
                const batch = [...waiting].slice(0, BATCH_SIZE);
                let results = new Map();
                try {
                    results = await lookUp(batch);
                }
                catch (error) {
                    console.warn("Discogs lookup failed:", error);
                }
                let answered = 0;
                for (const record of batch) {
                    const match = results.get(record.key);
                    if (!match)
                        continue;
                    record.match = match;
                    if (isAnswer(match)) {
                        waiting.delete(record);
                        answered += 1;
                    }
                    onResult(record);
                }
                if ([...results.values()].some((match) => match.matchType === "NOT_CONNECTED")) {
                    onState("not-connected");
                    return;
                }
                if (answered) {
                    pauses = 0;
                }
                if (answered < batch.length) {
                    pauses += 1;
                    if (pauses > MAX_PAUSES_WITHOUT_RESULT) {
                        onState("stopped");
                        return;
                    }
                    onState("paused");
                    await new Promise((resolve) => {
                        wake = resolve;
                        setTimeout(resolve, pauseMs);
                    });
                    wake = null;
                }
            }
            onState("done");
        }
        finally {
            running = false;
        }
    }

    return {
        add(records) {
            for (const record of records) {
                if (!isAnswer(record.match))
                    waiting.add(record);
            }
            return run();
        },
        /** Continues after a pause, a stop, or a new Discogs login. */
        resume() {
            wake?.();
            return run();
        },
    };
}
