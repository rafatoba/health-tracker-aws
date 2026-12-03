package dev.rafatoba.health_tracker_aws.common;

/**
 * The item changed since the client read it: the version in {@code If-Match} is no longer the current one
 * (optimistic locking). The client must read it again before retrying.
 */
public class PreconditionFailedException extends RuntimeException {

    public PreconditionFailedException(String message) {
        super(message);
    }
}
