package io.github.b077as.endpointstudio;

import io.github.b077as.endpointstudio.settings.Settings;
import io.github.b077as.jolt.Placeholder;
import io.github.b077as.jolt.Placeholder.Block;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The start-up placeholder: only once the theme is known, in the page's colours, at the page's sizes. */
class SkeletonTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private static Settings saved(String scheme, int sidebarWidth) {
        Settings d = Settings.defaults();
        return d.withTheme("system", "none", scheme, 0x131313, 0xEDEDED).withLayout(sidebarWidth, 50);
    }

    @Test
    void noPlaceholderBeforeTheThemeIsKnown() {
        assertNull(Skeleton.of(Settings.defaults(), TIMEOUT));
    }

    @Test
    void darkAndLightUseTheirPalettes() {
        assertEquals(0x161616, Skeleton.of(saved("dark", 300), TIMEOUT).backgroundRgb());
        assertEquals(0xFFFFFF, Skeleton.of(saved("light", 300), TIMEOUT).backgroundRgb());
    }

    @Test
    void mirrorsTheShellsGeometry() {
        Placeholder p = Skeleton.of(saved("dark", 333), TIMEOUT);
        assertEquals(TIMEOUT, p.revealTimeout());
        List<Block> blocks = p.blocks();
        Block topBar = blocks.get(0);
        assertEquals(0, topBar.left());
        assertEquals(0, topBar.right());
        assertEquals(40, topBar.height());
        Block search = blocks.get(2);
        assertNull(search.left(), "the search field is centred");
        assertNull(search.right());
        assertEquals(420, search.width());
        assertEquals(6, search.top());
        Block sidebar = blocks.get(4);
        assertEquals(41, sidebar.top());
        assertEquals(0, sidebar.bottom());
        assertEquals(333, sidebar.width());
        Block splitter = blocks.get(5);
        assertEquals(333, splitter.left());
        assertEquals(1, splitter.width());
    }

    @Test
    void sidebarWidthIsClampedLikeThePage() {
        assertEquals(240, Skeleton.of(saved("dark", 10), TIMEOUT).blocks().get(4).width());
        assertEquals(520, Skeleton.of(saved("dark", 5000), TIMEOUT).blocks().get(4).width());
    }

    @Test
    void sidebarRowsStayInsideTheSidebar() {
        for (Block b : Skeleton.of(saved("light", 240), TIMEOUT).blocks().subList(6, 11)) {
            assertTrue(b.left() + b.width() < 240, "row ends at " + (b.left() + b.width()));
        }
    }

    /** The colours are copied from tokens.css: a change there must come here too. */
    @Test
    void paletteMatchesTokensCss() throws IOException {
        String css = Files.readString(Path.of("frontend/src/styles/tokens.css"));
        int dark = css.indexOf(":root[data-theme='dark']");
        assertTrue(dark > 0, "dark theme block not found");
        check(Skeleton.Palette.PAPER, css.substring(0, dark));
        check(Skeleton.Palette.GRAPHITE, css.substring(dark));
    }

    private static void check(Skeleton.Palette p, String block) {
        assertEquals(token(block, "bg"), p.bg(), "--bg");
        assertEquals(token(block, "bg-side"), p.side(), "--bg-side");
        assertEquals(token(block, "border"), p.border(), "--border");
        assertEquals(token(block, "border-strong"), p.borderStrong(), "--border-strong");
        assertEquals(token(block, "bg-field"), p.field(), "--bg-field");
    }

    private static int token(String block, String name) {
        Matcher m = Pattern.compile("--" + Pattern.quote(name) + ":\\s*#([0-9a-fA-F]{6});").matcher(block);
        assertTrue(m.find(), "--" + name + " not found");
        return Integer.parseInt(m.group(1), 16);
    }
}
