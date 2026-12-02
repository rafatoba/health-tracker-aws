package dev.rafatoba.health_tracker_aws.common;

import java.util.List;

/**
 * Page of results with cursor-based pagination.
 *
 * @param items      elements of this page, in the order of the resource (newest first for measurements)
 * @param nextCursor value to send as {@code cursor} to request the next page; {@code null} if there are no more
 */
public record PageResponse<T>(List<T> items, String nextCursor) {
}
