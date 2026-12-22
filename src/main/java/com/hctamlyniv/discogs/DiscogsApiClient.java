package com.hctamlyniv.discogs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hctamlyniv.discogs.model.CurationCandidate;
import com.hctamlyniv.discogs.model.CatalogResult;
import com.hctamlyniv.discogs.model.DiscogsProfile;
import com.hctamlyniv.discogs.model.LibraryIds;
import com.hctamlyniv.discogs.model.SearchHit;
import com.hctamlyniv.discogs.model.SearchPage;
import com.hctamlyniv.discogs.model.WishlistEntry;
import com.hctamlyniv.discogs.model.WishlistResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

public class DiscogsApiClient {

    private static final Logger log = LoggerFactory.getLogger(DiscogsApiClient.class);
    private static final String DEFAULT_API_BASE = "https://api.discogs.com";

    private final HttpClient http;
    private final ObjectMapper mapper;
    private final String token;
    private final String tokenSecret;
    private final String consumerKey;
    private final String consumerSecret;
    private final String userAgent;
    private final String apiBase;

    private static final int SEARCH_PAGE_SIZE = 100;
    private static final long LIBRARY_IDS_CACHE_TTL_MS = 5 * 60_000L;
    private static final int LIBRARY_IDS_MAX_PAGES = 10;
    private final DiscogsRateGate gate;
    private final LibraryCache wantlistIds = new LibraryCache();
    private final LibraryCache collectionIds = new LibraryCache();

    public DiscogsApiClient(HttpClient http, ObjectMapper mapper, String token, String userAgent) {
        this(http, mapper, token, userAgent, DEFAULT_API_BASE, null, null, null);
    }

    public DiscogsApiClient(HttpClient http, ObjectMapper mapper, String token, String userAgent, String apiBase) {
        this(http, mapper, token, userAgent, apiBase, null, null, null);
    }

    public DiscogsApiClient(
            HttpClient http,
            ObjectMapper mapper,
            String token,
            String userAgent,
            String apiBase,
            String consumerKey,
            String consumerSecret,
            String tokenSecret
    ) {
        this(http, mapper, token, userAgent, apiBase, consumerKey, consumerSecret, tokenSecret, DiscogsRateGate.SHARED);
    }

    DiscogsApiClient(
            HttpClient http,
            ObjectMapper mapper,
            String token,
            String userAgent,
            String apiBase,
            String consumerKey,
            String consumerSecret,
            String tokenSecret,
            DiscogsRateGate gate
    ) {
        this.gate = gate;
        this.http = http;
        this.mapper = mapper;
        this.token = token;
        this.tokenSecret = tokenSecret;
        this.consumerKey = consumerKey;
        this.consumerSecret = consumerSecret;
        this.userAgent = userAgent;
        this.apiBase = (apiBase == null || apiBase.isBlank()) ? DEFAULT_API_BASE : apiBase.trim();
    }

    public boolean isConfigured() {
        return hasUserTokenAuth() || hasOAuthCredentials();
    }

    CatalogResult<JsonNode> fetchCatalogResource(String path) throws IOException, InterruptedException {
        return awaitCatalogResource(fetchCatalogResourceAsync(path));
    }

    CompletableFuture<CatalogResult<JsonNode>> fetchCatalogResourceAsync(String path) {
        if (!isConfigured()) {
            return CompletableFuture.completedFuture(CatalogResult.failure(503, "discogs_not_configured",
                    "Connect Discogs on the Playlist page, or configure a server Discogs token."));
        }
        HttpRequest request = baseRequest(URI.create(apiBase + path))
                .timeout(Duration.ofSeconds(12)).GET().build();
        gate.record();
        var response = http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        var result = response.thenApply(body -> {
            try {
                observeBudget(body);
                return parseCatalogResponse(body);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        });
        result.whenComplete((data, error) -> {
            if (result.isCancelled()) response.cancel(true);
        });
        return result;
    }

    static CatalogResult<JsonNode> awaitCatalogResource(CompletableFuture<CatalogResult<JsonNode>> request)
            throws IOException, InterruptedException {
        try {
            return request.get();
        } catch (InterruptedException e) {
            request.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException cause) throw cause;
            throw new IllegalStateException("Discogs catalog request failed", e.getCause());
        }
    }

    private CatalogResult<JsonNode> parseCatalogResponse(HttpResponse<String> response) throws IOException {
        return switch (response.statusCode()) {
            case 200 -> {
                JsonNode body = mapper.readTree(response.body());
                if (body == null || !body.isObject()) throw new IOException("Invalid Discogs catalog response");
                yield CatalogResult.success(body);
            }
            case 404 -> CatalogResult.failure(404, "catalog_not_found", "This Discogs item is no longer available.");
            case 401, 403 -> CatalogResult.failure(503, "discogs_access_denied",
                    "Discogs denied access. Reconnect Discogs or check the server token.");
            case 429 -> CatalogResult.failure(429, "discogs_rate_limited", "Discogs is busy. Please wait before trying again.");
            default -> CatalogResult.failure(502, "discogs_unavailable", "Discogs is unavailable. Please try again.");
        };
    }

    private boolean hasUserTokenAuth() {
        return token != null && !token.isBlank() && !hasOAuthCredentials();
    }

    private boolean hasOAuthCredentials() {
        return token != null && !token.isBlank()
                && tokenSecret != null && !tokenSecret.isBlank()
                && consumerKey != null && !consumerKey.isBlank()
                && consumerSecret != null && !consumerSecret.isBlank();
    }

    public Optional<DiscogsProfile> fetchProfile() {
        if (!isConfigured()) {
            return Optional.empty();
        }
        try {
            HttpRequest req = baseRequest(URI.create(apiBase + "/oauth/identity"))
                    .timeout(Duration.ofSeconds(8))
                    .GET()
                    .build();
            HttpResponse<String> resp = send(req);
            if (resp.statusCode() != 200) {
                return Optional.empty();
            }
            JsonNode root = mapper.readTree(resp.body());
            String username = root.path("username").asText(null);
            String name = root.path("name").asText(null);
            if (username == null || username.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(new DiscogsProfile(username, name));
        } catch (Exception e) {
            log.debug("Discogs profile fetch failed: {}", e.getMessage());
            return Optional.empty();
        }
    }

    public WishlistResult fetchWishlist(String username, int page, int perPage) {
        List<WishlistEntry> entries = new ArrayList<>();
        if (!isConfigured() || username == null || username.isBlank()) {
            return new WishlistResult(entries, 0);
        }
        try {
            String qs = "?sort=added&sort_order=desc&page=" + Math.max(1, page) + "&per_page=" + Math.max(1, Math.min(perPage, 50));
            URI uri = URI.create(apiBase + "/users/" + DiscogsUrlUtils.urlEncode(username) + "/wants" + qs);
            HttpRequest req = baseRequest(uri)
                    .timeout(Duration.ofSeconds(12))
                    .GET()
                    .build();
            HttpResponse<String> resp = send(req);
            if (resp.statusCode() != 200) {
                return new WishlistResult(entries, 0);
            }
            JsonNode root = mapper.readTree(resp.body());
            int total = root.path("pagination").path("items").asInt(0);
            JsonNode wants = root.get("wants");
            if (wants != null && wants.isArray()) {
                for (JsonNode item : wants) {
                    JsonNode basic = item.get("basic_information");
                    if (basic == null) continue;

                    String title = basic.path("title").asText(null);
                    String artist = null;
                    JsonNode artists = basic.get("artists");
                    if (artists != null && artists.isArray() && artists.size() > 0) {
                        artist = artists.get(0).path("name").asText(null);
                    }
                    Integer year = basic.hasNonNull("year") ? basic.get("year").asInt() : null;
                    String thumb = DiscogsUrlUtils.sanitizeDiscogsWebUrl(basic.path("thumb").asText(null));
                    String uriStr = basic.path("resource_url").asText(null);
                    String webUrl = basic.path("uri").asText(null);
                    Integer releaseId = basic.hasNonNull("id") ? basic.get("id").asInt() : null;
                    String targetUrl = (webUrl != null && !webUrl.isBlank()) ? webUrl : uriStr;
                    if (targetUrl != null && targetUrl.startsWith("/")) {
                        targetUrl = "https://www.discogs.com" + targetUrl;
                    }
                    String safeTarget = DiscogsUrlUtils.sanitizeDiscogsWebUrl(targetUrl);
                    if (safeTarget == null && releaseId != null) {
                        safeTarget = DiscogsUrlUtils.sanitizeDiscogsWebUrl("https://www.discogs.com/release/" + releaseId);
                    }
                    entries.add(new WishlistEntry(title, artist, year, thumb, safeTarget, releaseId));
                }
            }
            return new WishlistResult(entries, total);
        } catch (Exception e) {
            log.debug("Discogs wishlist fetch failed: {}", e.getMessage());
            return new WishlistResult(entries, 0);
        }
    }

    public boolean addToWantlist(String username, int releaseId) {
        if (!isConfigured() || username == null || username.isBlank()) {
            return false;
        }
        try {
            Map<String, String> formParams = java.util.Map.of(
                    "release_id", String.valueOf(releaseId),
                    "notes", "Added via VinylMatch"
            );
            String body = DiscogsOAuth1.toFormEncoded(formParams);
            URI uri = URI.create(apiBase + "/users/" + DiscogsUrlUtils.urlEncode(username) + "/wants");
            HttpRequest req = baseRequest(uri, "POST", formParams)
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> resp = send(req);
            int statusCode = resp.statusCode();
            if (statusCode >= 200 && statusCode < 300) {
                wantlistIds.invalidate();
                return true;
            }
            if (statusCode == 409) {
                // Duplicate add on Discogs: the item is already in the wantlist.
                wantlistIds.invalidate();
                return true;
            }
            if (statusCode >= 400 && statusCode < 500 && looksLikeDuplicateWantlist(resp.body())) {
                wantlistIds.invalidate();
                return true;
            }
            log.debug("Discogs wantlist add rejected with status {}", statusCode);
            return false;
        } catch (Exception e) {
            log.debug("Discogs wantlist add failed: {}", e.getMessage());
            return false;
        }
    }

    private static boolean looksLikeDuplicateWantlist(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            return false;
        }
        String normalized = responseBody.toLowerCase();
        return normalized.contains("already")
                && (normalized.contains("wantlist") || normalized.contains("wants"));
    }

    public List<CurationCandidate> fetchCurationCandidates(String artist, String album, int limit)
            throws IOException, InterruptedException {
        if (!isConfigured()) {
            return List.of();
        }

        int max = Math.max(1, Math.min(limit, 10));

        String qAlbum = DiscogsNormalizer.coreTitle(album);

        // No year or track filter: both hide reissues, which are often the only vinyl pressing.
        StringBuilder qs = new StringBuilder();
        if (artist != null && !artist.isBlank()) qs.append("artist=").append(DiscogsUrlUtils.urlEncode(artist)).append("&");
        if (!qAlbum.isBlank()) qs.append("release_title=").append(DiscogsUrlUtils.urlEncode(qAlbum)).append("&");
        qs.append("type=release&format=Vinyl&per_page=10&sort=relevance");

        URI uri = URI.create(apiBase + "/database/search?" + qs);
        HttpRequest req = baseRequest(uri)
                .timeout(Duration.ofSeconds(12))
                .GET()
                .build();
        HttpResponse<String> resp = send(req);
        if (resp.statusCode() != 200) {
            return List.of();
        }

        JsonNode root = mapper.readTree(resp.body());
        JsonNode results = root.get("results");
        if (results == null || !results.isArray() || results.size() == 0) {
            return List.of();
        }

        List<CurationCandidate> candidates = new ArrayList<>();
        for (JsonNode node : results) {
            if (candidates.size() >= max) break;
            Integer id = node.has("id") && node.get("id").isInt() ? node.get("id").asInt() : null;
            String title = optText(node, "title");
            String thumb = optText(node, "thumb");
            Integer year = node.has("year") && node.get("year").isInt() ? node.get("year").asInt() : null;
            String country = optText(node, "country");
            String format = parseFormats(node.get("format"));
            String uriSuffix = optText(node, "uri");
            String url = uriSuffix != null ? DiscogsUrlUtils.sanitizeDiscogsWebUrl("https://www.discogs.com" + uriSuffix) : null;
            String safeThumb = DiscogsUrlUtils.sanitizeDiscogsWebUrl(thumb);
            if (url == null) {
                continue;
            }
            String artistName = optText(node, "artist");
            candidates.add(new CurationCandidate(id, title, artistName, year, country, format, safeThumb, url));
        }
        return candidates;
    }

    /** Searches releases. A row is one pressing, so vinyl rows prove that a vinyl pressing exists. */
    public SearchPage searchReleases(DiscogsAlbumMatcher.SearchRequest request) throws IOException, InterruptedException {
        StringBuilder qs = new StringBuilder("type=release&per_page=").append(SEARCH_PAGE_SIZE);
        if (request.vinylOnly()) qs.append("&format=Vinyl");
        if (request.freeText() != null) {
            qs.append("&q=").append(DiscogsUrlUtils.urlEncode(request.freeText()));
        } else {
            qs.append("&artist=").append(DiscogsUrlUtils.urlEncode(request.artist()));
            qs.append("&release_title=").append(DiscogsUrlUtils.urlEncode(request.title()));
        }
        gate.acquire();
        HttpRequest req = baseRequest(URI.create(apiBase + "/database/search?" + qs))
                .timeout(Duration.ofSeconds(12))
                .GET()
                .build();
        HttpResponse<String> resp = exchange(req);
        if (resp.statusCode() != 200) {
            throwTransientIfNeeded(resp.statusCode());
            throw new IOException("Discogs search failed with HTTP " + resp.statusCode());
        }
        JsonNode root = mapper.readTree(resp.body());
        List<SearchHit> hits = new ArrayList<>();
        for (JsonNode row : root.path("results")) {
            int id = row.path("id").asInt(0);
            String title = optText(row, "title");
            if (id <= 0 || title == null) continue;
            int masterId = row.path("master_id").asInt(0);
            int year = row.path("year").asInt(0);
            List<String> formats = new ArrayList<>();
            row.path("format").forEach(format -> formats.add(format.asText()));
            hits.add(new SearchHit(id, masterId > 0 ? masterId : null, title, year > 0 ? year : null, formats,
                    row.path("community").path("have").asInt(0), "https://www.discogs.com/release/" + id));
        }
        return new SearchPage(hits, root.path("pagination").path("items").asInt(hits.size()));
    }

    public Optional<Integer> fetchMainReleaseId(int masterId) throws IOException, InterruptedException {
        if (!isConfigured()) {
            return Optional.empty();
        }
        URI uri = URI.create(apiBase + "/masters/" + masterId);
        HttpRequest req = baseRequest(uri)
                .timeout(Duration.ofSeconds(8))
                .GET()
                .build();
        HttpResponse<String> resp = send(req);
        if (resp.statusCode() != 200) {
            return Optional.empty();
        }
        JsonNode root = mapper.readTree(resp.body());
        if (root.hasNonNull("main_release")) {
            return Optional.of(root.get("main_release").asInt());
        }
        return Optional.empty();
    }

    public LibraryIds fetchWantlistIds(String username) {
        return wantlistIds.get(username, () -> fetchLibraryIds("/users/" + DiscogsUrlUtils.urlEncode(username) + "/wants", "wants"));
    }

    public LibraryIds fetchCollectionIds(String username) {
        return collectionIds.get(username, () -> fetchLibraryIds(
                "/users/" + DiscogsUrlUtils.urlEncode(username) + "/collection/folders/0/releases", "releases"));
    }

    private LibraryIds fetchLibraryIds(String path, String arrayField) throws IOException, InterruptedException {
        Set<Integer> releases = new HashSet<>();
        Set<Integer> masters = new HashSet<>();
        int pages = 1;
        for (int page = 1; page <= pages; page++) {
            URI uri = URI.create(apiBase + path + "?sort=added&sort_order=desc&page=" + page + "&per_page=100");
            HttpRequest req = baseRequest(uri)
                    .timeout(Duration.ofSeconds(12))
                    .GET()
                    .build();
            HttpResponse<String> resp = send(req);
            if (resp.statusCode() != 200) {
                throwTransientIfNeeded(resp.statusCode());
                throw new IOException("Discogs library request failed with HTTP " + resp.statusCode());
            }
            JsonNode root = mapper.readTree(resp.body());
            pages = Math.min(LIBRARY_IDS_MAX_PAGES, root.path("pagination").path("pages").asInt(1));
            for (JsonNode row : root.path(arrayField)) {
                JsonNode info = row.path("basic_information");
                int id = info.path("id").asInt(row.path("id").asInt(0));
                int masterId = info.path("master_id").asInt(0);
                if (id > 0) releases.add(id);
                if (masterId > 0) masters.add(masterId);
            }
        }
        return new LibraryIds(Set.copyOf(releases), Set.copyOf(masters));
    }

    @FunctionalInterface
    private interface LibraryLoader {
        LibraryIds load() throws IOException, InterruptedException;
    }

    /** Keeps the IDs of one user's list for a few minutes. A failed reload returns the last known IDs. */
    private static final class LibraryCache {
        private String username;
        private LibraryIds ids = LibraryIds.EMPTY;
        private long loadedAt;

        synchronized LibraryIds get(String user, LibraryLoader loader) {
            if (user == null || user.isBlank()) return LibraryIds.EMPTY;
            if (!user.equals(username)) {
                username = user;
                ids = LibraryIds.EMPTY;
                loadedAt = 0;
            }
            if (loadedAt != 0 && System.currentTimeMillis() - loadedAt < LIBRARY_IDS_CACHE_TTL_MS) return ids;
            try {
                ids = loader.load();
                loadedAt = System.currentTimeMillis();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                log.warn("Discogs library refresh failed; using the last known list: {}", e.getMessage());
            }
            return ids;
        }

        synchronized void invalidate() {
            loadedAt = 0;
        }
    }

    /** Sends a request that a user is waiting for. Album lookups call the gate themselves, because they can wait. */
    private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        gate.record();
        return exchange(request);
    }

    private HttpResponse<String> exchange(HttpRequest request) throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        observeBudget(response);
        return response;
    }

    private void observeBudget(HttpResponse<String> response) {
        response.headers().firstValueAsLong("X-Discogs-Ratelimit-Used").ifPresent(used -> gate.observe((int) Math.min(used, 60)));
        if (response.statusCode() == 429) gate.observeLimit();
    }

    private HttpRequest.Builder baseRequest(URI uri) {
        return baseRequest(uri, "GET", null);
    }

    private HttpRequest.Builder baseRequest(URI uri, String method, Map<String, String> formParams) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .header("Accept", "application/json")
                .header("User-Agent", userAgent);

        if (hasOAuthCredentials()) {
            Map<String, String> oauthParams = DiscogsOAuth1.newOAuthParameters(consumerKey, token);
            String header = DiscogsOAuth1.buildAuthorizationHeader(
                    method,
                    uri,
                    oauthParams,
                    consumerSecret,
                    tokenSecret,
                    formParams
            );
            builder.header("Authorization", header);
            return builder;
        }

        builder.header("Authorization", "Discogs token=" + token);
        return builder;
    }

    private static void throwTransientIfNeeded(int statusCode) throws IOException {
        if (statusCode == 429 || statusCode >= 500) {
            throw new DiscogsTransientException("Discogs returned HTTP " + statusCode);
        }
    }

    private static String parseFormats(JsonNode formatsNode) {
        if (formatsNode == null || !formatsNode.isArray()) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        for (JsonNode node : formatsNode) {
            if (node != null && node.isTextual()) {
                parts.add(node.asText());
            }
        }
        return parts.isEmpty() ? null : String.join(" • ", parts);
    }

    private static String optText(JsonNode node, String field) {
        JsonNode v = node == null ? null : node.get(field);
        if (v == null || v.isNull()) {
            return null;
        }
        return v.asText();
    }
}
