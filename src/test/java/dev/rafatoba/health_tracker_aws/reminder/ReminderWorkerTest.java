package dev.rafatoba.health_tracker_aws.reminder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.events.SQSBatchResponse;
import com.amazonaws.services.lambda.runtime.events.SQSEvent;
import com.amazonaws.services.lambda.runtime.events.SQSEvent.SQSMessage;

import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;
import software.amazon.awssdk.services.sns.model.SnsException;

class ReminderWorkerTest {

    private static final Instant NOW = Instant.parse("2026-12-15T09:00:05Z");
    private static final Instant DUE_AT = Instant.parse("2026-12-15T09:00:00Z");
    private static final Reminder SCHEDULED =
            new Reminder("r1", "Cardiólogo", DUE_AT, ReminderStatus.SCHEDULED, null, 1);
    private static final Reminder SENT =
            new Reminder("r1", "Cardiólogo", DUE_AT, ReminderStatus.SENT, NOW, 2);

    private ReminderRepository repository;
    private ReminderNotifier notifier;
    private ReminderWorker worker;
    private Context context;

    @BeforeEach
    void setUp() {
        repository = mock(ReminderRepository.class);
        notifier = mock(ReminderNotifier.class);
        worker = new ReminderWorker(repository, notifier, Clock.fixed(NOW, ZoneOffset.UTC));
        context = mock(Context.class);
        when(context.getLogger()).thenReturn(mock(LambdaLogger.class));
        // By default every reminder is gone: the parsing tests only look at batchItemFailures
        when(repository.find(anyString(), anyString())).thenReturn(Optional.empty());
    }

    // --- parsing ---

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

    // --- sending ---

    @Test
    void missingReminderIsDoneWithoutEmail() {
        assertThat(failedIds(worker.handleRequest(event(r1Message()), context))).isEmpty();

        verify(repository).find("u1", "r1");
        verifyNoInteractions(notifier);
        verify(repository, never()).markSent(anyString(), anyString(), any());
    }

    @Test
    void alreadySentReminderIsDoneWithoutEmail() {
        when(repository.find("u1", "r1")).thenReturn(Optional.of(SENT));

        assertThat(failedIds(worker.handleRequest(event(r1Message()), context))).isEmpty();

        verifyNoInteractions(notifier);
        verify(repository, never()).markSent(anyString(), anyString(), any());
    }

    @Test
    void scheduledReminderIsSentThenMarkedSent() {
        when(repository.find("u1", "r1")).thenReturn(Optional.of(SCHEDULED));
        when(repository.markSent("u1", "r1", NOW)).thenReturn(true);

        assertThat(failedIds(worker.handleRequest(event(r1Message()), context))).isEmpty();

        // Send first, then mark: a failure in between gives a duplicate email, never a lost one
        InOrder order = inOrder(notifier, repository);
        order.verify(notifier).send(SCHEDULED);
        order.verify(repository).markSent("u1", "r1", NOW);
    }

    @Test
    void notifierFailureIsReportedAndNotMarkedSent() {
        when(repository.find("u1", "r1")).thenReturn(Optional.of(SCHEDULED));
        doThrow(SnsException.builder().message("SNS down").build()).when(notifier).send(SCHEDULED);

        assertThat(failedIds(worker.handleRequest(event(r1Message()), context))).containsExactly("m1");

        verify(repository, never()).markSent(anyString(), anyString(), any());
    }

    @Test
    void markSentConditionFailureIsDoneNotReported() {
        when(repository.find("u1", "r1")).thenReturn(Optional.of(SCHEDULED));
        when(repository.markSent("u1", "r1", NOW)).thenReturn(false);

        assertThat(failedIds(worker.handleRequest(event(r1Message()), context))).isEmpty();

        verify(notifier).send(SCHEDULED);
    }

    @Test
    void repositoryFailureIsReportedWithoutStoppingTheBatch() {
        when(repository.find("u1", "r1")).thenThrow(DynamoDbException.builder().message("throttled").build());
        when(repository.find("u2", "r2")).thenReturn(Optional.of(SCHEDULED));
        when(repository.markSent("u2", "r2", NOW)).thenReturn(true);
        SQSEvent event = event(r1Message(), message("m2", """
                {"reminderId": "r2", "userId": "u2"}"""));

        assertThat(failedIds(worker.handleRequest(event, context))).containsExactly("m1");

        verify(notifier).send(SCHEDULED);
        verify(repository).markSent("u2", "r2", NOW);
    }

    private static SQSMessage r1Message() {
        return message("m1", """
                {"reminderId": "r1", "userId": "u1"}""");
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
