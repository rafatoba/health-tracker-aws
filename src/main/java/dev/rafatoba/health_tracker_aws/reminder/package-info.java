/**
 * Reminders: {@code /api/v1/reminders}, listed soonest first ({@code dueAt} ascending).
 *
 * <p>Stored in the DynamoDB table {@code REMINDERS_TABLE}: partition key {@code userId}, sort key {@code id}
 * (random UUID), and the local secondary index {@code byDueAt} (same partition key, sort key {@code dueAt}).
 * Each reminder has an EventBridge Scheduler one-time schedule ({@link
 * dev.rafatoba.health_tracker_aws.reminder.EventBridgeReminderScheduler}) that at {@code dueAt} sends a
 * message to the SQS queue {@code RemindersQueue}; {@link dev.rafatoba.health_tracker_aws.reminder.ReminderWorker}
 * consumes it (dead-letter queue {@code RemindersDlq}): it emails each reminder that is still {@code SCHEDULED}
 * through SNS ({@link dev.rafatoba.health_tracker_aws.reminder.SnsReminderNotifier}) and then marks it
 * {@code SENT}.
 */
package dev.rafatoba.health_tracker_aws.reminder;
