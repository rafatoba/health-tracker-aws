package dev.rafatoba.health_tracker_aws.reminder;

import java.time.Instant;

/**
 * @param sentAt when the reminder was sent; null while it is {@link ReminderStatus#SCHEDULED}
 */
public record ReminderResponse(String id, String text, Instant dueAt, ReminderStatus status, Instant sentAt) {

    static ReminderResponse from(Reminder reminder) {
        return new ReminderResponse(
                reminder.id(), reminder.text(), reminder.dueAt(), reminder.status(), reminder.sentAt());
    }
}
