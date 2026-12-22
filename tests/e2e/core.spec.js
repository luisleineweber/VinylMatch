import { expect, test } from "@playwright/test";

function failOnConsoleErrors(page) {
  const errors = [];
  page.on("console", (message) => {
    if (message.type() === "error") errors.push(message.text());
  });
  return () => expect(errors, "browser console errors").toEqual([]);
}

test("logged-out home renders with hardened CSP", async ({ page }) => {
  const assertNoConsoleErrors = failOnConsoleErrors(page);
  await page.route("**/api/auth/status", (route) => route.fulfill({ json: { loggedIn: false } }));
  await page.route("**/api/config/vendors", (route) => route.fulfill({ json: { vendors: [] } }));

  const response = await page.goto("/");
  expect(response?.headers()["content-security-policy"]).not.toContain("unsafe-inline");
  await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
  await expect(page.getByRole("link", { name: /spotify/i })).toBeVisible();
  assertNoConsoleErrors();
});

const PLAYLIST_ID = "37i9dQZF1DXcBWIGoYBM5M";
const tracks = [
  { trackName: "First Song", artist: "Vinyl Artist", album: "Pressed Album", releaseYear: 2024, coverUrl: null },
  { trackName: "Second Song", artist: "Vinyl Artist", album: "Pressed Album", releaseYear: 2024, coverUrl: null },
  { trackName: "Third Song", artist: "Digital Artist", album: "Streaming Only", releaseYear: 2023, coverUrl: null },
];

async function mockPlaylist(page) {
  await page.route("**/api/auth/status", (route) => route.fulfill({ json: { loggedIn: false } }));
  await page.route("**/api/discogs/status", (route) => route.fulfill({ json: { loggedIn: false, oauthConfigured: true } }));
  await page.route("**/api/config/vendors", (route) => route.fulfill({ json: { vendors: [] } }));
  await page.route("**/api/playlist?**", (route) => route.fulfill({ json: {
    playlistName: "Fixture Playlist", playlistCoverUrl: null, playlistUrl: "https://open.spotify.com/playlist/fixture",
    totalTracks: 3, offset: 0, nextOffset: 3, hasMore: false, tracks,
  } }));
  await page.route("**/api/discogs/batch", (route) => route.fulfill({ json: {
    results: route.request().postDataJSON().tracks.map(({ key, album }) => album === "Pressed Album"
      ? { key, url: "https://www.discogs.com/master/123", matchType: "EXACT_MASTER", masterId: 123, pressings: 4, vinylFormatConfirmed: true }
      : { key, url: "https://www.discogs.com/master/456", matchType: "NO_VINYL", masterId: 456, vinylFormatConfirmed: false }),
  } }));
}

test("a pasted link leads to records with their vinyl status", async ({ page }) => {
  const assertNoConsoleErrors = failOnConsoleErrors(page);
  await mockPlaylist(page);

  await page.goto("/");
  const field = page.getByLabel("Spotify playlist link");
  await field.fill("https://example.com/not-a-playlist");
  await page.getByRole("button", { name: "Find records" }).click();
  await expect(page.getByText("This is not a Spotify playlist link.")).toBeVisible();
  await expect(field).toBeFocused();

  await field.fill(`https://open.spotify.com/intl-de/playlist/${PLAYLIST_ID}?si=abc`);
  await field.press("Enter");
  await expect(page).toHaveURL(new RegExp(`playlist\\.html\\?id=${PLAYLIST_ID}`));
  await expect(page.getByRole("heading", { level: 1, name: "Fixture Playlist" })).toBeVisible();

  const records = page.locator(".record");
  await expect(records).toHaveCount(2);
  await expect(records.first()).toContainText("First Song, Second Song");
  await expect(records.first()).toContainText("4 pressings");
  await expect(page.getByRole("link", { name: "Buy Pressed Album by Vinyl Artist on Discogs" }))
    .toHaveAttribute("href", /master_id=123&format=Vinyl/);

  await page.getByRole("button", { name: "No vinyl found 1" }).click();
  await expect(records).toHaveCount(1);
  await expect(records.first()).toContainText("No vinyl listed");
  await expect(records.first().getByRole("link", { name: /^Buy/ })).toHaveCount(0);

  await page.goto("/");
  await expect(page.getByRole("link", { name: /Fixture Playlist/ })).toBeVisible();
  assertNoConsoleErrors();
});

test("the Discogs panel opens, closes with Escape and returns the focus", async ({ page }) => {
  await mockPlaylist(page);
  await page.goto(`/playlist.html?id=${PLAYLIST_ID}`);
  const toggle = page.getByRole("button", { name: "Discogs account" });
  await toggle.click();
  await expect(page.getByRole("button", { name: "Connect with Discogs" })).toBeVisible();
  await expect(page.getByRole("button", { name: "Close" })).toBeFocused();
  await page.keyboard.press("Escape");
  await expect(page.getByRole("button", { name: "Connect with Discogs" })).toBeHidden();
  await expect(toggle).toBeFocused();
});

test("a private playlist offers the Spotify login", async ({ page }) => {
  await mockPlaylist(page);
  await page.route("**/api/playlist?**", (route) => route.fulfill({ status: 401, json: { error: { code: "unauthorized", message: "x" } } }));
  await page.goto(`/playlist.html?id=${PLAYLIST_ID}`);
  await expect(page.getByText("This playlist is private.")).toBeVisible();
  await expect(page.locator("#playlist").getByRole("button", { name: "Log in with Spotify" })).toBeVisible();
});

test("pages do not scroll sideways", async ({ page }) => {
  await mockPlaylist(page);
  for (const path of ["/home.html", `/playlist.html?id=${PLAYLIST_ID}`, "/about.html"]) {
    await page.goto(path);
    await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth - innerWidth), path).toBeLessThanOrEqual(0);
  }
});
