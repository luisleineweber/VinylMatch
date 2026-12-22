package com.hctamlyniv.discogs;

import com.hctamlyniv.discogs.model.DiscogsRef;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DiscogsUrlUtilsTest {

    @Test
    void sanitizesDiscogsUrls() {
        assertNotNull(DiscogsUrlUtils.sanitizeDiscogsWebUrl("https://www.discogs.com/release/1-test"));
        assertNull(DiscogsUrlUtils.sanitizeDiscogsWebUrl("https://example.com/release/1"));
        assertNull(DiscogsUrlUtils.sanitizeDiscogsWebUrl("javascript:alert(1)"));
    }

    @Test
    void buildsWebSearchUrl() {
        String url = DiscogsUrlUtils.buildWebSearchUrl("Daft Punk", "Discovery");
        assertTrue(url.startsWith("https://www.discogs.com/search/?q="));
        assertFalse(url.contains("year="));
    }

    @Test
    void readsMasterAndReleaseReferences() {
        assertEquals(new DiscogsRef(true, 12), DiscogsUrlUtils.parseRef("https://www.discogs.com/master/12-x").orElseThrow());
        assertEquals(new DiscogsRef(false, 34), DiscogsUrlUtils.parseRef("https://www.discogs.com/release/34").orElseThrow());
        assertTrue(DiscogsUrlUtils.parseRef("https://www.discogs.com/search/?q=x").isEmpty());
    }
}

