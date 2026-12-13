package dev.rafatoba.health_tracker_aws.reminder;

/**
 * Sends a due reminder to its user. Used by {@link ReminderWorker}; the implementation is
 * {@link SnsReminderNotifier} (an email through SNS).
 */
interface ReminderNotifier {

    /**
     * Sends the reminder. Any exception means it was not sent, so the worker retries the message.
     */
    void send(Reminder reminder);
}
