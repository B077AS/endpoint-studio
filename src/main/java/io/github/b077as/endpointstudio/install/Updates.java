package io.github.b077as.endpointstudio.install;

import io.github.b077as.endpointstudio.UserFacingException;
import io.github.b077as.jpack.Jpack;
import io.github.b077as.jpack.UpdateCheck;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiConsumer;

/**
 * Updating the installed copy through the jpack stub that started it. Nothing here runs by itself: the page asks (a check a little
 * after start-up, or "Check for updates" in Settings), the user decides to download, and the stub swaps the files in once the program
 * has exited ({@link #restartAfterExit()}). Checks are never rate limited: every start-up and every click asks the server.
 *
 * <p>One connection to the stub is kept for the whole run. Progress and "a release is ready" reach the page as events
 * ({@code update.progress}, {@code update.ready}).
 */
public final class Updates {

    private static final System.Logger LOG = System.getLogger(Updates.class.getName());
    private static final String NOT_INSTALLED = "Updates are for the installed copy. This one was started from a build folder.";
    private static final String CANNOT_UPDATE = "This copy cannot update itself: its folder is read-only, or it has no update address.";

    private final Path lastCheckedFile;
    private volatile BiConsumer<String, Object> events = (name, data) -> { };
    private Jpack jpack;
    private volatile String ready;

    /** @param dataDir where the time of the last check is kept ({@code update-check.txt}) */
    public Updates(Path dataDir) {
        this.lastCheckedFile = dataDir.resolve("update-check.txt");
    }

    /** Where progress and readiness are pushed to: the current page. */
    public void sendEventsTo(BiConsumer<String, Object> events) {
        this.events = events;
    }

    public Map<String, Object> status() {
        if (!Jpack.isAvailable()) {
            return Map.of("supported", false, "reason", NOT_INSTALLED);
        }
        try {
            Jpack j = connection();
            if (!j.canUpdate()) {
                return Map.of("supported", false, "version", j.appVersion(), "reason", CANNOT_UPDATE);
            }
            String downloaded = j.downloadedVersion().orElse(ready);
            return Map.of("supported", true, "version", j.appVersion(), "lastChecked", lastChecked(),
                    "downloaded", downloaded == null ? "" : downloaded);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "The jpack stub did not answer: " + e);
            return Map.of("supported", false, "reason", "The update service did not answer.");
        }
    }

    /** Asks whether a newer release is published. */
    public Map<String, Object> check() {
        Jpack j = usable();
        try {
            UpdateCheck result = j.check().get(30, TimeUnit.SECONDS);
            long now = System.currentTimeMillis();
            rememberCheck(now);
            LOG.log(System.Logger.Level.INFO, "Update check: installed " + j.appVersion() + ", latest " + result.version()
                    + " (available=" + result.available() + ")");
            return Map.of("available", result.available(), "version", String.valueOf(result.version()),
                    "size", result.downloadSize(), "downloaded", result.downloaded(), "checkedAt", now);
        } catch (Exception e) {
            throw failure("Could not check for updates", e);
        }
    }

    /** Downloads and verifies the newest release. Blocks until done; progress is pushed as {@code update.progress}. */
    public Map<String, Object> download() {
        Jpack j = usable();
        try {
            Optional<String> version = j.download((received, total) -> events.accept("update.progress", Map.of("received", received, "total", total)))
                    .get(60, TimeUnit.MINUTES);
            version.ifPresent(v -> ready = v);
            return Map.of("version", version.orElse(""));
        } catch (Exception e) {
            throw failure("The update could not be downloaded", e);
        }
    }

    /** Tells the stub to start this program again, with the downloaded release swapped in, once it has exited. */
    public void restartAfterExit() {
        usable().restartAfterExit();
    }

    private long lastChecked() {
        try {
            return Long.parseLong(Files.readString(lastCheckedFile, StandardCharsets.UTF_8).strip());
        } catch (IOException | NumberFormatException e) {
            return 0L;
        }
    }

    private void rememberCheck(long when) {
        try {
            Files.writeString(lastCheckedFile, Long.toString(when), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "Could not remember the time of the update check: " + e);
        }
    }

    private Jpack usable() {
        if (!Jpack.isAvailable()) {
            throw new UserFacingException(NOT_INSTALLED);
        }
        Jpack j = connection();
        if (!j.canUpdate()) {
            throw new UserFacingException(CANNOT_UPDATE);
        }
        return j;
    }

    private synchronized Jpack connection() {
        if (jpack == null) {
            jpack = Jpack.connect();
            jpack.onReady(version -> {
                ready = version;
                events.accept("update.ready", Map.of("version", version));
            });
        }
        return jpack;
    }

    private UserFacingException failure(String what, Exception e) {
        Throwable cause = e instanceof ExecutionException && e.getCause() != null ? e.getCause() : e;
        if (e instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
        LOG.log(System.Logger.Level.WARNING, what + ": " + cause);
        String why = cause instanceof TimeoutException ? "the update server did not answer" : String.valueOf(cause.getMessage());
        return new UserFacingException(what + ": " + why, e);
    }
}
