package com.hctamlyniv.discogs;

import com.hctamlyniv.discogs.model.AlbumQuery;
import com.hctamlyniv.discogs.model.DiscogsMatch;
import com.hctamlyniv.discogs.model.SearchHit;
import com.hctamlyniv.discogs.model.SearchPage;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Answers "is this album available on vinyl?". Several albums share one Discogs search, because Discogs limits
 * requests and not results. An album that a shared search cannot settle gets its own searches: vinyl by artist
 * and title, then any format by free text, and a third only when the second has more rows than one page.
 * A result counts only when its artist and title fit the album; there is no "first result wins".
 */
public final class DiscogsAlbumMatcher {

    @FunctionalInterface
    public interface Search {
        SearchPage find(SearchRequest request) throws IOException, InterruptedException;
    }

    /** Either {@code freeText} is set, or {@code artist} and {@code title} are. */
    public record SearchRequest(String artist, String title, String freeText, boolean vinylOnly) {}

    /** More albums per search save few requests, because the most popular ones fill the 100 result rows. */
    static final int BUNDLE_SIZE = 8;
    private static final double EXACT = 1.0;
    private static final double CERTAIN = 0.95;
    private static final double MIN_TITLE_SCORE = 0.6;
    private static final Pattern DISCOGS_ARTIST_SUFFIX = Pattern.compile("\\s\\(\\d+\\)|\\*");

    private record Scored(SearchHit hit, double score) {}

    private record Album(List<Scored> pressings) {
        double score() {
            return pressings.stream().mapToDouble(Scored::score).max().orElse(0);
        }

        long owners() {
            return pressings.stream().mapToLong(p -> p.hit().owners()).sum();
        }

        SearchHit mostOwned() {
            return pressings.stream().map(Scored::hit)
                    .min(Comparator.comparing(DiscogsAlbumMatcher::isUnofficial)
                            .thenComparing(Comparator.comparingInt(SearchHit::owners).reversed()))
                    .orElseThrow();
        }
    }

    private final Search search;

    public DiscogsAlbumMatcher(Search search) {
        this.search = search;
    }

    /**
     * Looks up all albums and reports each answer as soon as it is known. When Discogs fails, the exception ends
     * the run and the answers reported so far stay valid.
     */
    public void matchAll(List<AlbumQuery> queries, BiConsumer<AlbumQuery, Optional<DiscogsMatch>> onAnswer)
            throws IOException, InterruptedException {
        Deque<AlbumQuery> vinyl = new ArrayDeque<>();
        Deque<AlbumQuery> anyFormat = new ArrayDeque<>();
        List<AlbumQuery> single = new ArrayList<>();
        for (AlbumQuery query : queries) {
            // Discogs ignores symbols in a search, so "÷" would ask for every album of the artist.
            boolean searchable = !searchWords(query.artist()).isEmpty()
                    && !searchWords(DiscogsNormalizer.coreTitle(query.album())).isEmpty();
            (searchable ? vinyl : single).add(query);
        }
        while (vinyl.size() > 1) askBundle(vinyl, true, onAnswer, anyFormat, single);
        single.addAll(vinyl);
        while (anyFormat.size() > 1) askBundle(anyFormat, false, onAnswer, null, single);
        single.addAll(anyFormat);
        for (AlbumQuery query : single) onAnswer.accept(query, match(query));
    }

    /**
     * Settles the first albums of the queue with one search. A full page can hide albums, so it only proves
     * certain hits; the others are asked again without the albums that filled the page.
     */
    private void askBundle(Deque<AlbumQuery> queue, boolean vinylOnly, BiConsumer<AlbumQuery, Optional<DiscogsMatch>> onAnswer,
                           Deque<AlbumQuery> notFound, List<AlbumQuery> single) throws IOException, InterruptedException {
        List<AlbumQuery> bundle = new ArrayList<>();
        while (bundle.size() < BUNDLE_SIZE && !queue.isEmpty()) bundle.add(queue.removeFirst());
        // Free text would find these words in track lists and credits too, and such rows fill the page.
        SearchPage page = search.find(new SearchRequest(
                anyOf(bundle, query -> isVarious(query.artist()) ? "Various" : query.artist()),
                anyOf(bundle, query -> DiscogsNormalizer.coreTitle(query.album())), null, vinylOnly));

        List<AlbumQuery> open = new ArrayList<>();
        for (AlbumQuery query : bundle) {
            Optional<Album> album = best(query, page, false);
            if (page.truncated()) album = album.filter(found -> isCertain(query, found));
            if (album.isPresent()) {
                onAnswer.accept(query, album.map(found -> vinylOnly ? vinylMatch(found, page.truncated()) : noVinylMatch(found)));
            } else {
                open.add(query);
            }
        }
        if (page.truncated()) {
            (open.size() < bundle.size() ? queue : single).addAll(open);
        } else if (notFound != null) {
            notFound.addAll(open);
        } else {
            for (AlbumQuery query : open) onAnswer.accept(query, Optional.empty());
        }
    }

    /** An album and its title single often share a name, and a full page may show only one of them. */
    private static boolean isCertain(AlbumQuery query, Album album) {
        return album.score() >= CERTAIN && (query.albumType() == null || fitsType(query.albumType(), album));
    }

    private static String anyOf(List<AlbumQuery> bundle, Function<AlbumQuery, String> field) {
        return bundle.stream().map(query -> "(" + searchWords(field.apply(query)) + ")").distinct().collect(Collectors.joining("|"));
    }

    /** Leaves words only: "(", ")" and "|" are operators in a Discogs search. */
    private static String searchWords(String text) {
        return text.replaceAll("[^\\p{L}\\p{N}\\p{M}']+", " ").trim();
    }

    /** Returns a vinyl match, a NO_VINYL match, or empty when Discogs does not list the album. */
    public Optional<DiscogsMatch> match(AlbumQuery query) throws IOException, InterruptedException {
        String artist = query.artist();
        String title = DiscogsNormalizer.coreTitle(query.album());
        String freeText = (isVarious(artist) ? "" : artist + " ") + title;

        SearchPage page = search.find(new SearchRequest(isVarious(artist) ? "Various" : artist, title, null, true));
        Optional<Album> vinyl = best(query, page, true);
        if (vinyl.isPresent()) return Optional.of(vinylMatch(vinyl.get(), page.truncated()));

        SearchPage anyFormat = search.find(new SearchRequest(null, null, freeText, false));
        page = anyFormat.vinylOnly();
        vinyl = best(query, page, false);
        if (vinyl.isEmpty() && anyFormat.truncated()) {
            page = search.find(new SearchRequest(null, null, freeText, true));
            vinyl = best(query, page, false);
        }
        if (vinyl.isPresent()) return Optional.of(vinylMatch(vinyl.get(), page.truncated()));
        return best(query, anyFormat, false).map(DiscogsAlbumMatcher::noVinylMatch);
    }

    private static Optional<Album> best(AlbumQuery query, SearchPage page, boolean artistFiltered) {
        Map<String, Album> albums = new LinkedHashMap<>();
        for (SearchHit hit : page.hits()) {
            double score = score(query, hit, artistFiltered);
            if (score < MIN_TITLE_SCORE * 0.6) continue;
            String key = hit.masterId() == null ? "release:" + hit.id() : "master:" + hit.masterId();
            albums.computeIfAbsent(key, ignored -> new Album(new ArrayList<>())).pressings().add(new Scored(hit, score));
        }
        return albums.values().stream().max(Comparator
                .comparingDouble(Album::score)
                .thenComparing(album -> fitsType(query.albumType(), album))
                .thenComparingLong(Album::owners));
    }

    /** 1.0 means artist and title are the same after folding; 0 rejects the row. */
    static double score(AlbumQuery query, SearchHit hit, boolean artistFiltered) {
        int separator = hit.title().indexOf(" - ");
        if (separator < 0) return 0;
        double title = titleScore(query.album(), hit.title().substring(separator + 3));
        if (title < MIN_TITLE_SCORE) return 0;
        return title * artistScore(query.artist(), hit.title().substring(0, separator), title == EXACT, artistFiltered);
    }

    private static double titleScore(String wanted, String listed) {
        String raw = wanted == null ? "" : wanted.trim();
        // Discogs spells symbol titles out: "÷" is listed as "÷ (Divide)".
        if (!raw.isEmpty() && raw.codePoints().noneMatch(Character::isLetterOrDigit)) {
            return listed.equals(raw) || listed.startsWith(raw + " (") ? EXACT : 0;
        }
        double best = 0;
        String want = DiscogsNormalizer.compareKey(DiscogsNormalizer.coreTitle(wanted));
        // Discogs writes translated titles as "Original = Translation".
        for (String variant : listed.split(" = ")) {
            String have = DiscogsNormalizer.compareKey(DiscogsNormalizer.coreTitle(variant));
            best = Math.max(best, titleKeyScore(want, have));
        }
        return best;
    }

    private static double titleKeyScore(String want, String have) {
        if (want.isEmpty() || have.isEmpty()) return 0;
        if (want.replace(" ", "").equals(have.replace(" ", ""))) return EXACT;
        if (have.startsWith(want + " ") || want.startsWith(have + " ")) return 0.8;
        List<String> left = List.of(want.split(" "));
        List<String> right = List.of(have.split(" "));
        long shared = left.stream().distinct().filter(right::contains).count();
        double overlap = (double) shared / Math.max(left.stream().distinct().count(), right.stream().distinct().count());
        return overlap >= 0.7 ? overlap * 0.9 : 0;
    }

    private static double artistScore(String wanted, String listed, boolean exactTitle, boolean artistFiltered) {
        String want = DiscogsNormalizer.compareKey(wanted);
        String have = DiscogsNormalizer.compareKey(DISCOGS_ARTIST_SUFFIX.matcher(listed).replaceAll(""));
        if (isVarious(wanted)) return have.equals("various") ? EXACT : 0;
        if (want.replace(" ", "").equals(have.replace(" ", ""))) return EXACT;
        if (containsWords(have, want) || containsWords(want, have)) return 0.95;
        // Discogs matched the artist through an alias, or lists the album under "Various".
        if (exactTitle && (artistFiltered || have.equals("various"))) return 0.6;
        return 0;
    }

    private static boolean containsWords(String text, String words) {
        return !words.isEmpty() && (" " + text + " ").contains(" " + words + " ");
    }

    private static boolean isVarious(String artist) {
        String key = DiscogsNormalizer.compareKey(artist);
        return key.equals("various artists") || key.equals("various");
    }

    private static boolean fitsType(String albumType, Album album) {
        if (albumType == null) return false;
        boolean single = album.pressings().stream().map(p -> p.hit().formats())
                .anyMatch(formats -> formats.contains("Single") || formats.contains("EP") || formats.contains("Maxi-Single"));
        return single == "single".equalsIgnoreCase(albumType);
    }

    private static boolean isUnofficial(SearchHit hit) {
        return hit.formats().contains("Unofficial Release");
    }

    private static DiscogsMatch vinylMatch(Album album, boolean capped) {
        SearchHit pressing = album.mostOwned();
        boolean unofficial = isUnofficial(pressing);
        boolean certain = album.score() >= CERTAIN && !unofficial;
        String reason = unofficial
                ? "Discogs lists unofficial vinyl pressings only."
                : certain
                    ? "Artist and album title match a vinyl entry on Discogs."
                    : "The artist or title differs slightly from the Discogs entry. Check it before you buy.";
        String type = !certain ? "LIKELY_MATCH" : pressing.masterId() != null ? "EXACT_MASTER" : "EXACT_RELEASE";
        return new DiscogsMatch(albumUrl(pressing), type, certain ? "HIGH" : "MEDIUM", "DISCOGS_CATALOG", reason, true,
                pressing.id(), pressing.masterId(), album.pressings().size(), capped, null);
    }

    private static DiscogsMatch noVinylMatch(Album album) {
        SearchHit entry = album.mostOwned();
        return new DiscogsMatch(albumUrl(entry), DiscogsMatch.NO_VINYL, album.score() >= CERTAIN ? "HIGH" : "MEDIUM",
                "DISCOGS_CATALOG", "The album is on Discogs, but no vinyl pressing is listed.", false,
                null, entry.masterId(), 0, false, null);
    }

    private static String albumUrl(SearchHit hit) {
        return hit.masterId() == null ? hit.url() : "https://www.discogs.com/master/" + hit.masterId();
    }
}
