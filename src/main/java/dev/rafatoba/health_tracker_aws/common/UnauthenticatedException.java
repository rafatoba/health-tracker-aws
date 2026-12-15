package dev.rafatoba.health_tracker_aws.common;

/** The request carries no authenticated user (no Cognito claims or no subject). Answered with 401. */
public class UnauthenticatedException extends RuntimeException {

    public UnauthenticatedException(String message) {
        super(message);
    }
}
