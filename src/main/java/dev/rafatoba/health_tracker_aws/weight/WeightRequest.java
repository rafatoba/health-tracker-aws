package dev.rafatoba.health_tracker_aws.weight;

import java.time.Instant;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Body of POST and PUT. */
public record WeightRequest(
        @NotNull Instant measuredAt,
        @NotNull @DecimalMin("20.0") @DecimalMax("500.0") Double weightKg,
        @Size(max = 500) String note) {
}
