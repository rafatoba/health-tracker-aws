package dev.rafatoba.health_tracker_aws.weight;

import java.time.Instant;

/** Weight measurement stored as one item of the Weights table, key {@code (userId, id)}. */
public record Weight(String id, Instant measuredAt, double weightKg, String note) {
}
