package dev.rafatoba.health_tracker_aws.common;

/**
 * A service the request depends on failed, and the request had no effect (or its effect was undone). The
 * client may retry later.
 */
public class ServiceUnavailableException extends RuntimeException {

    public ServiceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
