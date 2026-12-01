package dev.rafatoba.health_tracker_aws.lambda;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.amazonaws.serverless.proxy.spring.SpringDelegatingLambdaContainerHandler;
import com.amazonaws.services.lambda.runtime.Context;

import dev.rafatoba.health_tracker_aws.HealthTrackerAwsApplication;

/**
 * Sends an API Gateway (REST, payload v1) proxy event through the same handler that runs on Lambda.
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

    @Test
    void pingThroughLambdaHandlerReturnsOk() throws Exception {
        var handler = new SpringDelegatingLambdaContainerHandler(HealthTrackerAwsApplication.class);
        var out = new ByteArrayOutputStream();

        handler.handleRequest(new ByteArrayInputStream(PING_EVENT.getBytes(StandardCharsets.UTF_8)), out,
                Mockito.mock(Context.class));

        String response = out.toString(StandardCharsets.UTF_8);
        assertThat(response).contains("\"statusCode\":200");
        assertThat(response).contains("\\\"status\\\":\\\"ok\\\"");
    }
}
