/**
 * Weight measurements: {@code /api/v1/weights}, listed newest first ({@code measuredAt} descending).
 *
 * <p>Stored in the DynamoDB table {@code WEIGHTS_TABLE}: partition key {@code userId}, sort key {@code id}
 * (random UUID), and the local secondary index {@code byMeasuredAt} (same partition key, sort key
 * {@code measuredAt}) for listing by date.
 */
package dev.rafatoba.health_tracker_aws.weight;
