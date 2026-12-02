package dev.rafatoba.health_tracker_aws.common;

import org.springframework.stereotype.Component;

/**
 * Who is calling. Controllers take the uid from here, never from the URL or the body.
 *
 * <p>TEMPORARY: there is no authentication yet, so every request belongs to {@value #DEMO_USER}.
 * When Cognito is added, this class will return the subject of the JWT instead, and nothing else
 * needs to change. Until then the API is public: do not store real health data.
 */
@Component
public class CurrentUser {

    static final String DEMO_USER = "demo-user";

    public String uid() {
        return DEMO_USER;
    }
}
