package dev.rafatoba.health_tracker_aws.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.amazonaws.serverless.proxy.RequestReader;
import com.amazonaws.serverless.proxy.model.ApiGatewayAuthorizerContext;
import com.amazonaws.serverless.proxy.model.AwsProxyRequestContext;
import com.amazonaws.serverless.proxy.model.CognitoAuthorizerClaims;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** The uid is the Cognito {@code sub} from the API Gateway request context, and never a default user. */
class CurrentUserTest {

    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private final CurrentUser currentUser = new CurrentUser(request);

    @Test
    void returnsTheSubjectOfTheToken() {
        request.setAttribute(RequestReader.API_GATEWAY_CONTEXT_PROPERTY, contextWithSubject("user-sub-1"));

        assertEquals("user-sub-1", currentUser.uid());
    }

    @Test
    void rejectsARequestWithoutContext() {
        assertThrows(UnauthenticatedException.class, currentUser::uid);
    }

    @Test
    void rejectsAContextWithoutAuthorizer() {
        request.setAttribute(RequestReader.API_GATEWAY_CONTEXT_PROPERTY, new AwsProxyRequestContext());

        assertThrows(UnauthenticatedException.class, currentUser::uid);
    }

    @Test
    void rejectsAnAuthorizerWithoutClaims() {
        AwsProxyRequestContext context = new AwsProxyRequestContext();
        context.setAuthorizer(new ApiGatewayAuthorizerContext());
        request.setAttribute(RequestReader.API_GATEWAY_CONTEXT_PROPERTY, context);

        assertThrows(UnauthenticatedException.class, currentUser::uid);
    }

    @Test
    void rejectsAMissingOrBlankSubject() {
        request.setAttribute(RequestReader.API_GATEWAY_CONTEXT_PROPERTY, contextWithSubject(null));
        assertThrows(UnauthenticatedException.class, currentUser::uid);

        request.setAttribute(RequestReader.API_GATEWAY_CONTEXT_PROPERTY, contextWithSubject(""));
        assertThrows(UnauthenticatedException.class, currentUser::uid);

        request.setAttribute(RequestReader.API_GATEWAY_CONTEXT_PROPERTY, contextWithSubject("  "));
        assertThrows(UnauthenticatedException.class, currentUser::uid);
    }

    private static AwsProxyRequestContext contextWithSubject(String subject) {
        CognitoAuthorizerClaims claims = new CognitoAuthorizerClaims();
        claims.setSubject(subject);
        ApiGatewayAuthorizerContext authorizer = new ApiGatewayAuthorizerContext();
        authorizer.setClaims(claims);
        AwsProxyRequestContext context = new AwsProxyRequestContext();
        context.setAuthorizer(authorizer);
        return context;
    }
}
