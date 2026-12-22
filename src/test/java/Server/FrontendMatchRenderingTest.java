package Server;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Three pages share one playlist script. Each page must contain the elements the script looks up. */
class FrontendMatchRenderingTest {

    private static final Path FRONTEND = Path.of("src/main/frontend");
    private static final Pattern LOOKUP = Pattern.compile("byId\\(\"([^\"]+)\"\\)");
    /** Created by script: the summary by playlist.js, the login button by the shared header. */
    private static final List<String> CREATED_BY_SCRIPT = List.of("playlist-summary", "spotify-login-btn");

    @ParameterizedTest
    @ValueSource(strings = {"playlist.html", "playlist-variant4.html", "legacy/hidden/alpha/classic/playlist.html"})
    void playlistPageContainsEveryElementTheScriptUses(String page) throws Exception {
        String html = Files.readString(FRONTEND.resolve(page));
        String scripts = Files.readString(FRONTEND.resolve("dist/playlist.js"))
                + Files.readString(FRONTEND.resolve("dist/playlist/discogs-ui.js"));

        List<String> missing = LOOKUP.matcher(scripts).results()
                .map(match -> match.group(1))
                .distinct()
                .filter(id -> !CREATED_BY_SCRIPT.contains(id))
                .filter(id -> !html.contains("id=\"" + id + "\""))
                .toList();

        assertEquals(List.of(), missing);
    }
}
