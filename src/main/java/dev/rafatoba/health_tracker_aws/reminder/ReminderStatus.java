package dev.rafatoba.health_tracker_aws.reminder;

public enum ReminderStatus {
    /** Saved, with a one-time schedule waiting for {@code dueAt}. Every reminder is created in this status. */
    SCHEDULED,
    /** Sent by email by the worker ({@link ReminderWorker}), which also sets {@code sentAt}. */
    SENT
}
