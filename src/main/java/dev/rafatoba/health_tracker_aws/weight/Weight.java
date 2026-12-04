package dev.rafatoba.health_tracker_aws.weight;

import java.time.Instant;

/**
 * Weight measurement stored as one item of the Weights table, key {@code (userId, id)}.
 *
 * @param version incremented on every update, for optimistic locking; 0 for a measurement not saved yet
 */
public record Weight(String id, Instant measuredAt, double weightKg, String note, long version) {
}
