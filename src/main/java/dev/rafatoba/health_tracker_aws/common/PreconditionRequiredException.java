package dev.rafatoba.health_tracker_aws.common;

/** A write that needs {@code If-Match} arrived without it, so it could overwrite someone else's changes. */
public class PreconditionRequiredException extends RuntimeException {

    public PreconditionRequiredException(String message) {
        super(message);
    }
}
