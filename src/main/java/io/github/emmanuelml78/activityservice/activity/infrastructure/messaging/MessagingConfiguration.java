package io.github.emmanuelml78.activityservice.activity.infrastructure.messaging;

import io.github.emmanuelml78.activityservice.activity.application.port.in.RecordActivityUseCase;
import io.github.emmanuelml78.activityservice.shared.infrastructure.aws.AwsProperties;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;
import tools.jackson.databind.json.JsonMapper;

/** Wires the SQS consumer. It can be turned off with {@code activity.sqs.listener-enabled=false}. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = "activity.sqs.listener-enabled", matchIfMissing = true)
@EnableConfigurationProperties(SqsProperties.class)
class MessagingConfiguration {

    @Bean
    SqsAsyncClient sqsAsyncClient(AwsProperties aws) {
        return aws.configure(SqsAsyncClient.builder()).build();
    }

    @Bean
    SqsWalletEventListener sqsWalletEventListener(SqsAsyncClient sqs, JsonMapper json,
                                                  RecordActivityUseCase recordActivity, SqsProperties properties,
                                                  ObservationRegistry observations) {
        return new SqsWalletEventListener(sqs, new WalletEventParser(json), recordActivity, properties,
                observations);
    }
}
