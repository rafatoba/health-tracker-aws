package dev.rafatoba.health_tracker_aws.reminder;

import java.util.ArrayList;
import java.util.List;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.SQSBatchResponse;
import com.amazonaws.services.lambda.runtime.events.SQSEvent;
import com.amazonaws.services.lambda.runtime.events.SQSEvent.SQSMessage;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lambda handler for {@code RemindersQueue} (see {@code template.yaml}). A plain class, without the Spring
 * context, so it starts fast.
 *
 * <p>Each message is handled on its own: a bad one is logged and its id returned in
 * {@code batchItemFailures} (the event source mapping uses {@code ReportBatchItemFailures}), so only that
 * message goes back to the queue, and to the dead-letter queue after 3 receives. The handler never throws
 * because of a single message, which would make the whole batch be retried.
 */
public class ReminderWorker implements RequestHandler<SQSEvent, SQSBatchResponse> {

    // Created once per execution environment and reused across invocations. Unknown fields are ignored, so
    // producers can add fields without breaking the worker.
    private static final JsonMapper JSON = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    @Override
    public SQSBatchResponse handleRequest(SQSEvent event, Context context) {
        LambdaLogger logger = context.getLogger();
        List<SQSBatchResponse.BatchItemFailure> failures = new ArrayList<>();
        for (SQSMessage message : event.getRecords()) {
            try {
                ReminderMessage reminder = parse(message.getBody());
                logger.log("Reminder received: messageId=%s reminderId=%s userId=%s"
                        .formatted(message.getMessageId(), reminder.reminderId(), reminder.userId()));
            } catch (JacksonException | IllegalArgumentException e) {
                logger.log("Invalid reminder message: messageId=%s error=%s"
                        .formatted(message.getMessageId(), e.getMessage()));
                failures.add(new SQSBatchResponse.BatchItemFailure(message.getMessageId()));
            }
        }
        return new SQSBatchResponse(failures);
    }

    private static ReminderMessage parse(String body) {
        if (body == null) {
            throw new IllegalArgumentException("body is missing");
        }
        ReminderMessage reminder = JSON.readValue(body, ReminderMessage.class);
        if (reminder == null) { // the body was the JSON literal null
            throw new IllegalArgumentException("body is null");
        }
        return reminder;
    }
}
