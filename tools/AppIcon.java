// Draws the app icon: run  java tools/AppIcon.java  from the project folder to rewrite src/main/resources/icon.ico and icon.png.
// A dev tool, not part of the app (house rule: scripts are Node or single-file Java); the app just loads icon.ico.

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Area;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * The app icon, logo option C "Bracket" (canvas page "Logo · round 3"): a white capital E on a neutral grey tile, whose outside is
 * a square bracket and whose middle arm floats free of the spine. The grey (#555555, no tint, like the Graphite theme) was picked to
 * stand out on both a dark and a light taskbar: darker greys vanish on a dark one. It does not follow the accent.
 * <p>
 * 16, 24, 32 and 48 px are drawn on whole pixels from {@link #SMALL} (no blurred edges in the taskbar); bigger sizes are drawn from
 * the 48-unit master in {@code .github/assets/logo.svg}. {@code main} writes {@code icon.ico} and {@code icon.png}; the review
 * folder (second argument) gets one PNG per size.
 */
public final class AppIcon {

    static final int[] SIZES = {16, 24, 32, 48, 64, 128, 256};

    /** The tile: a neutral grey. */
    static final int TILE = 0x555555;
    static final int LETTER = 0xffffff;

    /**
     * The E at small sizes, in whole pixels: {letter left, top, width, height, stroke, middle arm start, middle arm end}.
     * The middle arm is centred on the letter, starts a gap after the spine and stops short of the outer arms.
     */
    private static final Map<Integer, int[]> SMALL = Map.of(
            16, new int[]{4, 3, 8, 10, 2, 7, 11},
            24, new int[]{6, 4, 12, 15, 3, 11, 16},
            32, new int[]{8, 6, 16, 20, 4, 15, 22},
            48, new int[]{13, 10, 22, 28, 6, 22, 32});

    private AppIcon() {
    }

    /** @return an .ico holding the icon at 16, 24, 32, 48, 64, 128 and 256 px, each as PNG */
    public static byte[] ico() {
        byte[][] pngs = new byte[SIZES.length][];
        for (int i = 0; i < SIZES.length; i++) {
            pngs[i] = png(draw(SIZES[i]));
        }
        int offset = 6 + 16 * SIZES.length;
        int total = offset;
        for (byte[] png : pngs) {
            total += png.length;
        }
        ByteBuffer out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        out.putShort((short) 0).putShort((short) 1).putShort((short) SIZES.length);
        for (int i = 0; i < SIZES.length; i++) {
            int size = SIZES[i];
            out.put((byte) (size == 256 ? 0 : size)).put((byte) (size == 256 ? 0 : size));
            out.put((byte) 0).put((byte) 0).putShort((short) 1).putShort((short) 32);
            out.putInt(pngs[i].length).putInt(offset);
            offset += pngs[i].length;
        }
        for (byte[] png : pngs) {
            out.put(png);
        }
        return out.array();
    }

    static BufferedImage draw(int px) {
        BufferedImage image = new BufferedImage(px, px, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            double radius = px * 6 / 48.0; // 12.5 %: square-ish, like the app's controls
            g.setColor(new Color(TILE));
            g.fill(new RoundRectangle2D.Double(0, 0, px, px, radius * 2, radius * 2));
            g.setColor(new Color(LETTER));
            int[] s = SMALL.get(px);
            if (s != null) {
                // whole pixels, square corners: antialiasing has nothing to blur
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
                int x = s[0], y = s[1], w = s[2], h = s[3], t = s[4];
                g.fillRect(x, y, t, h);                      // spine
                g.fillRect(x, y, w, t);                      // top arm
                g.fillRect(x, y + h - t, w, t);              // bottom arm
                g.fillRect(s[5], y + (h - t) / 2, s[6] - s[5], t); // middle arm, free of the spine
            } else {
                g.fill(master(px / 48.0));
            }
        } finally {
            g.dispose();
        }
        return image;
    }

    /** The 48-unit master (the same as the SVG): spine and arms with 1-unit corners, the middle arm apart from the spine. */
    static Area master(double scale) {
        Area e = new Area();
        e.add(round(10, 6, 8, 36, scale));
        e.add(round(10, 6, 28, 7.5, scale));
        e.add(round(10, 34.5, 28, 7.5, scale));
        e.add(round(21.5, 20.25, 12.5, 7.5, scale));
        return e;
    }

    private static Area round(double x, double y, double w, double h, double scale) {
        return new Area(new RoundRectangle2D.Double(x * scale, y * scale, w * scale, h * scale, 2 * scale, 2 * scale));
    }

    /** The bounds of the letter in a small icon, for tests. */
    static Rectangle2D letterBounds(int px) {
        int[] s = SMALL.get(px);
        return s == null ? null : new Rectangle2D.Double(s[0], s[1], s[2], s[3]);
    }

    private static byte[] png(BufferedImage image) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Writes {@code icon.ico} and {@code icon.png} (256 px) into the folder given, plus one PNG per size for review if a second folder is given. */
    public static void main(String[] args) throws IOException {
        Path dir = Path.of(args.length > 0 ? args[0] : "src/main/resources");
        Files.createDirectories(dir);
        Files.write(dir.resolve("icon.ico"), ico());
        Files.write(dir.resolve("icon.png"), png(draw(256)));
        // the AppImage icon (jpack takes src/jpack/icon.png) and the README logo are the same picture
        Path jpack = Path.of("src/jpack");
        if (Files.isDirectory(jpack)) {
            Files.write(jpack.resolve("icon.png"), png(draw(256)));
        }
        Path assets = Path.of(".github/assets");
        if (Files.isDirectory(assets)) {
            Files.write(assets.resolve("icon.png"), png(draw(256)));
        }
        if (args.length > 1) {
            Path review = Path.of(args[1]);
            Files.createDirectories(review);
            for (int size : SIZES) {
                Files.write(review.resolve("icon-" + size + ".png"), png(draw(size)));
            }
        }
    }
}
