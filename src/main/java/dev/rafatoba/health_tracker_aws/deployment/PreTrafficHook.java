package dev.rafatoba.health_tracker_aws.deployment;

import java.time.Duration;
import java.util.Map;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.RequestHandler;

import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.codedeploy.CodeDeployClient;
import software.amazon.awssdk.services.codedeploy.model.LifecycleEventStatus;
import software.amazon.awssdk.services.lambda.LambdaClient;
import software.amazon.awssdk.services.lambda.model.InvokeResponse;

import tools.jackson.databind.json.JsonMapper;

/**
 * CodeDeploy {@code BeforeAllowTraffic} hook of {@code ApiFunction} (see {@code template.yaml}): checks the new
 * version before the alias {@code live} sends it any traffic. A plain class, without the Spring context, so it
 * starts fast.
 *
 * <p>It invokes the new version directly (not through API Gateway, which only reaches {@code live}) with the
 * event of a {@code GET /ping}, and tells CodeDeploy {@code Succeeded} if the answer is a 200 and {@code Failed}
 * otherwise, which stops the deployment with {@code live} still on the previous version. CodeDeploy does not
 * look at the result of this function, only at that call, and waits up to an hour for it: so any exception
 * while checking is also reported as {@code Failed}.
 */
public class PreTrafficHook implements RequestHandler<Map<String, String>, Void> {

    // What API Gateway (REST, proxy integration) sends for GET /ping. No authorizer claims: ping reads no user.
    static final String PING_EVENT = """
            {"resource": "/{proxy+}", "path": "/ping", "httpMethod": "GET",
             "headers": {"Accept": "application/json"},
             "multiValueHeaders": {"Accept": ["application/json"]},
             "pathParameters": {"proxy": "ping"},
             "requestContext": {"resourcePath": "/{proxy+}", "httpMethod": "GET", "stage": "dev",
                                "path": "/dev/ping", "requestId": "pre-traffic-hook",
                                "identity": {"sourceIp": "127.0.0.1"}},
             "body": null, "isBase64Encoded": false}
            """;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final LambdaClient lambda;
    private final CodeDeployClient codeDeploy;
    private final String newVersionArn;

    /** Used by Lambda. Like {@code ReminderWorker}, it reads the environment only here, so tests can skip it. */
    public PreTrafficHook() {
        Region region = Region.of(requiredEnv("AWS_REGION"));
        // One attempt that outlasts ApiFunction's 30 s timeout and ends before this function's 60 s one, so
        // there is always time left to report Failed
        LambdaClient lambda = LambdaClient.builder()
                .region(region)
                .httpClient(UrlConnectionHttpClient.builder().socketTimeout(Duration.ofSeconds(35)).build())
                .overrideConfiguration(config -> config.retryStrategy(AwsRetryStrategy.doNotRetry()))
                .build();
        CodeDeployClient codeDeploy = CodeDeployClient.builder()
                .region(region)
                .httpClient(UrlConnectionHttpClient.create())
                .build();
        this(lambda, codeDeploy, requiredEnv("NEW_VERSION_ARN"));
    }

    PreTrafficHook(LambdaClient lambda, CodeDeployClient codeDeploy, String newVersionArn) {
        this.lambda = lambda;
        this.codeDeploy = codeDeploy;
        this.newVersionArn = newVersionArn;
    }

    /** @param event the ids CodeDeploy needs back: {@code DeploymentId} and {@code LifecycleEventHookExecutionId} */
    @Override
    public Void handleRequest(Map<String, String> event, Context context) {
        LifecycleEventStatus status = check(context.getLogger());
        codeDeploy.putLifecycleEventHookExecutionStatus(request -> request
                .deploymentId(event.get("DeploymentId"))
                .lifecycleEventHookExecutionId(event.get("LifecycleEventHookExecutionId"))
                .status(status));
        return null;
    }

    private LifecycleEventStatus check(LambdaLogger logger) {
        try {
            InvokeResponse response = lambda.invoke(request -> request
                    .functionName(newVersionArn)
                    .payload(SdkBytes.fromUtf8String(PING_EVENT)));
            String payload = response.payload().asUtf8String();
            // If the function itself fails, the payload describes the error and has no statusCode
            if (response.functionError() == null && JSON.readTree(payload).path("statusCode").asInt(0) == 200) {
                logger.log("Ping succeeded: version=" + newVersionArn);
                return LifecycleEventStatus.SUCCEEDED;
            }
            logger.log("Ping failed: version=%s functionError=%s response=%s"
                    .formatted(newVersionArn, response.functionError(), payload));
        } catch (RuntimeException e) { // Lambda call or unreadable response
            logger.log("Ping failed: version=%s error=%s".formatted(newVersionArn, e));
        }
        return LifecycleEventStatus.FAILED;
    }

    private static String requiredEnv(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing environment variable " + name);
        }
        return value;
    }
}
