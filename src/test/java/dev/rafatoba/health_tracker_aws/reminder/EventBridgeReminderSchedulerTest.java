package dev.rafatoba.health_tracker_aws.reminder;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import software.amazon.awssdk.services.scheduler.SchedulerClient;
import software.amazon.awssdk.services.scheduler.model.ActionAfterCompletion;
import software.amazon.awssdk.services.scheduler.model.CreateScheduleRequest;
import software.amazon.awssdk.services.scheduler.model.DeleteScheduleRequest;
import software.amazon.awssdk.services.scheduler.model.FlexibleTimeWindowMode;
import software.amazon.awssdk.services.scheduler.model.InternalServerException;
import software.amazon.awssdk.services.scheduler.model.ResourceNotFoundException;
import software.amazon.awssdk.services.scheduler.model.Target;

import tools.jackson.databind.json.JsonMapper;

/** Checks the requests sent to EventBridge Scheduler, with a mocked client. */
class EventBridgeReminderSchedulerTest {

    private static final String QUEUE_ARN = "arn:aws:sqs:eu-north-1:123456789012:RemindersQueue";
    private static final String GROUP = "stack-reminders";
    private static final String ROLE_ARN = "arn:aws:iam::123456789012:role/SchedulerRole";
    private static final String DLQ_ARN = "arn:aws:sqs:eu-north-1:123456789012:SchedulerDlq";

    private final SchedulerClient client = mock(SchedulerClient.class);
    private final EventBridgeReminderScheduler scheduler =
            new EventBridgeReminderScheduler(client, QUEUE_ARN, GROUP, ROLE_ARN, DLQ_ARN);

    @Test
    void scheduleCreatesAOneTimeScheduleThatSendsTheReminderToTheQueue() {
        Reminder reminder = reminder("r1", "2026-12-15T09:00:00Z");

        scheduler.schedule("user-a", reminder);

        CreateScheduleRequest request = sentRequest();
        assertEquals("r1", request.name());
        assertEquals(GROUP, request.groupName());
        assertEquals("at(2026-12-15T09:00:00)", request.scheduleExpression());
        assertEquals("UTC", request.scheduleExpressionTimezone());
        assertEquals(FlexibleTimeWindowMode.OFF, request.flexibleTimeWindow().mode());
        assertEquals(ActionAfterCompletion.DELETE, request.actionAfterCompletion());

        Target target = request.target();
        assertEquals(QUEUE_ARN, target.arn());
        assertEquals(ROLE_ARN, target.roleArn());
        assertEquals(3600, target.retryPolicy().maximumEventAgeInSeconds());
        assertEquals(DLQ_ARN, target.deadLetterConfig().arn());
        assertEquals(Map.of("reminderId", "r1", "userId", "user-a"),
                JsonMapper.builder().build().readValue(target.input(), Map.class));
    }

    @Test
    void theExpressionIsInUtcWithSecondsPrecision() {
        // 10:00:45.789 at +01:00 is 09:00:45.789 UTC; the expression has no fractions of a second
        Instant dueAt = Instant.parse("2026-12-15T10:00:45.789+01:00");

        scheduler.schedule("user-a", new Reminder("r1", "Take the pill", dueAt, ReminderStatus.SCHEDULED, null, 1));

        assertEquals("at(2026-12-15T09:00:45)", sentRequest().scheduleExpression());
    }

    @Test
    void cancelDeletesTheScheduleOfTheReminder() {
        scheduler.cancel("r1");

        verify(client).deleteSchedule(DeleteScheduleRequest.builder().name("r1").groupName(GROUP).build());
    }

    @Test
    void cancelIgnoresAScheduleThatNoLongerExists() {
        when(client.deleteSchedule(any(DeleteScheduleRequest.class)))
                .thenThrow(ResourceNotFoundException.builder().message("Schedule r1 does not exist").build());

        assertDoesNotThrow(() -> scheduler.cancel("r1"));
    }

    @Test
    void cancelPropagatesOtherErrors() {
        when(client.deleteSchedule(any(DeleteScheduleRequest.class)))
                .thenThrow(InternalServerException.builder().message("Try again").build());

        assertThrows(InternalServerException.class, () -> scheduler.cancel("r1"));
    }

    private CreateScheduleRequest sentRequest() {
        ArgumentCaptor<CreateScheduleRequest> request = ArgumentCaptor.forClass(CreateScheduleRequest.class);
        verify(client).createSchedule(request.capture());
        return request.getValue();
    }

    private static Reminder reminder(String id, String dueAt) {
        return new Reminder(id, "Take the pill", Instant.parse(dueAt), ReminderStatus.SCHEDULED, null, 1);
    }
}
