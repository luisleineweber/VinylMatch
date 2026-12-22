# VinylMatch

[![CI](https://github.com/luisleineweber/VinylMatch/actions/workflows/ci.yml/badge.svg)](https://github.com/luisleineweber/VinylMatch/actions/workflows/ci.yml)
[![Deploy](https://github.com/luisleineweber/VinylMatch/actions/workflows/deploy.yml/badge.svg)](https://github.com/luisleineweber/VinylMatch/actions/workflows/deploy.yml)
[![Coverage](https://img.shields.io/badge/coverage-gated%20at%2050%25-green.svg)](./pom.xml)
[![Java 21](https://img.shields.io/badge/Java-21-blue.svg)](https://openjdk.org/projects/jdk/21/)
[![Runtime](https://img.shields.io/badge/runtime-java--jar-success.svg)](./pom.xml)

VinylMatch is a web app that shows which albums in a Spotify playlist are available on vinyl. It groups the songs into records, checks each record on Discogs, and links to shops.

It's built for collectors, DJs, archivists, and anyone who wants to connect a digital playlist to physical releases without manually searching every record.

[Open VinylMatch](https://vinylmatch.onrender.com/)

## Features

- Spotify OAuth login (hosted multi-user, session-cookie based)
- Playlist import + track metadata extraction
- One entry per album, with filters for records on vinyl, unclear matches, and records without vinyl
- Discogs matching with caching and rate-limit handling
- Copy the list of vinyl records as text
- Optional Discogs user token/OAuth login (wishlist + library status)
- Custom vendor links via `config/vendors.json`
- Quicksearch popup for artists, albums and songs, with album details and artist releases
- Built-in rate limiting and structured JSON error responses

## How It Works

1. Paste a Spotify playlist link. Private playlists need a Spotify login.
2. VinylMatch loads all tracks and groups them by album.
3. Each album is checked on Discogs. The page fills in while the checks run.
4. Filter the records, open the Discogs offers or a shop search, or add a record to your wantlist.

### Official Spotify playlists

Spotify blocks most of its own editorial playlists for apps like this one. VinylMatch then shows Spotify's
restriction as an error. Playlists created by users work.

### Quicksearch

Open Quicksearch from the header. Enter at least two characters and choose All, Artists, Albums or Songs.
The popup shows up to 20 results. The list shows 5½ rows on desktop and scrolls inside the popup.
Small windows show fewer rows so the search field and close button remain in view.

Select an album to see its track list, Discogs offer count and shop links. Select an artist to browse
their main releases, including albums, EPs and singles. Use **Load more releases** to browse all pages.
Song searches show releases that contain the song. All views stay in the popup, and Back restores the result list.
Albums and Songs include releases without a master. Editions with a master are grouped into one result.
Album details load while custom shop settings load. Artist profiles stay in memory for one minute when browsing release pages.

Quicksearch needs `DISCOGS_TOKEN` or a connected Discogs session. Users can connect Discogs on the Playlist page.
Spotify login is not required for Quicksearch. Discogs offer counts include all formats; marketplace links filter for vinyl.
HHV, JPC, Amazon and custom vendors provide search links. The app does not check their stock.

## Matching Strategy (Discogs)

The question for each album is: does Discogs list a vinyl pressing with this artist and title?
Discogs allows 60 requests per minute for one IP address, whatever account is used. More parallel requests or more
logins do not raise that limit, so `DiscogsAlbumMatcher` puts up to 8 albums into one search:

1. Search vinyl for all albums of the group.
2. Search all formats for the rest. This separates "exists, but not on vinyl" from "not on Discogs".
3. A page holds 100 rows. When popular albums fill it, the others are asked again without them. An album that still
   has no clear answer gets its own searches by artist and title.

Titles are compared without edition notes, accents, and punctuation. Words such as "(Taylor's Version)" stay.

| `matchType` | Meaning | Stored for |
|---|---|---|
| `EXACT_MASTER`, `EXACT_RELEASE` | Vinyl pressing found | 90 days |
| `LIKELY_MATCH` | Vinyl found, but title or artist differs | 90 days |
| `NO_VINYL` | Album found on other formats only | 14 days |
| `SEARCH_ONLY` | Nothing matched | 14 days |
| `UNAVAILABLE` | Discogs did not answer (limit or outage) | never |
| `NOT_CONNECTED` | No Discogs credentials, so nothing was checked | never |

`DiscogsRateGate` counts all Discogs requests of the server and lets the lookups of several users take turns. Two users who
open the same playlist share the running lookups and the saved results. Several server instances behind one IP address do
not share the count. The page waits and asks again for `UNAVAILABLE` albums.

## Run Locally

### Requirements

- Java 21+
- Maven 3.8+ (or use the bundled Maven in `./.tools/maven/...` on Windows)
- Spotify API credentials (`SPOTIFY_CLIENT_ID`, `SPOTIFY_CLIENT_SECRET`)
- Discogs token (`DISCOGS_TOKEN`) for matching; without it, users must connect their own Discogs account

### Setup

1) Clone

```bash
git clone https://github.com/luisleineweber/VinylMatch.git
cd VinylMatch
```

2) Configure environment

```bash
cp config/env.example .env
```

3) Build and test

```bash
mvn test
mvn package
```

The frontend is served as static files from `src/main/frontend/`.

To run the Quicksearch browser tests with Node.js:

```bash
node scripts/test-frontend.mjs
```

Open `http://127.0.0.1:8782/tests/quicksearch.html`. The page runs tests with controlled API responses
and shows each result. It checks retry, Back, loading more, late responses, and slow or failed shop settings.
These tests do not need Spotify or Discogs credentials.

Windows (PowerShell, with bundled Maven):

```powershell
.\.tools\maven\apache-maven-3.9.6\bin\mvn.cmd test
.\.tools\maven\apache-maven-3.9.6\bin\mvn.cmd package
```

4) Run

```bash
java -jar target/VinylMatch.jar
```

Open `http://localhost:8888/`.

### Windows scripts

```powershell
.\scripts\setup.ps1
.\scripts\run.ps1 -Build
```

## Configuration (Environment Variables)

See `config/env.example` for a complete template.

Security note:
- Never paste real credentials into docs or scripts.
- If credentials were ever exposed in plaintext, revoke/rotate them in Spotify/Discogs dashboards immediately.
- You can run `./scripts/check-doc-secrets.ps1` to scan markdown docs for secret-like values.

| Variable | Required | Description |
|----------|----------|-------------|
| `SPOTIFY_CLIENT_ID` | Yes | Spotify OAuth client ID |
| `SPOTIFY_CLIENT_SECRET` | Yes | Spotify OAuth client secret |
| `SPOTIFY_REDIRECT_URI` | No | OAuth callback URL (defaults to `http://127.0.0.1:PORT/api/auth/callback`) |
| `PUBLIC_BASE_URL` | Recommended | Public base URL (e.g. `https://vinylmatch.example.com`) |
| `DISCOGS_TOKEN` | Optional | Default Discogs token used for API matching |
| `DISCOGS_USER_AGENT` | Recommended | User-Agent for Discogs API (required by Discogs TOS) |
| `PORT` | No | Server port (default `8888`) |
| `CORS_ALLOWED_ORIGINS` | No | Comma-separated allowed origins |
| `RATE_LIMIT_PER_MINUTE` | No | Requests/minute per client+path (default `240`) |
| `RATE_LIMIT_BURST` | No | Burst capacity (default `max(30, perMinute/4)`) |
| `RATE_LIMIT_MAX_BUCKETS` | No | Maximum local client/route buckets (default `10000`) |
| `RATE_LIMIT_IDLE_SECONDS` | No | Idle bucket eviction age (default `600`) |
| `TRUSTED_PROXY_CIDRS` | Production | Comma-separated immediate proxy CIDRs allowed to set forwarded client/proto headers |
| `REQUEST_THREADS` | No | Inbound HTTP request capacity (default `32`) |
| `PROVIDER_THREADS` | No | Bounded Spotify/provider worker count (default `8`) |
| `PROVIDER_QUEUE_CAPACITY` | No | Maximum queued provider calls before `503` (default `32`) |
| `PROVIDER_TIMEOUT_SECONDS` | No | Provider-call deadline (default `20`) |
| `DISCOGS_PROVIDER_CONCURRENCY` | No | Maximum concurrent Discogs match operations (default `6`) |

API responses expose `X-RateLimit-Limit` and `X-RateLimit-Remaining`; rejected requests also include `Retry-After`. Development uses a bounded in-process token bucket. Production uses Redis-backed fixed windows so limits remain consistent across instances and fails closed with `503` if the shared limiter is unavailable.
| `PLAYLIST_CACHE_TTL_SECONDS` | No | Local playlist-cache TTL in seconds (default `300`) |
| `PLAYLIST_CACHE_MAX_MEMORY_ENTRIES` | No | Maximum in-memory playlist entries per app instance (default `100`) |
| `PLAYLIST_CACHE_MAX_DISK_ENTRIES` | No | Maximum local playlist snapshot files (default `200`) |
| `PLAYLIST_CACHE_MAX_DISK_BYTES` | No | Maximum total bytes for local playlist snapshots (default `104857600`) |
| `PLAYLIST_CACHE_CLEANUP_SECONDS` | No | Cleanup and bound-enforcement interval in seconds (default `60`) |

The playlist cache is deliberately local to one application instance. Memory entries and files under
`cache/playlists` are not shared or invalidated across replicas, and local snapshots may disappear when
an instance is replaced. Treat it only as a performance cache; a shared cache would be a separate design.

## Spotify Developer Setup

1. Create an app in the Spotify Developer Dashboard
2. Add the redirect URI:
   - Local: `http://127.0.0.1:8888/api/auth/callback`
   - Local (IPv6): `http://[::1]:8888/api/auth/callback`
   - Hosted: `https://your-domain.com/api/auth/callback`
3. Set `SPOTIFY_CLIENT_ID` and `SPOTIFY_CLIENT_SECRET`

Note: Spotify does not allow `localhost` as a redirect URI. Use `127.0.0.1` (or `[::1]`) and open the app via that same host.

## Custom Vendor Links

Create `config/vendors.json` to add/override vendor links:

```json
{
  "vendors": [
    {
      "id": "discogs-market",
      "label": "D",
      "name": "Discogs Marketplace",
      "urlTemplate": "https://www.discogs.com/sell/list?q={query}&format=Vinyl",
      "enabled": true
    }
  ]
}
```

See `config/vendors.json.example` for more examples.

## API

The server exposes REST endpoints under `/api/*`.

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/auth/status` | GET | Check Spotify login state |
| `/api/auth/login` | POST | Start Spotify OAuth flow |
| `/api/auth/callback` | GET | OAuth callback handler |
| `/api/auth/logout` | POST | End session |
| `/api/playlist?id={playlist_id}` | GET | Playlist details + stored Discogs matches |
| `/api/user/playlists` | GET | Current user's playlists |
| `/api/quicksearch?q={query}&type={all,artists,albums,songs}` | GET | Up to 20 Discogs search suggestions |
| `/api/quicksearch/artist?id={artist_id}&page={page}` | GET | Artist details and paged main releases |
| `/api/quicksearch/album?id={id}&kind={master,release}` | GET | Selected album, track list and Discogs offers |
| `/api/discogs/search` | POST | Check one album by artist, album, and optional year |
| `/api/discogs/batch` | POST | Check several albums |
| `/api/discogs/status` | GET | Discogs session status |
| `/api/discogs/login` | POST | Discogs token login (per user) |
| `/api/discogs/logout` | POST | Discogs logout |
| `/api/discogs/wishlist` | GET | Discogs wishlist (requires Discogs login) |
| `/api/discogs/wishlist/add` | POST | Add release to wantlist |
| `/api/discogs/library-status` | POST | Wishlist/collection flags for URLs |
| `/api/discogs/curation/candidates` | POST | Candidate matches (admin/curation) |
| `/api/discogs/curation/save` | POST | Save curated match |
| `/api/config/vendors` | GET | Vendor config for frontend |

## Project Structure (high level)

- `src/main/java/Server/` — HTTP server, routes, sessions, rate limiting
- `src/main/java/com/hctamlyniv/discogs/` — Discogs client, cache, normalization, models
- `src/main/java/com/hctamlyniv/DiscogsService.java` — Discogs matching facade
- `src/main/frontend/` — static frontend (HTML/CSS/JS)

## Notes

- No Discogs token: the playlist page asks the user to connect Discogs.
- Sessions require Redis in production and use in-memory storage only in development/test.

Health endpoints have separate contracts: `/api/health/simple` and `/api/health/live` are non-blocking liveness probes, `/api/health/ready` checks required Redis/system readiness, and `/api/health/dependencies` returns a cached background snapshot of optional Spotify/Discogs reachability.
- The app only uses metadata; it does not download or store any audio.

## License

See `License.txt`.
