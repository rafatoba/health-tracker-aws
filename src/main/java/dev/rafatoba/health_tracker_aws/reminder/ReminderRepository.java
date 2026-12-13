package dev.rafatoba.health_tracker_aws.reminder;

import static dev.rafatoba.health_tracker_aws.reminder.ReminderItemMapper.DUE_AT;
import static dev.rafatoba.health_tracker_aws.reminder.ReminderItemMapper.ID;
import static dev.rafatoba.health_tracker_aws.reminder.ReminderItemMapper.SENT_AT;
import static dev.rafatoba.health_tracker_aws.reminder.ReminderItemMapper.STATUS;
import static dev.rafatoba.health_tracker_aws.reminder.ReminderItemMapper.USER_ID;
import static dev.rafatoba.health_tracker_aws.reminder.ReminderItemMapper.VERSION;

import java.time.Instant;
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
 * Reminders in DynamoDB, one method per access pattern, with the low-level client as in
 * {@code WeightRepository}; the translation to and from items is in {@link ReminderItemMapper}.
 *
 * <p>Isolation between users: every operation takes the {@code uid} and always uses it as the partition
 * key, so no request can reach another user's items.
 */
@Repository
class ReminderRepository {

    static final String BY_DUE_AT = "byDueAt";

    /** Never succeed silently on delete. */
    private static final String ITEM_EXISTS = "attribute_exists(#id)";
    /** Never overwrite on create. */
    private static final String ITEM_DOES_NOT_EXIST = "attribute_not_exists(#id)";
    /** Only a reminder that exists and has not been sent yet can be marked as sent. */
    private static final String ITEM_EXISTS_AND_SCHEDULED = "attribute_exists(#id) AND #status = :scheduled";

    private final DynamoDbClient dynamoDb;
    private final String tableName;

    ReminderRepository(DynamoDbClient dynamoDb, @Value("${app.dynamodb.reminders-table}") String tableName) {
        this.dynamoDb = dynamoDb;
        this.tableName = tableName;
    }

    /**
     * Soonest first, through the {@code byDueAt} index. One extra item is requested to know whether a next
     * page exists.
     */
    PageResponse<Reminder> list(String uid, ListQuery query) {
        requireUid(uid);
        KeyCondition condition = KeyCondition.partitionKey(USER_ID, uid)
                .sortKeyBetween(DUE_AT, SortableInstant.format(query.from()), SortableInstant.format(query.to()));

        QueryRequest.Builder request = condition.applyTo(QueryRequest.builder())
                .tableName(tableName)
                .indexName(BY_DUE_AT)
                .scanIndexForward(true) // ascending by dueAt: soonest first
                .limit(query.limit() + 1);
        if (query.cursor() != null) {
            request.exclusiveStartKey(ReminderItemMapper.startKey(uid, query.cursor()));
        }

        List<Map<String, AttributeValue>> rows = dynamoDb.query(request.build()).items();
        boolean hasMore = rows.size() > query.limit();
        List<Reminder> items = rows.stream().limit(query.limit()).map(ReminderItemMapper::fromItem).toList();
        String nextCursor = hasMore ? ReminderItemMapper.cursorOf(rows.get(query.limit() - 1)) : null;
        return new PageResponse<>(items, nextCursor);
    }

    Optional<Reminder> find(String uid, String id) {
        requireUid(uid);
        GetItemResponse response = dynamoDb.getItem(GetItemRequest.builder()
                .tableName(tableName)
                .key(ReminderItemMapper.key(uid, id))
                .build());
        return response.hasItem() ? Optional.of(ReminderItemMapper.fromItem(response.item())) : Optional.empty();
    }

    /**
     * Creates the item with a random id and returns it as stored (for example, {@code dueAt} truncated to
     * milliseconds). {@code PutItem} cannot return the new item, so it is read from the exact map written.
     */
    Reminder create(String uid, Reminder reminder) {
        requireUid(uid);
        String id = UUID.randomUUID().toString();
        Map<String, AttributeValue> item = ReminderItemMapper.toNewItem(uid, id, reminder);
        dynamoDb.putItem(PutItemRequest.builder()
                .tableName(tableName)
                .item(item)
                .conditionExpression(ITEM_DOES_NOT_EXIST)
                .expressionAttributeNames(Map.of("#id", ID))
                .build());
        return ReminderItemMapper.fromItem(item);
    }

    /** Throws {@link NotFoundException} if missing. */
    void delete(String uid, String id) {
        requireUid(uid);
        try {
            dynamoDb.deleteItem(DeleteItemRequest.builder()
                    .tableName(tableName)
                    .key(ReminderItemMapper.key(uid, id))
                    .conditionExpression(ITEM_EXISTS)
                    .expressionAttributeNames(Map.of("#id", ID))
                    .build());
        } catch (ConditionalCheckFailedException e) {
            throw new NotFoundException("Reminder not found: " + id);
        }
    }

    /**
     * Marks a scheduled reminder as sent: one conditional {@code UpdateItem} that sets the status to
     * {@link ReminderStatus#SENT}, sets {@code sentAt} and increments the version.
     *
     * @return false if the condition failed: the reminder no longer exists or is not
     *         {@link ReminderStatus#SCHEDULED} (another delivery of the same message already marked it).
     *         Any other error is thrown.
     */
    boolean markSent(String uid, String id, Instant sentAt) {
        requireUid(uid);
        try {
            dynamoDb.updateItem(UpdateItemRequest.builder()
                    .tableName(tableName)
                    .key(ReminderItemMapper.key(uid, id))
                    .updateExpression("SET #status = :sent, #sentAt = :sentAt, #version = #version + :one")
                    .conditionExpression(ITEM_EXISTS_AND_SCHEDULED)
                    // "status" is a DynamoDB reserved word: every name goes through a placeholder
                    .expressionAttributeNames(Map.of(
                            "#id", ID, "#status", STATUS, "#sentAt", SENT_AT, "#version", VERSION))
                    .expressionAttributeValues(Map.of(
                            ":scheduled", ReminderItemMapper.s(ReminderStatus.SCHEDULED.name()),
                            ":sent", ReminderItemMapper.s(ReminderStatus.SENT.name()),
                            ":sentAt", ReminderItemMapper.s(SortableInstant.format(sentAt)),
                            ":one", ReminderItemMapper.n(1)))
                    .build());
            return true;
        } catch (ConditionalCheckFailedException e) {
            return false;
        }
    }

    private static void requireUid(String uid) {
        if (uid == null || uid.isBlank()) {
            throw new IllegalArgumentException("uid is required");
        }
    }
}
