package dev.rafatoba.health_tracker_aws.reminder;

/**
 * Schedules the delivery of a reminder: at its {@code dueAt}, a message
 * {@code {"reminderId": "...", "userId": "..."}} reaches {@code RemindersQueue}, where
 * {@link ReminderWorker} picks it up.
 */
interface ReminderScheduler {

    /**
     * Creates the schedule of a saved reminder.
     *
     * @param uid owner of the reminder, sent in the message so the worker can find the item
     */
    void schedule(String uid, Reminder reminder);

    /** Removes the schedule of a reminder; does nothing if there is none (it already ran, for example). */
    void cancel(String reminderId);
}
