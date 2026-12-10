package dev.rafatoba.health_tracker_aws.reminder;

public enum ReminderStatus {
    /** Saved, with a one-time schedule waiting for {@code dueAt}. Every reminder is created in this status. */
    SCHEDULED,
    /** Delivered by the worker (set in a later slice). */
    SENT
}
