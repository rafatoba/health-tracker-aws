package dev.rafatoba.health_tracker_aws.reminder;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import software.amazon.awssdk.services.scheduler.SchedulerClient;
import software.amazon.awssdk.services.scheduler.model.ActionAfterCompletion;
import software.amazon.awssdk.services.scheduler.model.CreateScheduleRequest;
import software.amazon.awssdk.services.scheduler.model.DeadLetterConfig;
import software.amazon.awssdk.services.scheduler.model.DeleteScheduleRequest;
import software.amazon.awssdk.services.scheduler.model.FlexibleTimeWindow;
import software.amazon.awssdk.services.scheduler.model.FlexibleTimeWindowMode;
import software.amazon.awssdk.services.scheduler.model.ResourceNotFoundException;
import software.amazon.awssdk.services.scheduler.model.RetryPolicy;
import software.amazon.awssdk.services.scheduler.model.Target;

import tools.jackson.databind.json.JsonMapper;

/**
 * One EventBridge Scheduler one-time schedule per reminder, named after the reminder id, in the group
 * {@code SCHEDULER_GROUP}. At {@code dueAt} it sends the message to {@code RemindersQueue} (a templated
 * target: Scheduler calls {@code sqs:SendMessage} itself, with the role {@code SCHEDULER_ROLE_ARN}) and then
 * deletes itself.
 */
@Component
class EventBridgeReminderScheduler implements ReminderScheduler {

    /** The {@code at()} expression takes a local date-time with seconds; the time zone is set apart. */
    static final DateTimeFormatter AT_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss").withZone(ZoneOffset.UTC);
    static final String TIME_ZONE = "UTC";
    /** A delivery that keeps failing for an hour goes to the dead-letter queue: a late reminder is useless. */
    static final int MAX_EVENT_AGE_SECONDS = 3600;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final SchedulerClient scheduler;
    private final String queueArn;
    private final String group;
    private final String roleArn;
    private final String deadLetterQueueArn;

    EventBridgeReminderScheduler(
            SchedulerClient scheduler,
            @Value("${app.reminders.queue-arn}") String queueArn,
            @Value("${app.scheduler.group}") String group,
            @Value("${app.scheduler.role-arn}") String roleArn,
            @Value("${app.scheduler.dlq-arn}") String deadLetterQueueArn) {
        this.scheduler = scheduler;
        this.queueArn = queueArn;
        this.group = group;
        this.roleArn = roleArn;
        this.deadLetterQueueArn = deadLetterQueueArn;
    }

    @Override
    public void schedule(String uid, Reminder reminder) {
        // The body ReminderWorker parses; the record checks that neither field is blank
        String message = JSON.writeValueAsString(new ReminderMessage(reminder.id(), uid));
        scheduler.createSchedule(CreateScheduleRequest.builder()
                .name(reminder.id())
                .groupName(group)
                .scheduleExpression("at(" + AT_FORMAT.format(reminder.dueAt()) + ")")
                .scheduleExpressionTimezone(TIME_ZONE)
                // Exactly at dueAt, not within a window
                .flexibleTimeWindow(FlexibleTimeWindow.builder().mode(FlexibleTimeWindowMode.OFF).build())
                // A one-time schedule is useless after it runs: delete it instead of leaving it to pile up
                .actionAfterCompletion(ActionAfterCompletion.DELETE)
                .target(Target.builder()
                        .arn(queueArn)
                        .roleArn(roleArn)
                        .input(message)
                        .retryPolicy(RetryPolicy.builder().maximumEventAgeInSeconds(MAX_EVENT_AGE_SECONDS).build())
                        .deadLetterConfig(DeadLetterConfig.builder().arn(deadLetterQueueArn).build())
                        .build())
                .build());
    }

    @Override
    public void cancel(String reminderId) {
        try {
            scheduler.deleteSchedule(DeleteScheduleRequest.builder().name(reminderId).groupName(group).build());
        } catch (ResourceNotFoundException e) {
            // The schedule already ran and deleted itself (ActionAfterCompletion.DELETE): nothing to cancel
        }
    }
}
