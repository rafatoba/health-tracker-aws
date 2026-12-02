package dev.rafatoba.health_tracker_aws.common;

import java.time.Instant;

/**
 * Filters and pagination of a list request. The uid is not part of it on purpose: it is the security
 * context and is passed separately to every repository call.
 *
 * @param from   inclusive lower bound of the date the list is ordered by; {@code null} for no bound
 * @param to     inclusive upper bound; {@code null} for no bound
 * @param limit  page size, clamped to 1..{@value #MAX_LIMIT}
 * @param cursor {@code nextCursor} of the previous page; {@code null} for the first page
 */
public record ListQuery(Instant from, Instant to, int limit, String cursor) {

    public static final int MAX_LIMIT = 100;
    public static final int DEFAULT_LIMIT = 30;

    public ListQuery {
        if (from != null && to != null && from.isAfter(to)) {
            throw new InvalidRequestException("'from' must not be after 'to'");
        }
        limit = Math.min(Math.max(limit, 1), MAX_LIMIT);
        if (cursor != null && cursor.isBlank()) {
            cursor = null;
        }
    }

    /** First page, no filters. */
    public static ListQuery firstPage(int limit) {
        return new ListQuery(null, null, limit, null);
    }
}
