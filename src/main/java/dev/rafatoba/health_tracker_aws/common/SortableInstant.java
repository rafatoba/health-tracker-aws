package dev.rafatoba.health_tracker_aws.common;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * Dates stored as DynamoDB strings: ISO-8601 UTC with a fixed number of decimals, so that text order is
 * time order and they can be used as sort keys. {@link Instant#toString()} is not enough: it prints
 * {@code 07:20:00Z} or {@code 07:20:00.5Z}, and {@code "00.5Z" < "00Z"} as text.
 */
public final class SortableInstant {

    private static final DateTimeFormatter FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSX").withZone(ZoneOffset.UTC);

    private SortableInstant() {
    }

    /** Null-safe: {@code null} stays {@code null}. Precision beyond milliseconds is dropped. */
    public static String format(Instant instant) {
        return instant == null ? null : FORMAT.format(instant);
    }

    public static Instant parse(String text) {
        return Instant.parse(text);
    }
}
