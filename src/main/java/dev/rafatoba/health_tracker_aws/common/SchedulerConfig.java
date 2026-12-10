package dev.rafatoba.health_tracker_aws.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.scheduler.SchedulerClient;

/**
 * One EventBridge Scheduler client for the whole application, created like the DynamoDB client (see
 * {@link DynamoDbConfig}): during the Lambda init phase, with no connection opened until the first call.
 */
@Configuration
class SchedulerConfig {

    @Bean
    SchedulerClient schedulerClient(@Value("${app.aws.region}") String region) {
        return SchedulerClient.builder()
                .region(Region.of(region))
                // Lighter than the default Apache client: fewer classes to load, faster cold start
                .httpClient(UrlConnectionHttpClient.create())
                .build();
    }
}
