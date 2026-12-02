package dev.rafatoba.health_tracker_aws.weight;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * created with the same keys and index as {@code WeightsTable} in {@code template.yaml}; keep them in sync.
 * It includes the key security case: a user cannot see or touch another user's data.
 */
class WeightRepositoryTest {

    private static final String TABLE = "Weights";

    private static AmazonDynamoDBLocal dynamoDbLocal;
    private static WeightRepository repository;

    private final String userA = "user-a-" + UUID.randomUUID();
    private final String userB = "user-b-" + UUID.randomUUID();

    @BeforeAll
    static void startDynamoDb() {
        dynamoDbLocal = DynamoDBEmbedded.create();
        DynamoDbClient client = dynamoDbLocal.dynamoDbClient();
        client.createTable(request -> request
                .tableName(TABLE)
                .attributeDefinitions(
                        attribute("userId"), attribute("id"), attribute("measuredAt"))
                .keySchema(key("userId", KeyType.HASH), key("id", KeyType.RANGE))
                .localSecondaryIndexes(LocalSecondaryIndex.builder()
                        .indexName(WeightRepository.BY_MEASURED_AT)
                        .keySchema(key("userId", KeyType.HASH), key("measuredAt", KeyType.RANGE))
                        .projection(Projection.builder().projectionType(ProjectionType.ALL).build())
                        .build())
                .provisionedThroughput(ProvisionedThroughput.builder()
                        .readCapacityUnits(5L).writeCapacityUnits(5L).build()));
        repository = new WeightRepository(client, TABLE);
    }

    @AfterAll
    static void stopDynamoDb() {
        dynamoDbLocal.shutdown();
    }

    @Test
    void eachUserOnlySeesTheirOwnWeights() {
        String id = repository.create(userA, weight("2026-12-01T07:30:00Z", 82.4, "note"));

        assertEquals(1, repository.list(userA, null, null, 30, null).items().size());
        assertTrue(repository.list(userB, null, null, 30, null).items().isEmpty());
        assertTrue(repository.find(userA, id).isPresent());
        assertTrue(repository.find(userB, id).isEmpty());
    }

    @Test
    void aUserCannotUpdateOrDeleteAnotherUsersWeight() {
        String id = repository.create(userA, weight("2026-12-01T07:30:00Z", 82.4, null));

        Weight tampered = new Weight(id, Instant.parse("2026-12-01T07:30:00Z"), 99.0, null);
        assertThrows(NotFoundException.class, () -> repository.update(userB, id, tampered));
        assertThrows(NotFoundException.class, () -> repository.delete(userB, id));

        assertEquals(82.4, repository.find(userA, id).orElseThrow().weightKg());
        // The failed update must not have created an item for user B (UpdateItem is an upsert by default)
        assertTrue(repository.find(userB, id).isEmpty());
    }

    @Test
    void updateReplacesTheFieldsAndRemovesAnEmptyNote() {
        String id = repository.create(userA, weight("2026-12-01T07:30:00Z", 82.4, "fasting"));

        repository.update(userA, id, new Weight(id, Instant.parse("2026-12-02T07:00:00Z"), 82.0, null));

        Weight updated = repository.find(userA, id).orElseThrow();
        assertEquals(Instant.parse("2026-12-02T07:00:00Z"), updated.measuredAt());
        assertEquals(82.0, updated.weightKg());
        assertNull(updated.note());
    }

    @Test
    void updateAndDeleteOfAMissingIdGiveNotFound() {
        Weight any = weight("2026-12-01T07:30:00Z", 82.4, null);

        assertThrows(NotFoundException.class, () -> repository.update(userA, "missing", any));
        assertThrows(NotFoundException.class, () -> repository.delete(userA, "missing"));
    }

    @Test
    void paginatesNewestFirstWithACursor() {
        repository.create(userA, weight("2026-12-01T07:00:00Z", 81.0, null));
        repository.create(userA, weight("2026-12-02T07:00:00Z", 82.0, null));
        repository.create(userA, weight("2026-12-03T07:00:00Z", 83.0, null));

        PageResponse<Weight> first = repository.list(userA, null, null, 2, null);
        assertEquals(List.of(83.0, 82.0), weights(first));
        assertNotNull(first.nextCursor());

        PageResponse<Weight> second = repository.list(userA, null, null, 2, first.nextCursor());
        assertEquals(List.of(81.0), weights(second));
        assertNull(second.nextCursor());
    }

    @Test
    void ordersByTimeEvenWithFractionsOfASecond() {
        // As text, Instant.toString() would put "07:00:00.500Z" before "07:00:00Z"
        repository.create(userA, weight("2026-12-01T07:00:00Z", 81.0, null));
        repository.create(userA, weight("2026-12-01T07:00:00.500Z", 82.0, null));

        assertEquals(List.of(82.0, 81.0), weights(repository.list(userA, null, null, 30, null)));
    }

    @Test
    void filtersByDateRange() {
        repository.create(userA, weight("2026-11-30T07:00:00Z", 80.0, null));
        repository.create(userA, weight("2026-12-01T07:00:00Z", 81.0, null));
        repository.create(userA, weight("2026-12-02T07:00:00Z", 82.0, null));
        repository.create(userA, weight("2026-12-03T07:00:00Z", 83.0, null));

        Instant from = Instant.parse("2026-12-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-02T23:59:59Z");
        assertEquals(List.of(82.0, 81.0), weights(repository.list(userA, from, to, 30, null)));
        assertEquals(List.of(83.0, 82.0, 81.0), weights(repository.list(userA, from, null, 30, null)));
        assertEquals(List.of(82.0, 81.0, 80.0), weights(repository.list(userA, null, to, 30, null)));
    }

    @Test
    void aCursorCannotBeUsedToReadAnotherUsersData() {
        repository.create(userA, weight("2026-12-01T07:00:00Z", 81.0, null));
        repository.create(userA, weight("2026-12-02T07:00:00Z", 82.0, null));
        String cursorOfA = repository.list(userA, null, null, 1, null).nextCursor();

        assertTrue(repository.list(userB, null, null, 30, cursorOfA).items().isEmpty());
    }

    @Test
    void rejectsAnInvalidCursorAndAnInvertedRange() {
        assertThrows(InvalidRequestException.class, () -> repository.list(userA, null, null, 30, "not-a-cursor"));
        assertThrows(InvalidRequestException.class, () -> repository.list(userA,
                Instant.parse("2026-12-02T00:00:00Z"), Instant.parse("2026-12-01T00:00:00Z"), 30, null));
    }

    private static Weight weight(String measuredAt, double kg, String note) {
        return new Weight(null, Instant.parse(measuredAt), kg, note);
    }

    private static List<Double> weights(PageResponse<Weight> page) {
        return page.items().stream().map(Weight::weightKg).toList();
    }

    private static AttributeDefinition attribute(String name) {
        return AttributeDefinition.builder().attributeName(name).attributeType(ScalarAttributeType.S).build();
    }

    private static KeySchemaElement key(String name, KeyType type) {
        return KeySchemaElement.builder().attributeName(name).keyType(type).build();
    }
}
