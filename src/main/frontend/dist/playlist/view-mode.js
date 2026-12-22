/** Remembers and applies the list or grid layout. The layout itself is CSS. */

const VIEW_MODE_KEY = "vm:playlistViewMode";

function readViewMode() {
    try {
        return localStorage.getItem(VIEW_MODE_KEY) === "grid" ? "grid" : "list";
    }
    catch (_a) {
        return "list";
    }
}

export function initViewToggle(container) {
    const buttons = [...document.querySelectorAll("#view-toggle [data-mode]")];
    const apply = (mode) => {
        container.dataset.viewMode = mode;
        for (const button of buttons)
            button.setAttribute("aria-pressed", String(button.dataset.mode === mode));
    };
    for (const button of buttons) {
        button.addEventListener("click", () => {
            apply(button.dataset.mode);
            try {
                localStorage.setItem(VIEW_MODE_KEY, button.dataset.mode);
            }
            catch (_a) {
                /* The layout still changes for this visit. */
            }
        });
    }
    apply(readViewMode());
}
