package io.github.b077as.endpointstudio;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The shipped icon.ico (drawn by tools/AppIcon.java): every size there, and the taskbar sizes on whole pixels. */
class AppIconTest {

    private static final int[] SIZES = {16, 24, 32, 48, 64, 128, 256};
    private static final int TILE = 0x555555;
    private static final int LETTER = 0xffffff;

    private static byte[] ico() throws IOException {
        try (InputStream in = Objects.requireNonNull(App.class.getResourceAsStream("/icon.ico"), "icon.ico is missing")) {
            return in.readAllBytes();
        }
    }

    /** Reads the picture of the entry with this size out of the .ico. */
    private static BufferedImage entry(byte[] ico, int size) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(ico).order(ByteOrder.LITTLE_ENDIAN);
        int count = b.getShort(4);
        for (int i = 0; i < count; i++) {
            int at = 6 + 16 * i;
            int w = ico[at] & 0xFF;
            if ((w == 0 ? 256 : w) == size) {
                return ImageIO.read(new ByteArrayInputStream(ico, b.getInt(at + 12), b.getInt(at + 8)));
            }
        }
        throw new AssertionError("no " + size + " px entry");
    }

    @Test
    void everySizeIsThereAtItsOwnSize() throws IOException {
        byte[] ico = ico();
        assertEquals(SIZES.length, ByteBuffer.wrap(ico).order(ByteOrder.LITTLE_ENDIAN).getShort(4));
        for (int size : SIZES) {
            BufferedImage image = entry(ico, size);
            assertEquals(size, image.getWidth());
            assertEquals(size, image.getHeight());
        }
    }

    @Test
    void neutralTileWhiteLetterTransparentCorners() throws IOException {
        BufferedImage image = entry(ico(), 64);
        assertEquals(0, image.getRGB(0, 0) >>> 24, "rounded corner");
        assertEquals(TILE, image.getRGB(32, 4) & 0xFFFFFF, "the tile above the letter");
        assertEquals(LETTER, image.getRGB(20, 32) & 0xFFFFFF, "the spine of the E");
    }

    /** At taskbar sizes, away from the rounded corners, every pixel is either the tile or the letter: nothing blurred. */
    @Test
    void taskbarSizesHaveNoBlurredPixels() throws IOException {
        byte[] ico = ico();
        for (int size : new int[]{16, 24, 32, 48}) {
            BufferedImage image = entry(ico, size);
            int inset = (int) Math.ceil(size * 6 / 48.0);
            for (int y = inset; y < size - inset; y++) {
                for (int x = inset; x < size - inset; x++) {
                    int rgb = image.getRGB(x, y) & 0xFFFFFF;
                    assertTrue(rgb == LETTER || rgb == TILE, size + " px: pixel " + x + "," + y + " is #" + Integer.toHexString(rgb));
                }
            }
        }
    }
}
