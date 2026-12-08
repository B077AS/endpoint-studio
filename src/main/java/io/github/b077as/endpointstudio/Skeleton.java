package io.github.b077as.endpointstudio;

import io.github.b077as.endpointstudio.settings.Settings;
import io.github.b077as.jolt.Placeholder;
import io.github.b077as.jolt.Placeholder.Block;

import java.time.Duration;

/**
 * What the main window shows while the web view starts (Jolt's {@link Placeholder}, drawn by the operating system): the shell's
 * frame, so the window is on screen a fraction of a second after launch and the page then fills in the same places.
 *
 * <p>Mirrors the fixed geometry of {@code App.vue}, {@code TopBar.vue}, {@code Sidebar.vue} and {@code Splitter.vue}: a 40px top bar
 * on {@code --bg-side} with a 1px {@code --border} under it, the search field ({@code min(420px, 40vw)} x 28px, centred), the sidebar
 * at the saved width and the 1px splitter. The colours are the tokens of {@code tokens.css}; change them together. The request area
 * stays empty: whether it holds a request or the welcome screen is only known once the page has read the database.
 */
final class Skeleton {

    static final int TOP_BAR = 40;
    static final int SEARCH_WIDTH = 420;
    static final int SEARCH_HEIGHT = 28;
    static final int SIDEBAR_MIN = 240;
    static final int SIDEBAR_MAX = 520;

    /** The colours of one theme, from {@code tokens.css}. */
    record Palette(int bg, int side, int border, int borderStrong, int field, int line) {
        static final Palette GRAPHITE = new Palette(0x161616, 0x131313, 0x2A2A2A, 0x3B3B3B, 0x1C1C1C, 0x222222);
        static final Palette PAPER = new Palette(0xFFFFFF, 0xFAFAF9, 0xE7E5E4, 0xD6D3D1, 0xFFFFFF, 0xEBE9E6);
    }

    private Skeleton() {}

    /**
     * The placeholder for these settings, or {@code null} on the first run: the theme is not known before the page has looked at the
     * system's preference once, and a light skeleton before a dark page (or the reverse) would be a worse flash than none.
     */
    static Placeholder of(Settings s, Duration revealTimeout) {
        if (s.scheme() == null) {
            return null;
        }
        Palette p = "dark".equals(s.scheme()) ? Palette.GRAPHITE : Palette.PAPER;
        int sidebar = Math.clamp(s.sidebarWidth(), SIDEBAR_MIN, SIDEBAR_MAX);
        int body = TOP_BAR + 1;
        int fieldTop = (TOP_BAR - SEARCH_HEIGHT) / 2;
        Placeholder skeleton = Placeholder.create()
                .withBackgroundColor(p.bg())
                .withRevealTimeout(revealTimeout)
                // top bar, its bottom border, and the search field (border then fill: a block has no outline)
                .withBlock(Block.of(p.side()).left(0).top(0).right(0).height(TOP_BAR))
                .withBlock(Block.of(p.border()).left(0).top(TOP_BAR).right(0).height(1))
                .withBlock(Block.of(p.borderStrong()).top(fieldTop).width(SEARCH_WIDTH).height(SEARCH_HEIGHT).radius(4))
                .withBlock(Block.of(p.field()).top(fieldTop + 1).width(SEARCH_WIDTH - 2).height(SEARCH_HEIGHT - 2).radius(3))
                // sidebar and the splitter beside it
                .withBlock(Block.of(p.side()).left(0).top(body).bottom(0).width(sidebar))
                .withBlock(Block.of(p.border()).left(sidebar).top(body).bottom(0).width(1));
        // a few rows in the sidebar, shorter than it so they read as text
        int[] widths = {64, 150, 120, 170, 96};
        int y = body + 14;
        for (int i = 0; i < widths.length; i++) {
            int w = Math.min(widths[i], sidebar - 40);
            skeleton = skeleton.withBlock(Block.at(12, y, w, i == 0 ? 8 : 10, p.line()).radius(2));
            y += i == 0 ? 26 : 30;
        }
        return skeleton;
    }
}
