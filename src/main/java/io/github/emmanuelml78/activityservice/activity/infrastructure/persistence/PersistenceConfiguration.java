package io.github.emmanuelml78.activityservice.activity.infrastructure.persistence;

import io.github.emmanuelml78.activityservice.activity.application.port.out.ActivityRepository;
import io.github.emmanuelml78.activityservice.shared.infrastructure.aws.AwsProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DynamoDbProperties.class)
class PersistenceConfiguration {

    @Bean
    DynamoDbAsyncClient dynamoDbAsyncClient(AwsProperties aws) {
        return aws.configure(DynamoDbAsyncClient.builder()).build();
    }

    @Bean
    ActivityRepository activityRepository(DynamoDbAsyncClient dynamoDb, DynamoDbProperties properties) {
        if (properties.createTable()) {
            // Runs before the SQS listener starts, so the first event already has a table.
            ActivityTable.createIfMissing(dynamoDb, properties.tableName());
        }
        return new DynamoDbActivityRepository(dynamoDb, properties.tableName());
    }
}
