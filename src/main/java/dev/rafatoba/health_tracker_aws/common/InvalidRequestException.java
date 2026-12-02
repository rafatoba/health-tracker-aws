package dev.rafatoba.health_tracker_aws.common;

/** The request is syntactically correct but breaks a business rule. */
public class InvalidRequestException extends RuntimeException {

    public InvalidRequestException(String message) {
        super(message);
    }
}
