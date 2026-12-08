package io.github.b077as.endpointstudio.model;

import java.util.List;

/**
 * One part of a multipart/form-data body.
 *
 * @param kind        {@code text} or {@code file}
 * @param value       the text of a text part
 * @param files       the files of a file part (several files with one key are sent as several parts)
 * @param contentType overrides the part's Content-Type (null = text/plain for text parts without one, guessed for files)
 * @param fileName    overrides the filename sent for a file part
 */
public record MultipartPart(String key, String kind, String value, List<FileRef> files, String contentType, String fileName,
                            Boolean enabled, String description) {

    public MultipartPart {
        key = key == null ? "" : key;
        kind = kind == null ? "text" : kind;
        value = value == null ? "" : value;
        files = files == null ? List.of() : List.copyOf(files);
    }

    public boolean isEnabled() {
        return enabled == null || enabled;
    }

    public boolean isFile() {
        return "file".equals(kind);
    }
}
