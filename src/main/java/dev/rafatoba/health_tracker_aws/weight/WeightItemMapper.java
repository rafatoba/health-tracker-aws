package dev.rafatoba.health_tracker_aws.weight;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;

import dev.rafatoba.health_tracker_aws.common.InvalidRequestException;
import dev.rafatoba.health_tracker_aws.common.PageCursor;
import dev.rafatoba.health_tracker_aws.common.SortableInstant;

import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/**
 * Translation between {@link Weight} and its DynamoDB item ({@code Map<String, AttributeValue>}): attribute
 * names and types, dates as sortable text, keys and pagination cursors. {@link WeightRepository} only
 * decides which requests to send.
 */
final class WeightItemMapper {

    static final String USER_ID = "userId";
    static final String ID = "id";
    static final String MEASURED_AT = "measuredAt";
    static final String WEIGHT_KG = "weightKg";
    static final String NOTE = "note";
    static final String CREATED_AT = "createdAt";
    static final String UPDATED_AT = "updatedAt";

    private WeightItemMapper() {
    }

    /** Primary key of the table: partition key {@code userId}, sort key {@code id}. */
    static Map<String, AttributeValue> key(String uid, String id) {
        return Map.of(USER_ID, s(uid), ID, s(id));
    }

    /** Complete item for a new measurement; {@code createdAt} and {@code updatedAt} are both {@code now}. */
    static Map<String, AttributeValue> toNewItem(String uid, String id, Weight weight, Instant now) {
        Map<String, AttributeValue> item = new HashMap<>(key(uid, id));
        item.put(MEASURED_AT, measuredAt(weight));
        item.put(WEIGHT_KG, weightKg(weight));
        if (weight.note() != null) {
            item.put(NOTE, s(weight.note()));
        }
        item.put(CREATED_AT, s(SortableInstant.format(now)));
        item.put(UPDATED_AT, s(SortableInstant.format(now)));
        return item;
    }

    static Weight fromItem(Map<String, AttributeValue> item) {
        AttributeValue note = item.get(NOTE);
        return new Weight(
                item.get(ID).s(),
                SortableInstant.parse(item.get(MEASURED_AT).s()),
                Double.parseDouble(item.get(WEIGHT_KG).n()),
                note == null ? null : note.s());
    }

    static AttributeValue measuredAt(Weight weight) {
        return s(SortableInstant.format(weight.measuredAt()));
    }

    static AttributeValue weightKg(Weight weight) {
        // Numbers travel as text in the DynamoDB API, whatever their type
        return AttributeValue.fromN(Double.toString(weight.weightKg()));
    }

    static AttributeValue s(String value) {
        return AttributeValue.fromS(value);
    }

    // --- pagination on the byMeasuredAt index ---

    static String cursorOf(Map<String, AttributeValue> lastItem) {
        return new PageCursor(lastItem.get(MEASURED_AT).s(), lastItem.get(ID).s()).encode();
    }

    /**
     * Exclusive start key on the index: a local secondary index needs the table key and the index key.
     * The partition key comes from the caller, never from the cursor.
     */
    static Map<String, AttributeValue> startKey(String uid, String cursor) {
        PageCursor position = PageCursor.decode(cursor);
        try {
            SortableInstant.parse(position.sortKey());
        } catch (DateTimeParseException e) {
            throw new InvalidRequestException("The cursor is not valid");
        }
        return Map.of(USER_ID, s(uid), MEASURED_AT, s(position.sortKey()), ID, s(position.id()));
    }
}
