package com.hctamlyniv.discogs;

import com.hctamlyniv.discogs.DiscogsAlbumMatcher.SearchRequest;
import com.hctamlyniv.discogs.model.AlbumQuery;
import com.hctamlyniv.discogs.model.DiscogsMatch;
import com.hctamlyniv.discogs.model.SearchHit;
import com.hctamlyniv.discogs.model.SearchPage;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class DiscogsAlbumMatcherTest {

    private static final SearchPage NONE = new SearchPage(List.of(), 0);
    private final List<SearchRequest> requests = new ArrayList<>();

    @Test
    void groupsPressingsByMasterAndPicksTheMostOwnedOfficialOne() throws Exception {
        DiscogsMatch match = match("Prince", "1999", request -> page(
                hit(1, 10, "Prince - 1999", 40, "Vinyl", "LP"),
                hit(2, 10, "Prince - 1999", 900, "Vinyl", "LP", "Unofficial Release"),
                hit(3, 10, "Prince - 1999", 700, "Vinyl", "LP"))).orElseThrow();

        assertEquals("EXACT_MASTER", match.matchType());
        assertEquals("https://www.discogs.com/master/10", match.url());
        assertEquals(3, match.releaseId());
        assertEquals(3, match.pressings());
        assertTrue(match.vinylFormatConfirmed());
        assertEquals(1, requests.size());
        assertTrue(requests.get(0).vinylOnly());
    }

    @Test
    void neverAcceptsAnUnrelatedFirstResult() throws Exception {
        assertTrue(match("PNAU", "Pnau", request -> page(
                hit(1, 10, "Pnau - Baby", 40, "Vinyl"),
                hit(2, 11, "Somebody Else - Pnau Tribute Night", 40, "Vinyl"))).isEmpty());
        assertEquals(2, requests.size());
    }

    @Test
    void exactTitleBeatsAMorePopularLongerTitle() throws Exception {
        DiscogsMatch match = match("Queen", "Greatest Hits", request -> page(
                hit(1, 10, "Queen - Greatest Hits II", 9000, "Vinyl"),
                hit(2, 11, "Queen - Greatest Hits", 10, "Vinyl"))).orElseThrow();
        assertEquals(11, match.masterId());
    }

    @Test
    void reportsMissingVinylWhenOnlyOtherFormatsExist() throws Exception {
        DiscogsMatch match = match("Calvin Harris", "My Way", request -> request.vinylOnly() ? NONE
                : page(hit(5, 50, "Calvin Harris - My Way", 20, "CDr"))).orElseThrow();
        assertEquals(DiscogsMatch.NO_VINYL, match.matchType());
        assertFalse(match.vinylFormatConfirmed());
        assertNull(match.releaseId());
        assertEquals("https://www.discogs.com/master/50", match.url());
    }

    @Test
    void matchesTitlesThatConsistOfSymbols() throws Exception {
        assertEquals("EXACT_MASTER", match("Ed Sheeran", "÷", request -> page(
                hit(1, 10, "Ed Sheeran - +-=÷× (Tour Collection)", 900, "Vinyl"),
                hit(2, 11, "Ed Sheeran - ÷ (Divide)", 5, "Vinyl"))).orElseThrow().matchType());
    }

    @Test
    void marksADifferentArtistNameOrBootlegAsLikelyOnly() throws Exception {
        DiscogsMatch alias = match("Alias", "Same Title", request -> page(
                hit(1, null, "Real Name - Same Title", 1, "Vinyl"))).orElseThrow();
        assertEquals("LIKELY_MATCH", alias.matchType());

        DiscogsMatch bootleg = match("Beyoncé", "Lemonade", request -> page(
                hit(1, null, "Beyonce - Lemonade", 1, "Vinyl", "Unofficial Release"))).orElseThrow();
        assertEquals("LIKELY_MATCH", bootleg.matchType());
        assertTrue(bootleg.reason().contains("unofficial"));
    }

    @Test
    void matchesNumberedArtistsAndTranslatedTitles() throws Exception {
        assertEquals("EXACT_RELEASE", match("Justice", "Cross", request -> page(
                hit(1, null, "Justice (3) - † = Cross", 1, "Vinyl"))).orElseThrow().matchType());
    }

    @Test
    void albumTypeDecidesBetweenAnAlbumAndItsTitleSingle() throws Exception {
        SearchPage both = page(
                hit(1, 10, "Daft Punk - Homework", 500, "Vinyl", "12\"", "Single"),
                hit(2, 11, "Daft Punk - Homework", 20, "Vinyl", "LP", "Album"));
        assertEquals(11, new DiscogsAlbumMatcher(request -> both)
                .match(new AlbumQuery("Daft Punk", "Homework", 1997, "album", null)).orElseThrow().masterId());
        assertEquals(10, new DiscogsAlbumMatcher(request -> both)
                .match(new AlbumQuery("Daft Punk", "Homework", 1997, "single", null)).orElseThrow().masterId());
    }

    @Test
    void severalAlbumsShareOneSearchPerQuestion() throws Exception {
        Map<String, Optional<DiscogsMatch>> found = matchAll(request -> request.vinylOnly()
                ? page(hit(1, 10, "Prince - 1999", 5, "Vinyl"), hit(2, 20, "Adele - 21", 5, "Vinyl"))
                : page(hit(3, 30, "Calvin Harris - My Way", 5, "CDr")),
                "Prince|1999", "Adele|21", "Calvin Harris|My Way", "Nobody|Nothing (At | All)");

        assertEquals(10, found.get("1999").orElseThrow().masterId());
        assertEquals(20, found.get("21").orElseThrow().masterId());
        assertEquals(DiscogsMatch.NO_VINYL, found.get("My Way").orElseThrow().matchType());
        assertTrue(found.get("Nothing (At | All)").isEmpty());
        assertEquals(List.of(
                new SearchRequest("(Prince)|(Adele)|(Calvin Harris)|(Nobody)", "(1999)|(21)|(My Way)|(Nothing At All)", null, true),
                new SearchRequest("(Calvin Harris)|(Nobody)", "(My Way)|(Nothing At All)", null, false)), requests);
    }

    @Test
    void anAlbumHiddenByAFullPageIsAskedAgain() throws Exception {
        Map<String, Optional<DiscogsMatch>> found = matchAll(request -> {
            if (request.title().contains("Rumours"))
                return new SearchPage(List.of(hit(1, 10, "Fleetwood Mac - Rumours", 5, "Vinyl")), 500);
            return page(hit(2, 20, "Adele - 21", 5, "Vinyl"));
        }, "Fleetwood Mac|Rumours", "Adele|21");

        assertTrue(found.get("Rumours").orElseThrow().pressingsCapped());
        assertEquals(20, found.get("21").orElseThrow().masterId());
        assertEquals(2, requests.size());
    }

    @Test
    void aFullPageDoesNotSettleAnUncertainHit() throws Exception {
        Map<String, Optional<DiscogsMatch>> found = matchAll(request -> request.title() != null && request.title().contains("|")
                ? new SearchPage(List.of(hit(1, 10, "Queen - Greatest Hits II", 9000, "Vinyl")), 500)
                : page(hit(2, 20, "Queen - Greatest Hits", 5, "Vinyl")), "Queen|Greatest Hits", "Adele|21");
        assertEquals(20, found.get("Greatest Hits").orElseThrow().masterId());
    }

    @Test
    void keepsAnswersThatCameBeforeAFailure() {
        Map<String, Optional<DiscogsMatch>> found = new HashMap<>();
        DiscogsAlbumMatcher matcher = new DiscogsAlbumMatcher(request -> {
            if (!request.vinylOnly()) throw new DiscogsTransientException("busy");
            return page(hit(1, 10, "Prince - 1999", 5, "Vinyl"));
        });
        List<AlbumQuery> queries = List.of(new AlbumQuery("Prince", "1999", null), new AlbumQuery("A", "B", null),
                new AlbumQuery("C", "D", null));
        assertThrows(DiscogsTransientException.class,
                () -> matcher.matchAll(queries, (query, match) -> found.put(query.album(), match)));
        assertEquals(java.util.Set.of("1999"), found.keySet());
    }

    private Map<String, Optional<DiscogsMatch>> matchAll(Function<SearchRequest, SearchPage> answers, String... albums)
            throws Exception {
        List<AlbumQuery> queries = new ArrayList<>();
        for (String album : albums) {
            String[] parts = album.split("\\|", 2);
            queries.add(new AlbumQuery(parts[0], parts[1], null));
        }
        Map<String, Optional<DiscogsMatch>> found = new HashMap<>();
        new DiscogsAlbumMatcher(request -> {
            requests.add(request);
            return answers.apply(request);
        }).matchAll(queries, (query, match) -> found.put(query.album(), match));
        return found;
    }

    @Test
    void passesProviderFailuresOn() {
        DiscogsAlbumMatcher matcher = new DiscogsAlbumMatcher(request -> {
            throw new DiscogsTransientException("busy");
        });
        assertThrows(DiscogsTransientException.class, () -> matcher.match(new AlbumQuery("A", "B", null)));
    }

    private Optional<DiscogsMatch> match(String artist, String album, Function<SearchRequest, SearchPage> answers)
            throws Exception {
        requests.clear();
        return new DiscogsAlbumMatcher(request -> {
            requests.add(request);
            return answers.apply(request);
        }).match(new AlbumQuery(artist, album, null));
    }

    private static SearchPage page(SearchHit... hits) {
        return new SearchPage(List.of(hits), hits.length);
    }

    private static SearchHit hit(int id, Integer master, String title, int owners, String... formats) {
        return new SearchHit(id, master, title, 2000, List.of(formats), owners, "https://www.discogs.com/release/" + id);
    }
}
