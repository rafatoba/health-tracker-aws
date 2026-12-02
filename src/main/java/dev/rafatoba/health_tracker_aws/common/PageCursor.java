package dev.rafatoba.health_tracker_aws.common;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Opaque pagination cursor: the position of the last item of a page in an index, as
 * {@code sortKey|id} in URL-safe base64. It never contains the partition key: the continuation always uses
 * the caller's uid, so a cursor cannot be used to read another user's data.
 */
public record PageCursor(String sortKey, String id) {

    public String encode() {
        String raw = sortKey + "|" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /** Throws {@link InvalidRequestException} if the text is not a cursor produced by {@link #encode()}. */
    public static PageCursor decode(String cursor) {
        try {
            String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] parts = raw.split("\\|", 2);
            if (parts.length == 2 && !parts[0].isBlank() && !parts[1].isBlank()) {
                return new PageCursor(parts[0], parts[1]);
            }
        } catch (IllegalArgumentException e) {
            // not base64: falls through to the error below
        }
        throw new InvalidRequestException("The cursor is not valid");
    }
}
