package io.github.b077as.endpointstudio.model;

import java.util.List;

/**
 * A request body. Only the part matching {@code mode} is sent; the others are kept so switching modes back and forth loses nothing.
 *
 * @param mode           none, json, xml, text, html, javascript, form (x-www-form-urlencoded), multipart, binary, graphql
 * @param text           the raw text for json/xml/text/html/javascript
 * @param contentType    overrides the Content-Type the mode implies (e.g. application/vnd.api+json), null for the default
 * @param form           x-www-form-urlencoded fields
 * @param multipart      multipart/form-data parts
 * @param file           the file for binary mode
 * @param graphql        query, variables (JSON text) and operation name
 * @param formSpaceAsPlus how spaces are encoded in form mode: true (default) {@code +}, false {@code %20}
 */
public record Body(String mode, String text, String contentType, List<KeyValue> form, List<MultipartPart> multipart, FileRef file,
                   Graphql graphql, Boolean formSpaceAsPlus) {

    public record Graphql(String query, String variables, String operationName) {}

    public static final Body NONE = new Body("none", "", null, List.of(), List.of(), null, null, null);

    public Body {
        mode = mode == null ? "none" : mode;
        text = text == null ? "" : text;
        form = form == null ? List.of() : List.copyOf(form);
        multipart = multipart == null ? List.of() : List.copyOf(multipart);
    }

    public static Body raw(String mode, String text) {
        return new Body(mode, text, null, List.of(), List.of(), null, null, null);
    }

    public boolean spaceAsPlus() {
        return formSpaceAsPlus == null || formSpaceAsPlus;
    }
}
