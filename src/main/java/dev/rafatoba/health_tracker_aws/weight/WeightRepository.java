package dev.rafatoba.health_tracker_aws.weight;

import static dev.rafatoba.health_tracker_aws.weight.WeightItemMapper.ID;
import static dev.rafatoba.health_tracker_aws.weight.WeightItemMapper.MEASURED_AT;
import static dev.rafatoba.health_tracker_aws.weight.WeightItemMapper.NOTE;
import static dev.rafatoba.health_tracker_aws.weight.WeightItemMapper.UPDATED_AT;
import static dev.rafatoba.health_tracker_aws.weight.WeightItemMapper.USER_ID;
import static dev.rafatoba.health_tracker_aws.weight.WeightItemMapper.VERSION;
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
import dev.rafatoba.health_tracker_aws.common.PreconditionFailedException;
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
import software.amazon.awssdk.services.dynamodb.model.ReturnValue;
import software.amazon.awssdk.services.dynamodb.model.ReturnValuesOnConditionCheckFailure;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemResponse;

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
    /** Optimistic locking: the item exists and nobody changed it since the client read that version. */
    private static final String ITEM_EXISTS_WITH_VERSION = "attribute_exists(#id) AND #version = :expectedVersion";
    /** Same, for an item from before optimistic locking (no version attribute, read as version 0). */
    private static final String ITEM_EXISTS_UNVERSIONED = "attribute_exists(#id) AND attribute_not_exists(#version)";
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

    /**
     * Creates the item with a random id and returns it as stored (for example, {@code measuredAt} truncated to
     * milliseconds). {@code PutItem} cannot return the new item, so it is read from the exact map written.
     */
    Weight create(String uid, Weight weight) {
        requireUid(uid);
        String id = UUID.randomUUID().toString();
        Map<String, AttributeValue> item = WeightItemMapper.toNewItem(uid, id, weight, Instant.now());
        dynamoDb.putItem(PutItemRequest.builder()
                .tableName(tableName)
                .item(item)
                .conditionExpression(ITEM_DOES_NOT_EXIST)
                .expressionAttributeNames(Map.of("#id", ID))
                .build());
        return WeightItemMapper.fromItem(item);
    }

    /**
     * Replaces the editable fields if the item is still at {@code expectedVersion}, and returns the item as
     * stored after the update, with its new version; {@code createdAt} is kept. It is a single conditional
     * write: DynamoDB checks the version and writes atomically, with no read before.
     *
     * @throws NotFoundException           if the item does not exist (for this user)
     * @throws PreconditionFailedException if it exists but someone changed it since that version
     */
    Weight update(String uid, String id, Weight weight, long expectedVersion) {
        requireUid(uid);
        long newVersion = expectedVersion + 1;
        Map<String, String> names = Map.of(
                "#id", ID, "#measuredAt", MEASURED_AT, "#weightKg", WEIGHT_KG, "#note", NOTE, "#updatedAt", UPDATED_AT,
                "#version", VERSION);
        Map<String, AttributeValue> values = new HashMap<>(Map.of(
                ":measuredAt", WeightItemMapper.measuredAt(weight),
                ":weightKg", WeightItemMapper.weightKg(weight),
                ":updatedAt", WeightItemMapper.s(SortableInstant.format(Instant.now())),
                ":newVersion", WeightItemMapper.n(newVersion)));
        String condition = ITEM_EXISTS_UNVERSIONED;
        if (expectedVersion != WeightItemMapper.UNVERSIONED) {
            condition = ITEM_EXISTS_WITH_VERSION;
            values.put(":expectedVersion", WeightItemMapper.n(expectedVersion));
        }
        String update = "SET #measuredAt = :measuredAt, #weightKg = :weightKg, #updatedAt = :updatedAt,"
                + " #version = :newVersion";
        if (weight.note() != null) {
            update += ", #note = :note";
            values.put(":note", WeightItemMapper.s(weight.note()));
        } else {
            update += " REMOVE #note";
        }

        try {
            UpdateItemResponse response = dynamoDb.updateItem(UpdateItemRequest.builder()
                    .tableName(tableName)
                    .key(WeightItemMapper.key(uid, id))
                    .updateExpression(update)
                    .conditionExpression(condition)
                    .expressionAttributeNames(names)
                    .expressionAttributeValues(values)
                    // If the condition fails, DynamoDB returns the current item (at no extra cost), which tells
                    // "does not exist" (no item) apart from "changed since" (item) without another read
                    .returnValuesOnConditionCheckFailure(ReturnValuesOnConditionCheckFailure.ALL_OLD)
                    // The item as stored after the update; consumes no read capacity
                    .returnValues(ReturnValue.ALL_NEW)
                    .build());
            return WeightItemMapper.fromItem(response.attributes());
        } catch (ConditionalCheckFailedException e) {
            if (e.hasItem()) {
                throw new PreconditionFailedException(
                        "Weight measurement " + id + " was modified: read it again to get the current version");
            }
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
