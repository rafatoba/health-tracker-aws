package dev.rafatoba.health_tracker_aws.reminder;

import java.time.Instant;

/**
 * Reminder stored as one item of the Reminders table, key {@code (userId, id)}. Its id is also the name of
 * its EventBridge Scheduler schedule.
 *
 * @param dueAt   when the schedule sends the reminder to the queue (UTC)
 * @param version for optimistic locking, as for weights; 0 for a reminder not saved yet
 */
public record Reminder(String id, String text, Instant dueAt, ReminderStatus status, long version) {
}
