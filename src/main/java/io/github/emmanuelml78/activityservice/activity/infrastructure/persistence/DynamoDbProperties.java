package io.github.emmanuelml78.activityservice.activity.infrastructure.persistence;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param tableName   the activity table
 * @param createTable create the table at startup if it is missing; for local runs
 *                    and tests only, since in AWS the table belongs to infrastructure code
 */
@Validated
@ConfigurationProperties("activity.dynamodb")
record DynamoDbProperties(@NotBlank String tableName, boolean createTable) {
}
