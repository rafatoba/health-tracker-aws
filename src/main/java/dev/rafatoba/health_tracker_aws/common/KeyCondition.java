package dev.rafatoba.health_tracker_aws.common;

import java.util.HashMap;
import java.util.Map;

import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;

/**
 * Key condition of a DynamoDB {@code Query}, built together with its attribute names and values.
 *
 * <p>DynamoDB requires the three to match exactly: a placeholder without a value, or a name or value that
 * the expression does not use, is a {@code ValidationException} at runtime. Building them in one place
 * keeps them consistent.
 *
 * <pre>{@code
 * KeyCondition.partitionKey("userId", uid).sortKeyBetween("measuredAt", from, to).applyTo(request);
 * }</pre>
 */
public final class KeyCondition {

    private final StringBuilder expression = new StringBuilder();
    private final Map<String, String> names = new HashMap<>();
    private final Map<String, AttributeValue> values = new HashMap<>();

    private KeyCondition() {
    }

    /** Equality on the partition key, mandatory in every query. */
    public static KeyCondition partitionKey(String attribute, String value) {
        KeyCondition condition = new KeyCondition();
        condition.names.put("#pk", attribute);
        condition.values.put(":pk", AttributeValue.fromS(value));
        condition.expression.append("#pk = :pk");
        return condition;
    }

    /**
     * Inclusive range on the sort key; either bound may be {@code null}. With both {@code null} the query
     * returns the whole partition, and the sort attribute is left out of the expression.
     */
    public KeyCondition sortKeyBetween(String attribute, String from, String to) {
        if (from == null && to == null) {
            return this;
        }
        names.put("#sk", attribute);
        if (from != null) {
            values.put(":from", AttributeValue.fromS(from));
        }
        if (to != null) {
            values.put(":to", AttributeValue.fromS(to));
        }
        if (from != null && to != null) {
            expression.append(" AND #sk BETWEEN :from AND :to");
        } else if (from != null) {
            expression.append(" AND #sk >= :from");
        } else {
            expression.append(" AND #sk <= :to");
        }
        return this;
    }

    public QueryRequest.Builder applyTo(QueryRequest.Builder request) {
        return request.keyConditionExpression(expression())
                .expressionAttributeNames(names())
                .expressionAttributeValues(values());
    }

    public String expression() {
        return expression.toString();
    }

    public Map<String, String> names() {
        return Map.copyOf(names);
    }

    public Map<String, AttributeValue> values() {
        return Map.copyOf(values);
    }
}
