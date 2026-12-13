package dev.rafatoba.health_tracker_aws.reminder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.amazonaws.services.dynamodbv2.local.embedded.DynamoDBEmbedded;
import com.amazonaws.services.dynamodbv2.local.shared.access.AmazonDynamoDBLocal;

import dev.rafatoba.health_tracker_aws.common.InvalidRequestException;
import dev.rafatoba.health_tracker_aws.common.ListQuery;
import dev.rafatoba.health_tracker_aws.common.NotFoundException;
import dev.rafatoba.health_tracker_aws.common.PageResponse;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.LocalSecondaryIndex;
import software.amazon.awssdk.services.dynamodb.model.Projection;
import software.amazon.awssdk.services.dynamodb.model.ProjectionType;
import software.amazon.awssdk.services.dynamodb.model.ProvisionedThroughput;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;

/**
 * Integration test against DynamoDB Local running in-process (no Docker, no AWS account). The table is
 * created with the same keys and index as {@code RemindersTable} in {@code template.yaml}; keep them in sync.
 * It includes the key security case: a user cannot see or touch another user's data.
 */
class ReminderRepositoryTest {

    private static final String TABLE = "Reminders";

    private static AmazonDynamoDBLocal dynamoDbLocal;
    private static ReminderRepository repository;

    private final String userA = "user-a-" + UUID.randomUUID();
    private final String userB = "user-b-" + UUID.randomUUID();

    @BeforeAll
    static void startDynamoDb() {
        dynamoDbLocal = DynamoDBEmbedded.create();
        DynamoDbClient client = dynamoDbLocal.dynamoDbClient();
        client.createTable(request -> request
                .tableName(TABLE)
                .attributeDefinitions(attribute("userId"), attribute("id"), attribute("dueAt"))
                .keySchema(key("userId", KeyType.HASH), key("id", KeyType.RANGE))
                .localSecondaryIndexes(LocalSecondaryIndex.builder()
                        .indexName(ReminderRepository.BY_DUE_AT)
                        .keySchema(key("userId", KeyType.HASH), key("dueAt", KeyType.RANGE))
                        .projection(Projection.builder().projectionType(ProjectionType.ALL).build())
                        .build())
                .provisionedThroughput(ProvisionedThroughput.builder()
                        .readCapacityUnits(5L).writeCapacityUnits(5L).build()));
        repository = new ReminderRepository(client, TABLE);
    }

    @AfterAll
    static void stopDynamoDb() {
        dynamoDbLocal.shutdown();
    }

    @Test
    void createFindAndDelete() {
        Reminder created = repository.create(userA, reminder("2026-12-15T09:00:00Z", "Take the pill"));

        assertNotNull(created.id());
        assertEquals(ReminderStatus.SCHEDULED, created.status());
        assertEquals(1, created.version());
        assertEquals(created, repository.find(userA, created.id()).orElseThrow());

        repository.delete(userA, created.id());
        assertTrue(repository.find(userA, created.id()).isEmpty());
    }

    @Test
    void createReturnsTheReminderAsStoredNotAsReceived() {
        // Stored dates keep milliseconds only: the returned reminder must show what DynamoDB has
        Reminder created = repository.create(userA, reminder("2026-12-15T09:00:00.123456Z", "Take the pill"));

        assertEquals(Instant.parse("2026-12-15T09:00:00.123Z"), created.dueAt());
        assertEquals(created, repository.find(userA, created.id()).orElseThrow());
    }

    @Test
    void markSentChangesAScheduledReminderToSent() {
        Reminder created = repository.create(userA, reminder("2026-12-15T09:00:00Z", "Take the pill"));
        assertNull(created.sentAt());
        Instant sentAt = Instant.parse("2026-12-15T09:00:05.123Z");

        assertTrue(repository.markSent(userA, created.id(), sentAt));

        Reminder sent = repository.find(userA, created.id()).orElseThrow();
        assertEquals(ReminderStatus.SENT, sent.status());
        assertEquals(sentAt, sent.sentAt());
        assertEquals(created.version() + 1, sent.version());
        assertEquals(created.text(), sent.text());
        assertEquals(created.dueAt(), sent.dueAt());
    }

    @Test
    void markSentTwiceFailsTheConditionTheSecondTime() {
        String id = repository.create(userA, reminder("2026-12-15T09:00:00Z", "Take the pill")).id();
        Instant first = Instant.parse("2026-12-15T09:00:05Z");
        assertTrue(repository.markSent(userA, id, first));

        assertFalse(repository.markSent(userA, id, Instant.parse("2026-12-15T09:01:00Z")));

        Reminder sent = repository.find(userA, id).orElseThrow();
        assertEquals(first, sent.sentAt());
        assertEquals(2, sent.version());
    }

    @Test
    void markSentOfAMissingReminderFailsTheCondition() {
        assertFalse(repository.markSent(userA, "missing", Instant.parse("2026-12-15T09:00:05Z")));

        // And it creates no item (no upsert)
        assertTrue(repository.find(userA, "missing").isEmpty());
    }

    @Test
    void aUserCannotMarkAnotherUsersReminderAsSent() {
        String id = repository.create(userA, reminder("2026-12-15T09:00:00Z", "Take the pill")).id();

        assertFalse(repository.markSent(userB, id, Instant.parse("2026-12-15T09:00:05Z")));

        assertEquals(ReminderStatus.SCHEDULED, repository.find(userA, id).orElseThrow().status());
    }

    @Test
    void deleteOfAMissingIdGivesNotFound() {
        assertThrows(NotFoundException.class, () -> repository.delete(userA, "missing"));
    }

    @Test
    void eachUserOnlySeesTheirOwnReminders() {
        String id = repository.create(userA, reminder("2026-12-15T09:00:00Z", "Take the pill")).id();

        assertEquals(1, repository.list(userA, ListQuery.firstPage(30)).items().size());
        assertTrue(repository.list(userB, ListQuery.firstPage(30)).items().isEmpty());
        assertTrue(repository.find(userA, id).isPresent());
        assertTrue(repository.find(userB, id).isEmpty());
    }

    @Test
    void aUserCannotDeleteAnotherUsersReminder() {
        String id = repository.create(userA, reminder("2026-12-15T09:00:00Z", "Take the pill")).id();

        assertThrows(NotFoundException.class, () -> repository.delete(userB, id));

        assertTrue(repository.find(userA, id).isPresent());
    }

    @Test
    void paginatesSoonestFirstWithACursor() {
        repository.create(userA, reminder("2026-12-17T09:00:00Z", "third"));
        repository.create(userA, reminder("2026-12-15T09:00:00Z", "first"));
        repository.create(userA, reminder("2026-12-16T09:00:00Z", "second"));

        PageResponse<Reminder> first = repository.list(userA, ListQuery.firstPage(2));
        assertEquals(List.of("first", "second"), texts(first));
        assertNotNull(first.nextCursor());

        PageResponse<Reminder> second = repository.list(userA, new ListQuery(null, null, 2, first.nextCursor()));
        assertEquals(List.of("third"), texts(second));
        assertNull(second.nextCursor());
    }

    @Test
    void ordersByTimeEvenWithFractionsOfASecond() {
        // As text, Instant.toString() would put "09:00:00.500Z" before "09:00:00Z"
        repository.create(userA, reminder("2026-12-15T09:00:00.500Z", "later"));
        repository.create(userA, reminder("2026-12-15T09:00:00Z", "sooner"));

        assertEquals(List.of("sooner", "later"), texts(repository.list(userA, ListQuery.firstPage(30))));
    }

    @Test
    void filtersByDueDateRange() {
        repository.create(userA, reminder("2026-12-14T09:00:00Z", "14"));
        repository.create(userA, reminder("2026-12-15T09:00:00Z", "15"));
        repository.create(userA, reminder("2026-12-16T09:00:00Z", "16"));

        Instant from = Instant.parse("2026-12-15T00:00:00Z");
        Instant to = Instant.parse("2026-12-15T23:59:59Z");
        assertEquals(List.of("15"), texts(repository.list(userA, new ListQuery(from, to, 30, null))));
        assertEquals(List.of("15", "16"), texts(repository.list(userA, new ListQuery(from, null, 30, null))));
    }

    @Test
    void aCursorCannotBeUsedToReadAnotherUsersData() {
        repository.create(userA, reminder("2026-12-15T09:00:00Z", "first"));
        repository.create(userA, reminder("2026-12-16T09:00:00Z", "second"));
        String cursorOfA = repository.list(userA, ListQuery.firstPage(1)).nextCursor();

        assertTrue(repository.list(userB, new ListQuery(null, null, 30, cursorOfA)).items().isEmpty());
    }

    @Test
    void rejectsAnInvalidCursor() {
        assertThrows(InvalidRequestException.class,
                () -> repository.list(userA, new ListQuery(null, null, 30, "not-a-cursor")));
    }

    private static Reminder reminder(String dueAt, String text) {
        return new Reminder(null, text, Instant.parse(dueAt), ReminderStatus.SCHEDULED, null, 0);
    }

    private static List<String> texts(PageResponse<Reminder> page) {
        return page.items().stream().map(Reminder::text).toList();
    }

    private static AttributeDefinition attribute(String name) {
        return AttributeDefinition.builder().attributeName(name).attributeType(ScalarAttributeType.S).build();
    }

    private static KeySchemaElement key(String name, KeyType type) {
        return KeySchemaElement.builder().attributeName(name).keyType(type).build();
    }
}
