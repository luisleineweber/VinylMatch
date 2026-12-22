package com.hctamlyniv.discogs;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class DiscogsNormalizerTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Back In Black (Remastered) | Back In Black",
            "Rumours (Super Deluxe) | Rumours",
            "FutureSex/LoveSounds Deluxe Edition | FutureSex/LoveSounds",
            "The Dark Side of the Moon - 2011 Remaster | The Dark Side of the Moon",
            "Get Lucky (feat. Pharrell Williams) | Get Lucky",
            "1989 (Taylor's Version) | 1989 (Taylor's Version)",
            "(What's The Story) Morning Glory? (Remastered) | (What's The Story) Morning Glory?",
            "Deluxe | Deluxe",
    })
    void coreTitleDropsEditionNotesOnly(String title, String expected) {
        assertEquals(expected, DiscogsNormalizer.coreTitle(title));
    }

    @Test
    void compareKeyFoldsAccentsPunctuationAndArticles() {
        assertEquals(DiscogsNormalizer.compareKey("ROOTS"), DiscogsNormalizer.compareKey("R.O.O.T.S."));
        assertEquals(DiscogsNormalizer.compareKey("Beyonce"), DiscogsNormalizer.compareKey("Beyoncé"));
        assertEquals("beatles", DiscogsNormalizer.compareKey("The Beatles"));
        assertEquals("simon and garfunkel", DiscogsNormalizer.compareKey("Simon & Garfunkel"));
        assertEquals("", DiscogsNormalizer.compareKey(null));
    }
}
