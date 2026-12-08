package io.github.b077as.endpointstudio.exec;

import io.github.b077as.endpointstudio.http.body.BodyStore;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The bodies of recent responses, by response id, so the page can fetch more of a long text, a binary preview in chunks, or save the
 * body to a file. Older ones are dropped (and their temporary files deleted) once more than {@code capacity} are held.
 */
public final class ResponseStore {

    /** @param raw the body as received (still compressed), @param decoded after content decoding (may be the same store) */
    public record Entry(BodyStore raw, BodyStore decoded, String mediaType, String fileName) {}

    private final int capacity;
    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>(16, 0.75f, true);

    public ResponseStore(int capacity) {
        this.capacity = capacity;
    }

    public synchronized void put(String id, Entry entry) {
        entries.put(id, entry);
        while (entries.size() > capacity) {
            Map.Entry<String, Entry> eldest = entries.entrySet().iterator().next();
            entries.remove(eldest.getKey());
            close(eldest.getValue());
        }
    }

    public synchronized Entry get(String id) {
        return entries.get(id);
    }

    public synchronized void clear() {
        entries.values().forEach(ResponseStore::close);
        entries.clear();
    }

    private static void close(Entry e) {
        if (e.decoded() != e.raw()) {
            e.decoded().close();
        }
        e.raw().close();
    }
}
