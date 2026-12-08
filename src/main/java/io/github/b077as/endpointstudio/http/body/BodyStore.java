package io.github.b077as.endpointstudio.http.body;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

/**
 * Holds a body: in memory up to a limit, then in a temporary file, so a response of hundreds of megabytes never fills the heap. Written
 * once (an {@link OutputStream}), then read any number of times. {@link #close()} deletes the file.
 */
public final class BodyStore extends OutputStream implements AutoCloseable {

    private final int memoryLimit;
    private ByteArrayOutputStream memory = new ByteArrayOutputStream();
    private Path file;
    private OutputStream fileOut;
    private long size;
    private boolean closedForWriting;

    public BodyStore(int memoryLimit) {
        this.memoryLimit = Math.max(0, memoryLimit);
    }

    public static BodyStore of(byte[] bytes) {
        BodyStore store = new BodyStore(Math.max(bytes.length, 1));
        store.write(bytes, 0, bytes.length);
        store.finish();
        return store;
    }

    @Override
    public synchronized void write(int b) {
        write(new byte[] {(byte) b}, 0, 1);
    }

    @Override
    public synchronized void write(byte[] b, int off, int len) {
        if (closedForWriting) {
            throw new IllegalStateException("The body is complete");
        }
        try {
            if (fileOut == null && memory.size() + (long) len > memoryLimit) {
                file = Files.createTempFile("endpoint-studio-body-", ".bin");
                file.toFile().deleteOnExit();
                fileOut = Files.newOutputStream(file);
                memory.writeTo(fileOut);
                memory = null;
            }
            if (fileOut != null) {
                fileOut.write(b, off, len);
            } else {
                memory.write(b, off, len);
            }
            size += len;
        } catch (IOException e) {
            throw new UncheckedIOException("Could not store the body on disk: " + e.getMessage(), e);
        }
    }

    /** No more bytes will be written. */
    public synchronized void finish() {
        if (closedForWriting) {
            return;
        }
        closedForWriting = true;
        if (fileOut != null) {
            try {
                fileOut.close();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    public synchronized long size() {
        return size;
    }

    public synchronized boolean onDisk() {
        return file != null;
    }

    public synchronized InputStream open() throws IOException {
        finish();
        if (file != null) {
            return Files.newInputStream(file);
        }
        return new ByteArrayInputStream(memory.toByteArray());
    }

    /** All bytes; only for bodies that fit in memory. */
    public synchronized byte[] bytes() throws IOException {
        if (size > Integer.MAX_VALUE - 16) {
            throw new IOException("The body is too large to hold in memory (" + size + " bytes)");
        }
        if (file == null) {
            return memory.toByteArray();
        }
        try (InputStream in = open()) {
            return in.readAllBytes();
        }
    }

    /** Up to {@code max} bytes from {@code offset}. */
    public synchronized byte[] range(long offset, int max) throws IOException {
        if (offset >= size || max <= 0) {
            return new byte[0];
        }
        int n = (int) Math.min(max, size - offset);
        if (file == null) {
            byte[] all = memory.toByteArray();
            return Arrays.copyOfRange(all, (int) offset, (int) offset + n);
        }
        try (InputStream in = open()) {
            in.skipNBytes(offset);
            return in.readNBytes(n);
        }
    }

    /** Copies the whole body to a file (Save as). */
    public synchronized void saveTo(Path target) throws IOException {
        finish();
        if (file != null) {
            Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING);
        } else {
            Files.write(target, memory.toByteArray());
        }
    }

    @Override
    public synchronized void close() {
        closedForWriting = true;
        try {
            if (fileOut != null) {
                fileOut.close();
            }
            if (file != null) {
                Files.deleteIfExists(file);
            }
        } catch (IOException ignored) {
            // a temporary file the system cleans up anyway
        }
        memory = new ByteArrayOutputStream();
        file = null;
        fileOut = null;
        size = 0;
    }
}
