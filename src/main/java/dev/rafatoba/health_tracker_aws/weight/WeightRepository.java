package dev.rafatoba.health_tracker_aws.weight;

import static dev.rafatoba.health_tracker_aws.weight.WeightItemMapper.ID;
import static dev.rafatoba.health_tracker_aws.weight.WeightItemMapper.MEASURED_AT;
import static dev.rafatoba.health_tracker_aws.weight.WeightItemMapper.NOTE;
import static dev.rafatoba.health_tracker_aws.weight.WeightItemMapper.UPDATED_AT;
import static dev.rafatoba.health_tracker_aws.weight.WeightItemMapper.USER_ID;
import static dev.rafatoba.health_tracker_aws.weight.WeightItemMapper.WEIGHT_KG;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import dev.rafatoba.health_tracker_aws.common.KeyCondition;
import dev.rafatoba.health_tracker_aws.common.ListQuery;
import dev.rafatoba.health_tracker_aws.common.NotFoundException;
import dev.rafatoba.health_tracker_aws.common.PageResponse;
import dev.rafatoba.health_tracker_aws.common.SortableInstant;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.DeleteItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;

/**
 * Weight measurements in DynamoDB, one method per access pattern. It uses the low-level client so every
 * request is visible as it goes to the API; the translation to and from items is in {@link WeightItemMapper}.
 *
 * <p>Isolation between users: every operation takes the {@code uid} and always uses it as the partition
 * key, so no request can reach another user's items.
 */
@Repository
class WeightRepository {

    static final String BY_MEASURED_AT = "byMeasuredAt";

    /** Never overwrite on create; never upsert on update; never succeed silently on delete. */
    private static final String ITEM_EXISTS = "attribute_exists(#id)";
    private static final String ITEM_DOES_NOT_EXIST = "attribute_not_exists(#id)";

    private final DynamoDbClient dynamoDb;
    private final String tableName;

    WeightRepository(DynamoDbClient dynamoDb, @Value("${app.dynamodb.weights-table}") String tableName) {
        this.dynamoDb = dynamoDb;
        this.tableName = tableName;
    }

    /**
     * Newest first, through the {@code byMeasuredAt} index. One extra item is requested to know whether a
     * next page exists.
     */
    PageResponse<Weight> list(String uid, ListQuery query) {
        requireUid(uid);
        KeyCondition condition = KeyCondition.partitionKey(USER_ID, uid)
                .sortKeyBetween(MEASURED_AT, SortableInstant.format(query.from()), SortableInstant.format(query.to()));

        QueryRequest.Builder request = condition.applyTo(QueryRequest.builder())
                .tableName(tableName)
                .indexName(BY_MEASURED_AT)
                .scanIndexForward(false) // descending by measuredAt: newest first
                .limit(query.limit() + 1);
        if (query.cursor() != null) {
            request.exclusiveStartKey(WeightItemMapper.startKey(uid, query.cursor()));
        }

        List<Map<String, AttributeValue>> rows = dynamoDb.query(request.build()).items();
        boolean hasMore = rows.size() > query.limit();
        List<Weight> items = rows.stream().limit(query.limit()).map(WeightItemMapper::fromItem).toList();
        String nextCursor = hasMore ? WeightItemMapper.cursorOf(rows.get(query.limit() - 1)) : null;
        return new PageResponse<>(items, nextCursor);
    }

    Optional<Weight> find(String uid, String id) {
        requireUid(uid);
        GetItemResponse response = dynamoDb.getItem(GetItemRequest.builder()
                .tableName(tableName)
                .key(WeightItemMapper.key(uid, id))
                .build());
        return response.hasItem() ? Optional.of(WeightItemMapper.fromItem(response.item())) : Optional.empty();
    }

    /** Creates the item with a random id and returns that id. */
    String create(String uid, Weight weight) {
        requireUid(uid);
        String id = UUID.randomUUID().toString();
        dynamoDb.putItem(PutItemRequest.builder()
                .tableName(tableName)
                .item(WeightItemMapper.toNewItem(uid, id, weight, Instant.now()))
                .conditionExpression(ITEM_DOES_NOT_EXIST)
                .expressionAttributeNames(Map.of("#id", ID))
                .build());
        return id;
    }

    /** Replaces the editable fields; {@code createdAt} is kept. Throws {@link NotFoundException} if missing. */
    void update(String uid, String id, Weight weight) {
        requireUid(uid);
        Map<String, String> names = Map.of(
                "#id", ID, "#measuredAt", MEASURED_AT, "#weightKg", WEIGHT_KG, "#note", NOTE, "#updatedAt", UPDATED_AT);
        Map<String, AttributeValue> values = new HashMap<>(Map.of(
                ":measuredAt", WeightItemMapper.measuredAt(weight),
                ":weightKg", WeightItemMapper.weightKg(weight),
                ":updatedAt", WeightItemMapper.s(SortableInstant.format(Instant.now()))));
        String update = "SET #measuredAt = :measuredAt, #weightKg = :weightKg, #updatedAt = :updatedAt";
        if (weight.note() != null) {
            update += ", #note = :note";
            values.put(":note", WeightItemMapper.s(weight.note()));
        } else {
            update += " REMOVE #note";
        }

        try {
            dynamoDb.updateItem(UpdateItemRequest.builder()
                    .tableName(tableName)
                    .key(WeightItemMapper.key(uid, id))
                    .updateExpression(update)
                    .conditionExpression(ITEM_EXISTS)
                    .expressionAttributeNames(names)
                    .expressionAttributeValues(values)
                    .build());
        } catch (ConditionalCheckFailedException e) {
            throw notFound(id);
        }
    }

    /** Throws {@link NotFoundException} if missing. */
    void delete(String uid, String id) {
        requireUid(uid);
        try {
            dynamoDb.deleteItem(DeleteItemRequest.builder()
                    .tableName(tableName)
                    .key(WeightItemMapper.key(uid, id))
                    .conditionExpression(ITEM_EXISTS)
                    .expressionAttributeNames(Map.of("#id", ID))
                    .build());
        } catch (ConditionalCheckFailedException e) {
            throw notFound(id);
        }
    }

    private static void requireUid(String uid) {
        if (uid == null || uid.isBlank()) {
            throw new IllegalArgumentException("uid is required");
        }
    }

    private static NotFoundException notFound(String id) {
        return new NotFoundException("Weight measurement not found: " + id);
    }
}
