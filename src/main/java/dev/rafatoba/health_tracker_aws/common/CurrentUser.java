package dev.rafatoba.health_tracker_aws.common;

import com.amazonaws.serverless.proxy.RequestReader;
import com.amazonaws.serverless.proxy.model.ApiGatewayAuthorizerContext;
import com.amazonaws.serverless.proxy.model.AwsProxyRequestContext;
import com.amazonaws.serverless.proxy.model.CognitoAuthorizerClaims;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.stereotype.Component;

/**
 * Who is calling. Controllers take the uid from here, never from the URL or the body.
 *
 * <p>The uid is the {@code sub} claim of the Cognito token. API Gateway's Cognito authorizer validates the
 * token before the request reaches Lambda and puts its claims in the request context, which the Lambda
 * container stores as the request attribute {@link RequestReader#API_GATEWAY_CONTEXT_PROPERTY}. There is no
 * Spring Security and {@code getUserPrincipal()} is always null with {@code SpringDelegatingLambdaContainerHandler}.
 *
 * <p>If the context, the authorizer, the claims or the {@code sub} is missing, the request is rejected with
 * {@link UnauthenticatedException} (401): there is never a default user.
 */
@Component
public class CurrentUser {

    private final HttpServletRequest request;

    /** Spring injects a proxy that resolves to the request of the current thread. */
    public CurrentUser(HttpServletRequest request) {
        this.request = request;
    }

    public String uid() {
        if (!(request.getAttribute(RequestReader.API_GATEWAY_CONTEXT_PROPERTY)
                instanceof AwsProxyRequestContext context)) {
            throw new UnauthenticatedException("No API Gateway request context");
        }
        ApiGatewayAuthorizerContext authorizer = context.getAuthorizer();
        if (authorizer == null) {
            throw new UnauthenticatedException("No authorizer in the request context");
        }
        CognitoAuthorizerClaims claims = authorizer.getClaims();
        if (claims == null) {
            throw new UnauthenticatedException("No token claims in the request context");
        }
        String subject = claims.getSubject();
        if (subject == null || subject.isBlank()) {
            throw new UnauthenticatedException("The token has no subject");
        }
        return subject;
    }
}
