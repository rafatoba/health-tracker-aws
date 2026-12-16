package dev.rafatoba.claims_test;

import dev.rafatoba.health_tracker_aws.common.CurrentUser;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Minimal app for {@link CognitoClaimsLambdaTest}: only {@link CurrentUser} and one endpoint that returns its
 * uid, with no DynamoDB or other AWS beans. It lives outside {@code dev.rafatoba.health_tracker_aws} so the
 * real app's component scan never picks it up.
 */
@SpringBootApplication
@RestController
@Import(CurrentUser.class)
public class ClaimsTestApplication {

    private final CurrentUser currentUser;

    ClaimsTestApplication(CurrentUser currentUser) {
        this.currentUser = currentUser;
    }

    @GetMapping("/uid")
    String uid() {
        return currentUser.uid();
    }
}
