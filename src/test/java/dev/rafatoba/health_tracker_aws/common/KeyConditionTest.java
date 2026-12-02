package dev.rafatoba.health_tracker_aws.common;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** DynamoDB rejects names or values that the expression does not use, so each case checks all three. */
class KeyConditionTest {

    @Test
    void onlyPartitionKeyWhenThereAreNoBounds() {
        KeyCondition condition = KeyCondition.partitionKey("userId", "u1").sortKeyBetween("measuredAt", null, null);

        assertEquals("#pk = :pk", condition.expression());
        assertEquals(Map.of("#pk", "userId"), condition.names());
        assertEquals(Set.of(":pk"), condition.values().keySet());
    }

    @Test
    void betweenWithBothBounds() {
        KeyCondition condition = KeyCondition.partitionKey("userId", "u1").sortKeyBetween("measuredAt", "a", "b");

        assertEquals("#pk = :pk AND #sk BETWEEN :from AND :to", condition.expression());
        assertEquals(Map.of("#pk", "userId", "#sk", "measuredAt"), condition.names());
        assertEquals(Set.of(":pk", ":from", ":to"), condition.values().keySet());
    }

    @Test
    void lowerBoundOnly() {
        KeyCondition condition = KeyCondition.partitionKey("userId", "u1").sortKeyBetween("measuredAt", "a", null);

        assertEquals("#pk = :pk AND #sk >= :from", condition.expression());
        assertEquals(Set.of(":pk", ":from"), condition.values().keySet());
    }

    @Test
    void upperBoundOnly() {
        KeyCondition condition = KeyCondition.partitionKey("userId", "u1").sortKeyBetween("measuredAt", null, "b");

        assertEquals("#pk = :pk AND #sk <= :to", condition.expression());
        assertEquals(Set.of(":pk", ":to"), condition.values().keySet());
    }
}
