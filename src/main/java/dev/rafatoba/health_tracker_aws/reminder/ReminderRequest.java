package dev.rafatoba.health_tracker_aws.reminder;

import java.time.Instant;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Body of POST. {@code dueAt} is accepted with any offset ({@code 2026-12-15T10:00:00+01:00}) and kept as the
 * instant it names; that it is far enough in the future is checked by {@link ReminderService}, which knows
 * the time.
 */
public record ReminderRequest(
        @NotBlank @Size(max = 200) String text,
        @NotNull Instant dueAt) {
}
