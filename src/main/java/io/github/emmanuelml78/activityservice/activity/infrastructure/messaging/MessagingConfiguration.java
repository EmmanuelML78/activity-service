package io.github.emmanuelml78.activityservice.activity.infrastructure.messaging;

import io.github.emmanuelml78.activityservice.activity.application.port.in.RecordActivityUseCase;
import java.net.URI;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;
import software.amazon.awssdk.services.sqs.SqsAsyncClientBuilder;
import tools.jackson.databind.json.JsonMapper;

/** Wires the SQS consumer. It can be turned off with {@code activity.sqs.listener-enabled=false}. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = "activity.sqs.listener-enabled", matchIfMissing = true)
@EnableConfigurationProperties(SqsProperties.class)
class MessagingConfiguration {

    @Bean
    SqsAsyncClient sqsAsyncClient(SqsProperties properties) {
        SqsAsyncClientBuilder builder = SqsAsyncClient.builder();
        if (properties.region() != null && !properties.region().isBlank()) {
            builder.region(Region.of(properties.region()));
        }
        if (properties.endpoint() != null && !properties.endpoint().isBlank()) {
            builder.endpointOverride(URI.create(properties.endpoint()));
        }
        return builder.build();
    }

    @Bean
    SqsWalletEventListener sqsWalletEventListener(SqsAsyncClient sqs, JsonMapper json,
                                                  RecordActivityUseCase recordActivity, SqsProperties properties) {
        return new SqsWalletEventListener(sqs, new WalletEventParser(json), recordActivity, properties);
    }
}
