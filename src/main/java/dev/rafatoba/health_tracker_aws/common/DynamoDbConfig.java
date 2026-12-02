package dev.rafatoba.health_tracker_aws.common;

import java.net.URI;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClientBuilder;

/**
 * One DynamoDB client for the whole application, created during the Lambda init phase (and so included
 * in the SnapStart snapshot) and reused by every invocation. Creating it opens no connection: the HTTP
 * connection and the credentials are resolved on the first call.
 */
@Configuration
class DynamoDbConfig {

    @Bean
    DynamoDbClient dynamoDbClient(
            @Value("${app.aws.region}") String region, @Value("${app.dynamodb.endpoint:}") String endpoint) {
        DynamoDbClientBuilder builder = DynamoDbClient.builder()
                .region(Region.of(region))
                // Lighter than the default Apache client: fewer classes to load, faster cold start
                .httpClient(UrlConnectionHttpClient.create());
        if (!endpoint.isBlank()) {
            // Only to point at DynamoDB Local; on Lambda the regional endpoint is used
            builder.endpointOverride(URI.create(endpoint));
        }
        return builder.build();
    }
}
