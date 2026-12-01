package io.github.emmanuelml78.activityservice.activity.infrastructure.persistence;

import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ResourceInUseException;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;

/**
 * Layout of the activity table.
 *
 * <ul>
 *   <li>Partition key {@code ownerId}: a user's whole feed lives together, so
 *       reading it is one {@code Query}, never a {@code Scan}.</li>
 *   <li>Sort key {@code sortKey} = fixed-width timestamp + {@code #} + entry id:
 *       DynamoDB keeps items sorted by it, so "newest first" is a reverse query,
 *       and the id breaks ties and makes the key unique per entry.</li>
 * </ul>
 *
 * <p>In AWS the table is created by infrastructure code; {@link #createIfMissing}
 * exists for local runs and tests.
 */
final class ActivityTable {

    static final String OWNER_ID = "ownerId";
    static final String SORT_KEY = "sortKey";

    private ActivityTable() {
    }

    static void createIfMissing(DynamoDbAsyncClient dynamoDb, String tableName) {
        try {
            dynamoDb.createTable(request -> request
                    .tableName(tableName)
                    .billingMode(BillingMode.PAY_PER_REQUEST)
                    .attributeDefinitions(
                            AttributeDefinition.builder().attributeName(OWNER_ID)
                                    .attributeType(ScalarAttributeType.S).build(),
                            AttributeDefinition.builder().attributeName(SORT_KEY)
                                    .attributeType(ScalarAttributeType.S).build())
                    .keySchema(
                            KeySchemaElement.builder().attributeName(OWNER_ID).keyType(KeyType.HASH).build(),
                            KeySchemaElement.builder().attributeName(SORT_KEY).keyType(KeyType.RANGE).build()))
                    .join();
            dynamoDb.waiter().waitUntilTableExists(request -> request.tableName(tableName)).join();
        } catch (java.util.concurrent.CompletionException e) {
            if (!(e.getCause() instanceof ResourceInUseException)) {
                throw e;
            }
            // Already there: nothing to do.
        }
    }
}
