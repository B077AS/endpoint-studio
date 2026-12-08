package io.github.b077as.endpointstudio.http.wire;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Lets another thread stop an exchange. A thread blocked reading a socket does not notice an interrupt, so cancelling closes the
 * socket that is in use, which makes the blocked read fail at once.
 */
public final class CancelToken {

    private final List<Closeable> resources = new ArrayList<>();
    private boolean cancelled;
    private String reason = "Cancelled";

    public static CancelToken none() {
        return new CancelToken();
    }

    public synchronized boolean isCancelled() {
        return cancelled;
    }

    public synchronized String reason() {
        return reason;
    }

    /** Closes whatever the exchange is using. Safe to call more than once and from any thread. */
    public void cancel(String why) {
        List<Closeable> toClose;
        synchronized (this) {
            if (cancelled) {
                return;
            }
            cancelled = true;
            reason = why;
            toClose = new ArrayList<>(resources);
            resources.clear();
        }
        for (Closeable c : toClose) {
            try {
                c.close();
            } catch (IOException ignored) {
                // closing is all we wanted
            }
        }
    }

    /** Registers something to close on cancel; closes it at once when already cancelled. */
    void register(Closeable resource) throws IOException {
        boolean already;
        synchronized (this) {
            already = cancelled;
            if (!already) {
                resources.add(resource);
            }
        }
        if (already) {
            resource.close();
        }
    }

    /** Like register, for code outside this package: a failed close on an already cancelled token is ignored. */
    public void registerQuietly(Closeable resource) {
        try {
            register(resource);
        } catch (IOException ignored) {
            // it was being closed anyway
        }
    }

    public void unregisterQuietly(Closeable resource) {
        unregister(resource);
    }

    synchronized void unregister(Closeable resource) {
        resources.remove(resource);
    }
}
