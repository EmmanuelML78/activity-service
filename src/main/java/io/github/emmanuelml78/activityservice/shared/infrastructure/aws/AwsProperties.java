package io.github.emmanuelml78.activityservice.shared.infrastructure.aws;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;
import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.regions.Region;

/**
 * Settings shared by every AWS client of the service (SQS and DynamoDB).
 *
 * @param region   optional; empty means the AWS SDK default (AWS_REGION)
 * @param endpoint optional; only set for an emulator such as LocalStack
 */
@ConfigurationProperties("activity.aws")
public record AwsProperties(String region, String endpoint) {

    /** Applies the region and endpoint, when set, to any AWS SDK client builder. */
    public <B extends AwsClientBuilder<B, ?>> B configure(B builder) {
        if (region != null && !region.isBlank()) {
            builder.region(Region.of(region));
        }
        if (endpoint != null && !endpoint.isBlank()) {
            builder.endpointOverride(URI.create(endpoint));
        }
        return builder;
    }
}
