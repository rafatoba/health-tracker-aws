package dev.rafatoba.health_tracker_aws.reminder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.events.SQSBatchResponse;
import com.amazonaws.services.lambda.runtime.events.SQSEvent;
import com.amazonaws.services.lambda.runtime.events.SQSEvent.SQSMessage;

class ReminderWorkerTest {

    private final ReminderWorker worker = new ReminderWorker();
    private Context context;

    @BeforeEach
    void setUp() {
        context = mock(Context.class);
        when(context.getLogger()).thenReturn(mock(LambdaLogger.class));
    }

    @Test
    void validBatchReportsNoFailures() {
        SQSEvent event = event(
                message("m1", """
                        {"reminderId": "r1", "userId": "u1"}"""),
                message("m2", """
                        {"reminderId": "r2", "userId": "u2", "extra": "ignored"}"""));

        SQSBatchResponse response = worker.handleRequest(event, context);

        assertThat(response.getBatchItemFailures()).isEmpty();
    }

    @Test
    void badJsonReportsOnlyThatMessage() {
        SQSEvent event = event(
                message("ok-1", """
                        {"reminderId": "r1", "userId": "u1"}"""),
                message("bad-json", "{not json"),
                message("ok-2", """
                        {"reminderId": "r2", "userId": "u2"}"""));

        assertThat(failedIds(worker.handleRequest(event, context))).containsExactly("bad-json");
    }

    @Test
    void missingFieldReportsOnlyThatMessage() {
        SQSEvent event = event(
                message("ok-1", """
                        {"reminderId": "r1", "userId": "u1"}"""),
                message("no-user", """
                        {"reminderId": "r2"}"""));

        assertThat(failedIds(worker.handleRequest(event, context))).containsExactly("no-user");
    }

    @Test
    void blankFieldOrEmptyBodyIsReported() {
        SQSEvent event = event(
                message("blank-reminder", """
                        {"reminderId": " ", "userId": "u1"}"""),
                message("null-body", "null"),
                message("ok", """
                        {"reminderId": "r1", "userId": "u1"}"""));

        assertThat(failedIds(worker.handleRequest(event, context)))
                .containsExactly("blank-reminder", "null-body");
    }

    private static SQSEvent event(SQSMessage... messages) {
        SQSEvent event = new SQSEvent();
        event.setRecords(Arrays.asList(messages));
        return event;
    }

    private static SQSMessage message(String messageId, String body) {
        SQSMessage message = new SQSMessage();
        message.setMessageId(messageId);
        message.setBody(body);
        return message;
    }

    private static List<String> failedIds(SQSBatchResponse response) {
        return response.getBatchItemFailures().stream()
                .map(SQSBatchResponse.BatchItemFailure::getItemIdentifier)
                .toList();
    }
}
