package dev.rafatoba.health_tracker_aws.lambda;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.amazonaws.serverless.proxy.spring.SpringDelegatingLambdaContainerHandler;
import com.amazonaws.services.lambda.runtime.Context;

import dev.rafatoba.health_tracker_aws.HealthTrackerAwsApplication;

/**
 * Sends API Gateway (REST, payload v1) proxy events through the same handler that runs on Lambda.
 */
class LambdaHandlerTest {

    private static final String PING_EVENT = """
            {"resource": "/{proxy+}", "path": "/ping", "httpMethod": "GET",
             "headers": {"Accept": "application/json"},
             "multiValueHeaders": {"Accept": ["application/json"]},
             "pathParameters": {"proxy": "ping"},
             "requestContext": {"resourcePath": "/{proxy+}", "httpMethod": "GET", "stage": "dev",
                                "path": "/dev/ping", "requestId": "test", "identity": {"sourceIp": "127.0.0.1"}},
             "body": null, "isBase64Encoded": false}
            """;

    // No "authorizer" in the request context: what Lambda would get if the Cognito authorizer were missing
    private static final String WEIGHTS_WITHOUT_CLAIMS_EVENT = """
            {"resource": "/{proxy+}", "path": "/api/v1/weights", "httpMethod": "GET",
             "headers": {"Accept": "application/json"},
             "multiValueHeaders": {"Accept": ["application/json"]},
             "pathParameters": {"proxy": "api/v1/weights"},
             "requestContext": {"resourcePath": "/{proxy+}", "httpMethod": "GET", "stage": "dev",
                                "path": "/dev/api/v1/weights", "requestId": "test",
                                "identity": {"sourceIp": "127.0.0.1"}},
             "body": null, "isBase64Encoded": false}
            """;

    private static SpringDelegatingLambdaContainerHandler handler;

    @BeforeAll
    static void startHandler() throws Exception {
        handler = new SpringDelegatingLambdaContainerHandler(HealthTrackerAwsApplication.class);
    }

    @Test
    void pingThroughLambdaHandlerReturnsOk() throws Exception {
        String response = send(PING_EVENT);

        assertThat(response).contains("\"statusCode\":200");
        assertThat(response).contains("\\\"status\\\":\\\"ok\\\"");
    }

    @Test
    void weightsWithoutClaimsReturn401() throws Exception {
        String response = send(WEIGHTS_WITHOUT_CLAIMS_EVENT);

        assertThat(response).contains("\"statusCode\":401");
        assertThat(response).contains("Not authenticated");
    }

    private static String send(String event) throws Exception {
        var out = new ByteArrayOutputStream();
        handler.handleRequest(new ByteArrayInputStream(event.getBytes(StandardCharsets.UTF_8)), out,
                Mockito.mock(Context.class));
        return out.toString(StandardCharsets.UTF_8);
    }
}
