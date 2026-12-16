package dev.rafatoba.claims_test;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.amazonaws.serverless.proxy.spring.SpringDelegatingLambdaContainerHandler;
import com.amazonaws.services.lambda.runtime.Context;

/**
 * Sends an API Gateway (REST, payload v1) event with the claims a Cognito user pool authorizer adds through
 * the same handler that runs on Lambda, and checks that {@code CurrentUser.uid()} returns the {@code sub}.
 * The claims are shaped as API Gateway sends them: every value is a string, and {@code exp} and {@code iat}
 * are dates in Java's {@code Date.toString()} format, not epoch seconds.
 */
class CognitoClaimsLambdaTest {

    private static final String SUB = "4c8d4f1e-90b1-70a2-5e3c-2f6b8a1d9e07";

    private static final String EVENT = """
            {"resource": "/{proxy+}", "path": "/uid", "httpMethod": "GET",
             "headers": {"Accept": "text/plain", "Authorization": "Bearer eyJraWQiOi.test.signature"},
             "multiValueHeaders": {"Accept": ["text/plain"], "Authorization": ["Bearer eyJraWQiOi.test.signature"]},
             "pathParameters": {"proxy": "uid"},
             "requestContext": {"resourcePath": "/{proxy+}", "httpMethod": "GET", "stage": "dev",
                                "path": "/dev/uid", "requestId": "test", "identity": {"sourceIp": "127.0.0.1"},
                                "authorizer": {"claims": {
                                    "sub": "%s",
                                    "aud": "3n4b5urk1ft4fl3mg5e62d9ado",
                                    "token_use": "id",
                                    "email": "user@example.com",
                                    "exp": "Tue Dec 15 15:16:40 UTC 2026",
                                    "iat": "Tue Dec 15 14:16:40 UTC 2026"}}},
             "body": null, "isBase64Encoded": false}
            """.formatted(SUB);

    @Test
    void currentUserReturnsTheSubOfTheCognitoClaims() throws Exception {
        var handler = new SpringDelegatingLambdaContainerHandler(ClaimsTestApplication.class);
        var out = new ByteArrayOutputStream();

        handler.handleRequest(new ByteArrayInputStream(EVENT.getBytes(StandardCharsets.UTF_8)), out,
                Mockito.mock(Context.class));

        String response = out.toString(StandardCharsets.UTF_8);
        assertThat(response).contains("\"statusCode\":200");
        assertThat(response).contains("\"body\":\"" + SUB + "\"");
    }
}
