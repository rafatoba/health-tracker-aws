package dev.rafatoba.health_tracker_aws.weight;

import java.time.Instant;

public record WeightResponse(String id, Instant measuredAt, double weightKg, String note) {

    static WeightResponse from(Weight weight) {
        return new WeightResponse(weight.id(), weight.measuredAt(), weight.weightKg(), weight.note());
    }
}
