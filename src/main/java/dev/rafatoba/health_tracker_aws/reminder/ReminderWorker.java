package dev.rafatoba.health_tracker_aws.reminder;

import java.time.Clock;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.SQSBatchResponse;
import com.amazonaws.services.lambda.runtime.events.SQSEvent;
import com.amazonaws.services.lambda.runtime.events.SQSEvent.SQSMessage;

import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.sns.SnsClient;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lambda handler for {@code RemindersQueue} (see {@code template.yaml}). A plain class, without the Spring
 * context, so it starts fast.
 *
 * <p>For each message it reads the reminder and, if it is still {@link ReminderStatus#SCHEDULED}, sends it
 * ({@link ReminderNotifier}) and then marks it {@link ReminderStatus#SENT}. Delivery is at least once, so
 * the same message can arrive twice: a reminder that no longer exists or is already sent is skipped. It
 * sends first and marks after, so a failure between the two steps gives a duplicate email, never a lost
 * one.
 *
 * <p>Each message is handled on its own: a bad one, or one that fails (DynamoDB, SNS), is logged and its id
 * returned in {@code batchItemFailures} (the event source mapping uses {@code ReportBatchItemFailures}), so
 * only that message goes back to the queue, and to the dead-letter queue after 3 receives. The handler
 * never throws because of a single message, which would make the whole batch be retried.
 */
public class ReminderWorker implements RequestHandler<SQSEvent, SQSBatchResponse> {

    // Created once per execution environment and reused across invocations. Unknown fields are ignored, so
    // producers can add fields without breaking the worker.
    private static final JsonMapper JSON = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private final ReminderRepository repository;
    private final ReminderNotifier notifier;
    private final Clock clock;

    /**
     * Used by Lambda, which creates the handler once per execution environment: clients and configuration
     * are built here once and reused by every invocation. The environment is read only here (never in a
     * static initializer), so tests can build the worker with the other constructor.
     */
    public ReminderWorker() {
        Region region = Region.of(requiredEnv("AWS_REGION"));
        // Lighter than the default Apache client: fewer classes to load, faster cold start
        DynamoDbClient dynamoDb = DynamoDbClient.builder()
                .region(region)
                .httpClient(UrlConnectionHttpClient.create())
                .build();
        SnsClient sns = SnsClient.builder()
                .region(region)
                .httpClient(UrlConnectionHttpClient.create())
                .build();
        this(new ReminderRepository(dynamoDb, requiredEnv("REMINDERS_TABLE")),
                new SnsReminderNotifier(sns, requiredEnv("NOTIFICATIONS_TOPIC_ARN"),
                        ZoneId.of(requiredEnv("DISPLAY_TIME_ZONE"))),
                Clock.systemUTC());
    }

    ReminderWorker(ReminderRepository repository, ReminderNotifier notifier, Clock clock) {
        this.repository = repository;
        this.notifier = notifier;
        this.clock = clock;
    }

    @Override
    public SQSBatchResponse handleRequest(SQSEvent event, Context context) {
        LambdaLogger logger = context.getLogger();
        List<SQSBatchResponse.BatchItemFailure> failures = new ArrayList<>();
        for (SQSMessage message : event.getRecords()) {
            String messageId = message.getMessageId();
            ReminderMessage reminder;
            try {
                reminder = parse(message.getBody());
            } catch (JacksonException | IllegalArgumentException e) {
                logger.log("Invalid reminder message: messageId=%s error=%s".formatted(messageId, e.getMessage()));
                failures.add(new SQSBatchResponse.BatchItemFailure(messageId));
                continue;
            }
            try {
                process(messageId, reminder, logger);
            } catch (RuntimeException e) { // DynamoDB or SNS: retried, and to RemindersDlq after 3 receives
                logger.log("Reminder failed: messageId=%s reminderId=%s userId=%s error=%s".formatted(
                        messageId, reminder.reminderId(), reminder.userId(), e));
                failures.add(new SQSBatchResponse.BatchItemFailure(messageId));
            }
        }
        return new SQSBatchResponse(failures);
    }

    /** Logs ids only, never the reminder text: it may be health data. */
    private void process(String messageId, ReminderMessage message, LambdaLogger logger) {
        String ids = "messageId=%s reminderId=%s userId=%s"
                .formatted(messageId, message.reminderId(), message.userId());
        Reminder reminder = repository.find(message.userId(), message.reminderId()).orElse(null);
        if (reminder == null) { // deleted after it was scheduled
            logger.log("Reminder no longer exists: " + ids);
            return;
        }
        switch (reminder.status()) {
            case SENT -> logger.log("Reminder already sent (duplicate delivery): " + ids);
            case SCHEDULED -> {
                notifier.send(reminder);
                if (repository.markSent(message.userId(), message.reminderId(), clock.instant())) {
                    logger.log("Reminder sent: " + ids);
                } else { // another delivery marked it, or it was deleted, after it was read
                    logger.log("Reminder sent, but it was no longer SCHEDULED when marked as sent: " + ids);
                }
            }
        }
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

    private static String requiredEnv(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing environment variable " + name);
        }
        return value;
    }
}
