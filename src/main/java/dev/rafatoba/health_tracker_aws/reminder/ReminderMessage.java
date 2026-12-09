package dev.rafatoba.health_tracker_aws.reminder;

/**
 * Body of a message on the reminders queue: {@code {"reminderId": "...", "userId": "..."}}.
 */
record ReminderMessage(String reminderId, String userId) {

    /**
     * Fails if a field is missing or blank, so a bad message is reported instead of processed.
     */
    ReminderMessage {
        if (reminderId == null || reminderId.isBlank()) {
            throw new IllegalArgumentException("reminderId is missing");
        }
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("userId is missing");
        }
    }
}
