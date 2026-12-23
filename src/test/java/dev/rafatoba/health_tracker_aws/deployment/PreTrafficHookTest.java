package dev.rafatoba.health_tracker_aws.deployment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import com.amazonaws.serverless.proxy.spring.SpringDelegatingLambdaContainerHandler;
import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;

import dev.rafatoba.health_tracker_aws.HealthTrackerAwsApplication;

import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.codedeploy.CodeDeployClient;
import software.amazon.awssdk.services.codedeploy.model.LifecycleEventStatus;
import software.amazon.awssdk.services.codedeploy.model.PutLifecycleEventHookExecutionStatusRequest;
import software.amazon.awssdk.services.lambda.LambdaClient;
import software.amazon.awssdk.services.lambda.model.InvokeRequest;
import software.amazon.awssdk.services.lambda.model.InvokeResponse;
import software.amazon.awssdk.services.lambda.model.LambdaException;

class PreTrafficHookTest {

    private static final String VERSION_ARN = "arn:aws:lambda:eu-north-1:000000000000:function:api-test:7";
    private static final Map<String, String> EVENT =
            Map.of("DeploymentId", "d-1", "LifecycleEventHookExecutionId", "hook-1");

    private LambdaClient lambda;
    private CodeDeployClient codeDeploy;
    private PreTrafficHook hook;
    private Context context;

    @BeforeEach
    void setUp() {
        // The hook uses the Consumer overloads: default methods that call the ones stubbed and verified here
        lambda = mock(LambdaClient.class, Mockito.CALLS_REAL_METHODS);
        codeDeploy = mock(CodeDeployClient.class, Mockito.CALLS_REAL_METHODS);
        Mockito.doReturn(null).when(codeDeploy)
                .putLifecycleEventHookExecutionStatus(any(PutLifecycleEventHookExecutionStatusRequest.class));
        hook = new PreTrafficHook(lambda, codeDeploy, VERSION_ARN);
        context = mock(Context.class);
        when(context.getLogger()).thenReturn(mock(LambdaLogger.class));
    }

    @Test
    void status200ReportsSucceeded() {
        lambdaReturns(response("""
                {"statusCode": 200, "body": "{\\"status\\":\\"ok\\"}"}"""));

        hook.handleRequest(EVENT, context);

        assertReported(LifecycleEventStatus.SUCCEEDED);
        ArgumentCaptor<InvokeRequest> request = ArgumentCaptor.forClass(InvokeRequest.class);
        verify(lambda).invoke(request.capture());
        assertThat(request.getValue().functionName()).isEqualTo(VERSION_ARN);
        assertThat(request.getValue().payload().asUtf8String()).isEqualTo(PreTrafficHook.PING_EVENT);
    }

    @Test
    void otherStatusCodeReportsFailed() {
        lambdaReturns(response("""
                {"statusCode": 500, "body": ""}"""));

        hook.handleRequest(EVENT, context);

        assertReported(LifecycleEventStatus.FAILED);
    }

    @Test
    void functionErrorReportsFailed() {
        lambdaReturns(response("""
                {"errorMessage": "Task timed out after 30.00 seconds"}""")
                .toBuilder().functionError("Unhandled").build());

        hook.handleRequest(EVENT, context);

        assertReported(LifecycleEventStatus.FAILED);
    }

    @Test
    void unreadableResponseReportsFailed() {
        lambdaReturns(response("not json"));

        hook.handleRequest(EVENT, context);

        assertReported(LifecycleEventStatus.FAILED);
    }

    @Test
    void exceptionReportsFailed() {
        Mockito.doThrow(LambdaException.builder().message("access denied").build())
                .when(lambda).invoke(any(InvokeRequest.class));

        hook.handleRequest(EVENT, context);

        assertReported(LifecycleEventStatus.FAILED);
    }

    /** The mocked tests cannot tell whether the event is valid: send it through ApiFunction's real handler. */
    @Test
    void pingEventGets200FromTheApiHandler() throws Exception {
        var handler = new SpringDelegatingLambdaContainerHandler(HealthTrackerAwsApplication.class);
        var out = new ByteArrayOutputStream();

        handler.handleRequest(
                new ByteArrayInputStream(PreTrafficHook.PING_EVENT.getBytes(StandardCharsets.UTF_8)), out, context);

        assertThat(out.toString(StandardCharsets.UTF_8)).contains("\"statusCode\":200");
    }

    private void lambdaReturns(InvokeResponse response) {
        Mockito.doReturn(response).when(lambda).invoke(any(InvokeRequest.class));
    }

    private static InvokeResponse response(String payload) {
        return InvokeResponse.builder().statusCode(200).payload(SdkBytes.fromUtf8String(payload)).build();
    }

    private void assertReported(LifecycleEventStatus status) {
        verify(codeDeploy).putLifecycleEventHookExecutionStatus(PutLifecycleEventHookExecutionStatusRequest.builder()
                .deploymentId("d-1")
                .lifecycleEventHookExecutionId("hook-1")
                .status(status)
                .build());
    }
}
