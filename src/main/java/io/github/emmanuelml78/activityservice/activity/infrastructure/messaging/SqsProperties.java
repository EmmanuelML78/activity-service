package io.github.emmanuelml78.activityservice.activity.infrastructure.messaging;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Where wallet events are read from.
 *
 * @param queueUrl the SQS queue subscribed to wallet-api's EventBridge bus
 * @param region   optional; empty means the AWS SDK default (AWS_REGION)
 * @param endpoint optional; only set for an emulator such as LocalStack
 * @param waitTime long-polling wait: an empty queue costs one request per wait
 */
@Validated
@ConfigurationProperties("activity.sqs")
record SqsProperties(
        @NotBlank(message = "is required: set the ACTIVITY_QUEUE_URL environment variable") String queueUrl,
        String region,
        String endpoint,
        @NotNull Duration waitTime) {
}
