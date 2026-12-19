package io.github.b077as.endpointstudio.install;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ReleaseNotesTest {

    @Test
    void keepsPublishedReleasesAndStripsTheV() {
        String json = """
                [{"tag_name":"v0.5.0","published_at":"2026-12-18T10:00:00Z","body":"## Added\\n- one","html_url":"https://x/0.5.0","draft":false,"prerelease":false},
                 {"tag_name":"v0.5.1-rc1","published_at":"2026-12-19T10:00:00Z","body":"","html_url":"u","draft":false,"prerelease":true},
                 {"tag_name":"v0.6.0","published_at":null,"body":null,"html_url":"u","draft":true,"prerelease":false},
                 {"tag_name":"0.4.2","published_at":"2026-12-02T10:00:00Z","body":null,"html_url":"https://x/0.4.2"}]
                """;
        List<Map<String, String>> releases = ReleaseNotes.parse(json);
        assertEquals(2, releases.size());
        assertEquals("0.5.0", releases.get(0).get("version"));
        assertEquals("## Added\n- one", releases.get(0).get("body"));
        assertEquals("0.4.2", releases.get(1).get("version"));
        assertEquals("", releases.get(1).get("body"));
    }
}
