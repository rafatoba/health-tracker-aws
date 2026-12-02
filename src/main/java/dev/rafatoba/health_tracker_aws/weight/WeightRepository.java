package dev.rafatoba.health_tracker_aws.weight;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import dev.rafatoba.health_tracker_aws.common.InvalidRequestException;
import dev.rafatoba.health_tracker_aws.common.NotFoundException;
import dev.rafatoba.health_tracker_aws.common.PageResponse;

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
 * Weight measurements in DynamoDB, with the low-level client so every request is visible as it goes
 * to the API (key, condition and update expressions, attribute types).
 *
 * <p>Isolation between users: every operation takes the {@code uid} and always uses it as the partition
 * key, so no request can reach another user's items. The cursor carries only the sort keys; the
 * partition key of the continuation always comes from the caller.
 */
@Repository
class WeightRepository {

    static final int MAX_PAGE_SIZE = 100;
    static final String BY_MEASURED_AT = "byMeasuredAt";

    /**
     * Dates are stored as text with a fixed number of decimals, so that text order is time order.
     * {@link Instant#toString()} is not enough: it prints {@code 07:20:00Z} or {@code 07:20:00.5Z}, and
     * {@code "00.5Z" < "00Z"} as text.
     */
    private static final DateTimeFormatter SORTABLE_UTC =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSX").withZone(ZoneOffset.UTC);

    private final DynamoDbClient dynamoDb;
    private final String tableName;

    WeightRepository(DynamoDbClient dynamoDb, @Value("${app.dynamodb.weights-table}") String tableName) {
        this.dynamoDb = dynamoDb;
        this.tableName = tableName;
    }

    /**
     * Newest first, through the {@code byMeasuredAt} index. One extra item is requested to know whether
     * a next page exists; the cursor is the index position of the last item returned.
     */
    PageResponse<Weight> list(String uid, Instant from, Instant to, int limit, String cursor) {
        requireUid(uid);
        int pageSize = Math.min(Math.max(limit, 1), MAX_PAGE_SIZE);
        if (from != null && to != null && from.isAfter(to)) {
            throw new InvalidRequestException("'from' must not be after 'to'");
        }

        Map<String, String> names = new HashMap<>(Map.of("#userId", "userId"));
        Map<String, AttributeValue> values = new HashMap<>(Map.of(":uid", s(uid)));
        String keyCondition = "#userId = :uid";
        if (from != null || to != null) {
            names.put("#measuredAt", "measuredAt");
            if (from != null && to != null) {
                keyCondition += " AND #measuredAt BETWEEN :from AND :to";
            } else if (from != null) {
                keyCondition += " AND #measuredAt >= :from";
            } else {
                keyCondition += " AND #measuredAt <= :to";
            }
            if (from != null) {
                values.put(":from", s(format(from)));
            }
            if (to != null) {
                values.put(":to", s(format(to)));
            }
        }

        QueryRequest.Builder request = QueryRequest.builder()
                .tableName(tableName)
                .indexName(BY_MEASURED_AT)
                .keyConditionExpression(keyCondition)
                .expressionAttributeNames(names)
                .expressionAttributeValues(values)
                .scanIndexForward(false) // descending by measuredAt: newest first
                .limit(pageSize + 1);
        if (cursor != null && !cursor.isBlank()) {
            request.exclusiveStartKey(decodeCursor(uid, cursor));
        }

        List<Map<String, AttributeValue>> rows = dynamoDb.query(request.build()).items();
        boolean hasMore = rows.size() > pageSize;
        List<Weight> items = rows.stream().limit(pageSize).map(WeightRepository::fromItem).toList();
        String nextCursor = hasMore ? encodeCursor(rows.get(pageSize - 1)) : null;
        return new PageResponse<>(items, nextCursor);
    }

    Optional<Weight> find(String uid, String id) {
        requireUid(uid);
        GetItemResponse response = dynamoDb.getItem(GetItemRequest.builder()
                .tableName(tableName)
                .key(key(uid, id))
                .build());
        return response.hasItem() ? Optional.of(fromItem(response.item())) : Optional.empty();
    }

    /** Creates the item with a random id and returns that id. */
    String create(String uid, Weight weight) {
        requireUid(uid);
        String id = UUID.randomUUID().toString();
        String now = format(Instant.now());

        Map<String, AttributeValue> item = new HashMap<>(key(uid, id));
        item.put("measuredAt", s(format(weight.measuredAt())));
        item.put("weightKg", n(weight.weightKg()));
        if (weight.note() != null) {
            item.put("note", s(weight.note()));
        }
        item.put("createdAt", s(now));
        item.put("updatedAt", s(now));

        dynamoDb.putItem(PutItemRequest.builder()
                .tableName(tableName)
                .item(item)
                // Never overwrite an existing item, even in the (practically impossible) case of a repeated UUID
                .conditionExpression("attribute_not_exists(#id)")
                .expressionAttributeNames(Map.of("#id", "id"))
                .build());
        return id;
    }

    /** Replaces the editable fields; {@code createdAt} is kept. Throws {@link NotFoundException} if missing. */
    void update(String uid, String id, Weight weight) {
        requireUid(uid);
        Map<String, String> names = new HashMap<>(Map.of(
                "#id", "id",
                "#measuredAt", "measuredAt",
                "#weightKg", "weightKg",
                "#note", "note",
                "#updatedAt", "updatedAt"));
        Map<String, AttributeValue> values = new HashMap<>(Map.of(
                ":measuredAt", s(format(weight.measuredAt())),
                ":weightKg", n(weight.weightKg()),
                ":updatedAt", s(format(Instant.now()))));
        String update = "SET #measuredAt = :measuredAt, #weightKg = :weightKg, #updatedAt = :updatedAt";
        if (weight.note() != null) {
            update += ", #note = :note";
            values.put(":note", s(weight.note()));
        } else {
            update += " REMOVE #note";
        }

        try {
            dynamoDb.updateItem(UpdateItemRequest.builder()
                    .tableName(tableName)
                    .key(key(uid, id))
                    .updateExpression(update)
                    // Without this condition, UpdateItem would create a new item (an "upsert")
                    .conditionExpression("attribute_exists(#id)")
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
                    .key(key(uid, id))
                    // Without this condition, deleting a missing item would succeed silently
                    .conditionExpression("attribute_exists(#id)")
                    .expressionAttributeNames(Map.of("#id", "id"))
                    .build());
        } catch (ConditionalCheckFailedException e) {
            throw notFound(id);
        }
    }

    // --- mapping between Weight and DynamoDB items ---

    private static Weight fromItem(Map<String, AttributeValue> item) {
        AttributeValue note = item.get("note");
        return new Weight(
                item.get("id").s(),
                Instant.parse(item.get("measuredAt").s()),
                Double.parseDouble(item.get("weightKg").n()),
                note == null ? null : note.s());
    }

    private static Map<String, AttributeValue> key(String uid, String id) {
        return Map.of("userId", s(uid), "id", s(id));
    }

    private static AttributeValue s(String value) {
        return AttributeValue.fromS(value);
    }

    private static AttributeValue n(double value) {
        // Numbers travel as text in the DynamoDB API, whatever their type
        return AttributeValue.fromN(Double.toString(value));
    }

    static String format(Instant instant) {
        return SORTABLE_UTC.format(instant);
    }

    // --- cursor: "measuredAt|id" in URL-safe base64 ---

    private static String encodeCursor(Map<String, AttributeValue> lastItem) {
        String raw = lastItem.get("measuredAt").s() + "|" + lastItem.get("id").s();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * An exclusive start key of a local secondary index has the table key and the index key. The partition
     * key comes from the caller, never from the cursor.
     */
    private static Map<String, AttributeValue> decodeCursor(String uid, String cursor) {
        try {
            String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] parts = raw.split("\\|", 2);
            if (parts.length != 2 || parts[1].isBlank()) {
                throw new IllegalArgumentException("Missing parts");
            }
            Instant.parse(parts[0]); // only checks it is a date
            return Map.of("userId", s(uid), "measuredAt", s(parts[0]), "id", s(parts[1]));
        } catch (IllegalArgumentException | DateTimeParseException e) {
            throw new InvalidRequestException("The cursor is not valid");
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
