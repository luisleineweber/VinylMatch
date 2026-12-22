package com.hctamlyniv;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hctamlyniv.curation.CuratedLinkStore;
import com.hctamlyniv.curation.RedisCuratedLinkStore;
import com.hctamlyniv.discogs.DiscogsAlbumMatcher;
import com.hctamlyniv.discogs.DiscogsApiClient;
import com.hctamlyniv.discogs.DiscogsCatalog;
import com.hctamlyniv.discogs.DiscogsCacheStore;
import com.hctamlyniv.discogs.DiscogsNormalizer;
import com.hctamlyniv.discogs.DiscogsUrlUtils;
import com.hctamlyniv.discogs.model.AlbumQuery;
import com.hctamlyniv.discogs.model.CurationCandidate;
import com.hctamlyniv.discogs.model.CuratedLink;
import com.hctamlyniv.discogs.model.DiscogsProfile;
import com.hctamlyniv.discogs.model.DiscogsMatch;
import com.hctamlyniv.discogs.model.DiscogsRef;
import com.hctamlyniv.discogs.model.LibraryFlags;
import com.hctamlyniv.discogs.model.LibraryIds;
import com.hctamlyniv.discogs.model.WishlistResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Discogs service facade: caching + vinyl matching + optional API features (profile/wishlist).
 */
public class DiscogsService {

    private static final Logger log = LoggerFactory.getLogger(DiscogsService.class);
    private static final Duration VINYL_MAX_AGE = Duration.ofDays(90);
    private static final Duration MISSING_MAX_AGE = Duration.ofDays(14);
    private static final int PERMIT_WAIT_SECONDS = 5;
    private static final int OTHER_LOOKUP_WAIT_SECONDS = 15;
    private static final int MAX_PROVIDER_CONCURRENCY = envInt("DISCOGS_PROVIDER_CONCURRENCY", 6);
    private static final Semaphore PROVIDER_PERMITS = new Semaphore(MAX_PROVIDER_CONCURRENCY, true);
    private static final AtomicInteger ACTIVE_PROVIDER_CALLS = new AtomicInteger();

    /** One store for all services: separate copies would overwrite each other's cache file. */
    private static final class SharedCache {
        private static final DiscogsCacheStore STORE = load(new DiscogsCacheStore(new ObjectMapper()));
    }

    private final DiscogsCacheStore cacheStore;
    private final CuratedLinkStore curatedLinkStore;

    private final String userAgent;
    private final DiscogsApiClient apiClient;
    private final DiscogsCatalog catalog;
    private final DiscogsAlbumMatcher matcher;

    public DiscogsService(String token, String userAgent) {
        this(token, null, userAgent, null, null, (Path) null);
    }

    public DiscogsService(String token, String userAgent, Path cacheDir) {
        this(token, null, userAgent, null, null, cacheDir);
    }

    public DiscogsService(String token, String tokenSecret, String userAgent, String consumerKey, String consumerSecret) {
        this(token, tokenSecret, userAgent, consumerKey, consumerSecret, (Path) null);
    }

    public DiscogsService(String token, String tokenSecret, String userAgent, String consumerKey, String consumerSecret, Path cacheDir) {
        this(token, tokenSecret, userAgent, consumerKey, consumerSecret,
                cacheDir == null ? SharedCache.STORE : load(new DiscogsCacheStore(cacheDir, new ObjectMapper())));
    }

    DiscogsService(String token, String userAgent, DiscogsCacheStore cacheStore) {
        this(token, null, userAgent, null, null, cacheStore);
    }

    private DiscogsService(String token, String tokenSecret, String userAgent, String consumerKey, String consumerSecret,
                           DiscogsCacheStore cacheStore) {
        this.userAgent = (userAgent == null || userAgent.isBlank()) ? "VinylMatch/1.0" : userAgent;

        ObjectMapper mapper = new ObjectMapper();
        this.cacheStore = cacheStore;
        this.curatedLinkStore = new RedisCuratedLinkStore(mapper);

        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        this.apiClient = new DiscogsApiClient(http, mapper, token, this.userAgent, null, consumerKey, consumerSecret, tokenSecret);
        this.catalog = new DiscogsCatalog(apiClient);
        this.matcher = new DiscogsAlbumMatcher(apiClient::searchReleases);
    }

    private static DiscogsCacheStore load(DiscogsCacheStore store) {
        store.load();
        return store;
    }

    public DiscogsCatalog catalog() {
        return catalog;
    }

    /** Returns a saved answer without a Discogs request. Entries that need a new check are left out. */
    public Optional<DiscogsMatch> peekCachedMatch(AlbumQuery query) {
        Optional<String> curated = curatedUrl(query);
        if (curated.isPresent()) return curated.map(DiscogsMatch::curated);
        return cacheStore.peekCachedMatch(query.artist(), query.album(), query.year(), query.barcode())
                .filter(this::isCurrent)
                .or(() -> cacheStore.peekCachedMatch(query.artist(), query.album(), query.year(), null).filter(this::isCurrent));
    }

    public DiscogsMatch findAlbumMatch(AlbumQuery query) {
        return findAlbumMatches(List.of(query)).get(0);
    }

    /** Returns one match per query, in the same order. Albums that Discogs could not answer are UNAVAILABLE. */
    public List<DiscogsMatch> findAlbumMatches(List<AlbumQuery> queries) {
        Map<AlbumQuery, CompletableFuture<DiscogsMatch>> answers = new LinkedHashMap<>();
        Map<AlbumQuery, CompletableFuture<DiscogsMatch>> mine = new LinkedHashMap<>();
        for (AlbumQuery query : queries) {
            if (answers.containsKey(query)) continue;
            Optional<DiscogsMatch> known = peekCachedMatch(query);
            if (known.isEmpty() && !apiClient.isConfigured()) {
                known = Optional.of(new DiscogsMatch(searchUrl(query), DiscogsMatch.NOT_CONNECTED, "NONE", "DISCOGS_SEARCH",
                        "Connect Discogs to check this album.", false));
            }
            if (known.isPresent()) {
                answers.put(query, CompletableFuture.completedFuture(known.get()));
                continue;
            }
            CompletableFuture<DiscogsMatch> own = new CompletableFuture<>();
            CompletableFuture<DiscogsMatch> running = cacheStore.runningLookups().putIfAbsent(cacheKey(query), own);
            answers.put(query, running == null ? own : running);
            if (running == null) mine.put(query, own);
        }
        // Own lookups finish before the wait for others starts, so two requests cannot block each other.
        if (!mine.isEmpty()) lookUp(mine);
        return queries.stream().map(query -> await(answers.get(query), query)).toList();
    }

    private void lookUp(Map<AlbumQuery, CompletableFuture<DiscogsMatch>> open) {
        boolean acquired = false;
        try {
            acquired = PROVIDER_PERMITS.tryAcquire(PERMIT_WAIT_SECONDS, TimeUnit.SECONDS);
            if (!acquired) return;
            ACTIVE_PROVIDER_CALLS.incrementAndGet();
            matcher.matchAll(List.copyOf(open.keySet()), (query, found) -> {
                DiscogsMatch match = found
                        .orElseGet(() -> searchOnly(searchUrl(query), "Discogs has no entry with this artist and title."))
                        .checkedAt(System.currentTimeMillis());
                cacheStore.putResult(cacheKey(query), match, query.barcode());
                open.get(query).complete(match);
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            long unanswered = open.values().stream().filter(answer -> !answer.isDone()).count();
            log.warn("Discogs lookup stopped with {} of {} albums open: {}", unanswered, open.size(), e.getMessage());
        } finally {
            boolean answered = open.values().stream().anyMatch(CompletableFuture::isDone);
            open.forEach((query, answer) -> {
                answer.complete(unavailable(searchUrl(query)));
                cacheStore.runningLookups().remove(cacheKey(query), answer);
            });
            if (answered) cacheStore.persistAlbumCache();
            if (acquired) {
                ACTIVE_PROVIDER_CALLS.decrementAndGet();
                PROVIDER_PERMITS.release();
            }
        }
    }

    private static DiscogsMatch await(CompletableFuture<DiscogsMatch> answer, AlbumQuery query) {
        try {
            return answer.get(OTHER_LOOKUP_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (TimeoutException e) {
            log.debug("Another lookup of the same album is still running");
        } catch (ExecutionException e) {
            throw new IllegalStateException("Lookups never complete with an error", e);
        }
        return unavailable(searchUrl(query));
    }

    private static String searchUrl(AlbumQuery query) {
        return DiscogsUrlUtils.buildWebSearchUrl(query.artist(), DiscogsNormalizer.coreTitle(query.album()));
    }

    private Optional<String> curatedUrl(AlbumQuery query) {
        return curatedLinkStore.find(CuratedLinkStore.normalizeKey(query.artist(), query.album(), query.year()))
                .or(() -> curatedLinkStore.findByBarcode(query.barcode()))
                .map(CuratedLink::url)
                .or(() -> cacheStore.findCuratedLink(cacheKey(query), query.barcode()));
    }

    private String cacheKey(AlbumQuery query) {
        return cacheStore.buildCacheKey(query.artist(), query.album(), query.year());
    }

    public static Map<String, Integer> providerStatus() {
        return Map.of(
            "active", ACTIVE_PROVIDER_CALLS.get(),
            "limit", MAX_PROVIDER_CONCURRENCY,
            "waiting", PROVIDER_PERMITS.getQueueLength()
        );
    }

    private static int envInt(String name, int fallback) {
        try {
            String raw = System.getenv(name);
            return raw == null || raw.isBlank() ? fallback : Math.max(1, Integer.parseInt(raw));
        } catch (Exception ignored) {
            return fallback;
        }
    }

    public Optional<DiscogsProfile> fetchProfile() {
        return apiClient.fetchProfile();
    }

    public WishlistResult fetchWishlist(String username, int page, int perPage) {
        return apiClient.fetchWishlist(username, page, perPage);
    }

    /** Owning or wanting any pressing of an album counts for its master. */
    public Map<DiscogsRef, LibraryFlags> lookupLibraryFlags(String username, Set<DiscogsRef> refs) {
        if (refs.isEmpty()) return Map.of();
        LibraryIds wanted = apiClient.fetchWantlistIds(username);
        LibraryIds owned = apiClient.fetchCollectionIds(username);
        Map<DiscogsRef, LibraryFlags> result = new HashMap<>();
        for (DiscogsRef ref : refs) {
            result.put(ref, new LibraryFlags(wanted.contains(ref), owned.contains(ref)));
        }
        return result;
    }

    public Optional<Integer> resolveReleaseIdFromUrl(String url) {
        Optional<Integer> id = DiscogsUrlUtils.resolveReleaseIdFromUrl(url);
        if (id.isEmpty()) {
            return Optional.empty();
        }
        String normalized = DiscogsUrlUtils.sanitizeDiscogsWebUrl(url);
        if (normalized == null) {
            return Optional.empty();
        }
        if (normalized.toLowerCase().contains("/release/")) {
            return id;
        }
        // master -> resolve to main release if possible, else return master id
        if (apiClient.isConfigured()) {
            try {
                return apiClient.fetchMainReleaseId(id.get()).or(() -> id);
            } catch (Exception ignored) {
                return id;
            }
        }
        return id;
    }

    public boolean addToWantlist(String username, int releaseId) {
        return apiClient.addToWantlist(username, releaseId);
    }

    public java.util.List<CurationCandidate> fetchCurationCandidates(String artist, String album, int limit)
            throws java.io.IOException, InterruptedException {
        return apiClient.fetchCurationCandidates(artist, album, limit);
    }

    public CuratedLink saveCuratedLink(String artist, String album, Integer releaseYear, String trackTitle, String barcode, String url, String thumb) {
        String cacheKey = cacheStore.buildCacheKey(artist, album, releaseYear);
        return cacheStore.saveCuratedLink(cacheKey, artist, album, releaseYear, trackTitle, barcode, url, thumb);
    }

    /** Vinyl answers stay valid for a long time. A missing pressing is checked again, because reissues appear. */
    boolean isCurrent(DiscogsMatch match) {
        if ("MANUAL_CURATION".equals(match.source())) return true;
        if (match.checkedAt() == null) return false;
        Duration maxAge = match.vinylFormatConfirmed() ? VINYL_MAX_AGE : MISSING_MAX_AGE;
        return System.currentTimeMillis() - match.checkedAt() < maxAge.toMillis();
    }

    private static DiscogsMatch searchOnly(String url, String reason) {
        return new DiscogsMatch(url, DiscogsMatch.SEARCH_ONLY, "LOW", "DISCOGS_SEARCH", reason, false);
    }

    private static DiscogsMatch unavailable(String url) {
        return new DiscogsMatch(url, DiscogsMatch.UNAVAILABLE, "NONE", "DISCOGS_SEARCH",
                "Discogs is busy. This album was not checked yet.", false);
    }
}
