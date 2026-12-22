package com.hctamlyniv;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hctamlyniv.discogs.DiscogsCacheStore;
import com.hctamlyniv.discogs.model.AlbumQuery;
import com.hctamlyniv.discogs.model.CuratedLink;
import com.hctamlyniv.discogs.model.DiscogsMatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class DiscogsServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void usesCuratedLinksBeforeApiCalls() {
        DiscogsService service = new DiscogsService("token", "VinylMatch/Test", tempDir);
        CuratedLink link = service.saveCuratedLink(
                "Daft Punk",
                "Discovery",
                2001,
                "One More Time",
                "barcode-1",
                "https://www.discogs.com/release/123-test",
                "https://www.discogs.com/image/1.jpg"
        );
        assertNotNull(link);

        AlbumQuery query = new AlbumQuery("Daft Punk", "Discovery", 2001, "album", "barcode-1");
        DiscogsMatch match = service.findAlbumMatch(query);
        assertEquals("https://www.discogs.com/release/123-test", match.url());
        assertEquals(match, service.peekCachedMatch(query).orElseThrow());
        assertEquals("EXACT_RELEASE", match.matchType());
        assertEquals("HIGH", match.confidence());
        assertEquals("MANUAL_CURATION", match.source());
    }

    @Test
    void returnsFallbackWebSearchWithoutToken() {
        DiscogsService service = new DiscogsService(null, "VinylMatch/Test", tempDir);
        AlbumQuery query = new AlbumQuery("Daft Punk", "Discovery", 2001);
        DiscogsMatch match = service.findAlbumMatch(query);
        assertTrue(match.url().contains("discogs.com/search"));
        assertTrue(service.peekCachedMatch(query).isEmpty(), "A missing token is not a match result");
        assertEquals(DiscogsMatch.NOT_CONNECTED, match.matchType());
        assertFalse(match.reason().isBlank());
    }

    @Test
    void answersABatchInOrderAndKeepsDuplicates() {
        DiscogsService service = new DiscogsService(null, "VinylMatch/Test", tempDir);
        service.saveCuratedLink("Adele", "21", 2011, null, null, "https://www.discogs.com/release/5-test", null);
        AlbumQuery unknown = new AlbumQuery("Prince", "1999", 1982);
        AlbumQuery known = new AlbumQuery("Adele", "21", 2011);
        assertEquals(java.util.List.of(DiscogsMatch.NOT_CONNECTED, "EXACT_RELEASE", DiscogsMatch.NOT_CONNECTED),
                service.findAlbumMatches(java.util.List.of(unknown, known, unknown)).stream().map(DiscogsMatch::matchType).toList());
    }

    @Test
    void waitsForARunningLookupOfTheSameAlbum() throws Exception {
        DiscogsCacheStore store = new DiscogsCacheStore(tempDir, new ObjectMapper());
        DiscogsService service = new DiscogsService("token", "VinylMatch/Test", store);
        var other = new java.util.concurrent.CompletableFuture<DiscogsMatch>();
        store.runningLookups().put(store.buildCacheKey("Prince", "1999", 1982), other);
        DiscogsMatch answer = DiscogsMatch.curated("https://www.discogs.com/master/10");
        other.completeAsync(() -> answer, java.util.concurrent.CompletableFuture.delayedExecutor(50, java.util.concurrent.TimeUnit.MILLISECONDS));
        assertEquals(answer, service.findAlbumMatch(new AlbumQuery("Prince", "1999", 1982)));
    }

    @Test
    void rechecksLegacyEntriesAndMissingPressingsButKeepsVinylAnswers() {
        DiscogsService service = new DiscogsService("token", "VinylMatch/Test", tempDir);
        String url = "https://www.discogs.com/release/100-test";
        long now = System.currentTimeMillis();
        long monthAgo = now - Duration.ofDays(30).toMillis();
        DiscogsMatch vinyl = new DiscogsMatch(url, "EXACT_RELEASE", "HIGH", "DISCOGS_CATALOG", "ok", true);
        DiscogsMatch missing = new DiscogsMatch(url, DiscogsMatch.NO_VINYL, "HIGH", "DISCOGS_CATALOG", "none", false);

        assertFalse(service.isCurrent(DiscogsMatch.legacyCache(url)));
        assertFalse(service.isCurrent(vinyl), "Entries without a vinyl lookup are checked again");
        assertTrue(service.isCurrent(vinyl.checkedAt(monthAgo)));
        assertTrue(service.isCurrent(missing.checkedAt(now)));
        assertFalse(service.isCurrent(missing.checkedAt(monthAgo)));
        assertTrue(service.isCurrent(DiscogsMatch.curated(url)));
    }

    @Test
    void resolvesReleaseIdFromDiscogsUrlsWithoutToken() {
        DiscogsService service = new DiscogsService(null, "VinylMatch/Test", tempDir);
        assertEquals(123, service.resolveReleaseIdFromUrl("https://www.discogs.com/release/123-test").orElse(-1));
        assertEquals(456, service.resolveReleaseIdFromUrl("https://www.discogs.com/master/456-test").orElse(-1));
        assertTrue(service.resolveReleaseIdFromUrl("https://example.com/release/1-test").isEmpty());
    }
}
