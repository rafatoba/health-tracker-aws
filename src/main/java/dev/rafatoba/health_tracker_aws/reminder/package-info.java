/**
 * Reminders: {@link dev.rafatoba.health_tracker_aws.reminder.ReminderWorker} consumes the SQS queue
 * {@code RemindersQueue} (dead-letter queue {@code RemindersDlq}). So far it only validates and logs each
 * message; the reminders resource comes next.
 */
package dev.rafatoba.health_tracker_aws.reminder;
