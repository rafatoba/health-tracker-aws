package dev.rafatoba.health_tracker_aws.reminder;

import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;

import dev.rafatoba.health_tracker_aws.common.InvalidRequestException;
import dev.rafatoba.health_tracker_aws.common.PageCursor;
import dev.rafatoba.health_tracker_aws.common.SortableInstant;

import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/**
 * Translation between {@link Reminder} and its DynamoDB item ({@code Map<String, AttributeValue>}): attribute
 * names and types, dates as sortable text, keys and pagination cursors. {@link ReminderRepository} only
 * decides which requests to send.
 */
final class ReminderItemMapper {

    static final String USER_ID = "userId";
    static final String ID = "id";
    static final String TEXT = "text";
    static final String DUE_AT = "dueAt";
    static final String STATUS = "status";
    /** Only once the worker has sent the reminder. */
    static final String SENT_AT = "sentAt";
    static final String VERSION = "version";
    static final long FIRST_VERSION = 1;

    private ReminderItemMapper() {
    }

    /** Primary key of the table: partition key {@code userId}, sort key {@code id}. */
    static Map<String, AttributeValue> key(String uid, String id) {
        return Map.of(USER_ID, s(uid), ID, s(id));
    }

    /** Complete item for a new reminder, at the first version. */
    static Map<String, AttributeValue> toNewItem(String uid, String id, Reminder reminder) {
        Map<String, AttributeValue> item = new HashMap<>(key(uid, id));
        item.put(TEXT, s(reminder.text()));
        item.put(DUE_AT, s(SortableInstant.format(reminder.dueAt())));
        item.put(STATUS, s(reminder.status().name()));
        item.put(VERSION, n(FIRST_VERSION));
        return item;
    }

    static Reminder fromItem(Map<String, AttributeValue> item) {
        return new Reminder(
                item.get(ID).s(),
                item.get(TEXT).s(),
                SortableInstant.parse(item.get(DUE_AT).s()),
                ReminderStatus.valueOf(item.get(STATUS).s()),
                item.containsKey(SENT_AT) ? SortableInstant.parse(item.get(SENT_AT).s()) : null,
                Long.parseLong(item.get(VERSION).n()));
    }

    static AttributeValue n(long value) {
        return AttributeValue.fromN(Long.toString(value));
    }

    static AttributeValue s(String value) {
        return AttributeValue.fromS(value);
    }

    // --- pagination on the byDueAt index ---

    static String cursorOf(Map<String, AttributeValue> lastItem) {
        return new PageCursor(lastItem.get(DUE_AT).s(), lastItem.get(ID).s()).encode();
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
        return Map.of(USER_ID, s(uid), DUE_AT, s(position.sortKey()), ID, s(position.id()));
    }
}
