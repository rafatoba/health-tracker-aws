package dev.rafatoba.health_tracker_aws.common;

/** The requested item does not exist in the current user's space. */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String message) {
        super(message);
    }
}
