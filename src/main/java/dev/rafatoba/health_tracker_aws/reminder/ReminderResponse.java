package dev.rafatoba.health_tracker_aws.reminder;

import java.time.Instant;

public record ReminderResponse(String id, String text, Instant dueAt, ReminderStatus status) {

    static ReminderResponse from(Reminder reminder) {
        return new ReminderResponse(reminder.id(), reminder.text(), reminder.dueAt(), reminder.status());
    }
}
