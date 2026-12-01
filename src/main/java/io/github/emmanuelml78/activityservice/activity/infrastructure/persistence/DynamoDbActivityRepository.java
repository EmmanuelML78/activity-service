package io.github.emmanuelml78.activityservice.activity.infrastructure.persistence;

import static io.github.emmanuelml78.activityservice.activity.infrastructure.persistence.ActivityTable.OWNER_ID;
import static io.github.emmanuelml78.activityservice.activity.infrastructure.persistence.ActivityTable.SORT_KEY;

import io.github.emmanuelml78.activityservice.activity.application.port.out.ActivityRepository;
import io.github.emmanuelml78.activityservice.activity.domain.ActivityEntry;
import io.github.emmanuelml78.activityservice.activity.domain.ActivityType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;

/**
 * Stores activity entries in DynamoDB with the non-blocking SDK client.
 *
 * <p>Deduplication is a conditional write: the key is derived from the event, so
 * a redelivered event produces the same key and {@code attribute_not_exists}
 * makes DynamoDB reject it atomically, even when two consumers race.
 *
 * <p>Amounts are stored as strings: DynamoDB numbers drop trailing zeros
 * ("250.50" comes back as "250.5"), and money keeps its scale.
 */
class DynamoDbActivityRepository implements ActivityRepository {

    /** Fixed width, so the text order of sort keys is the time order. */
    private static final DateTimeFormatter SORTABLE_INSTANT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSSSSS'Z'").withZone(ZoneOffset.UTC);

    private final DynamoDbAsyncClient dynamoDb;
    private final String tableName;

    DynamoDbActivityRepository(DynamoDbAsyncClient dynamoDb, String tableName) {
        this.dynamoDb = dynamoDb;
        this.tableName = tableName;
    }

    @Override
    public Mono<Boolean> addIfAbsent(ActivityEntry entry) {
        return Mono.fromFuture(() -> dynamoDb.putItem(request -> request
                        .tableName(tableName)
                        .item(toItem(entry))
                        .conditionExpression("attribute_not_exists(#owner)")
                        .expressionAttributeNames(Map.of("#owner", OWNER_ID))))
                .thenReturn(true)
                .onErrorResume(ConditionalCheckFailedException.class, duplicate -> Mono.just(false));
    }

    @Override
    public Flux<ActivityEntry> findRecent(UUID ownerId, int limit) {
        // The paginator follows LastEvaluatedKey; limit() stops it once enough items arrived.
        return Flux.from(dynamoDb.queryPaginator(request -> request
                        .tableName(tableName)
                        .keyConditionExpression("#owner = :owner")
                        .expressionAttributeNames(Map.of("#owner", OWNER_ID))
                        .expressionAttributeValues(Map.of(":owner", AttributeValue.fromS(ownerId.toString())))
                        .scanIndexForward(false)
                        .limit(limit))
                        .items())
                .take(limit)
                .map(DynamoDbActivityRepository::fromItem);
    }

    static String sortKey(ActivityEntry entry) {
        return SORTABLE_INSTANT.format(entry.occurredAt()) + "#" + entry.id();
    }

    private static Map<String, AttributeValue> toItem(ActivityEntry entry) {
        Map<String, AttributeValue> item = new HashMap<>();
        item.put(OWNER_ID, AttributeValue.fromS(entry.ownerId().toString()));
        item.put(SORT_KEY, AttributeValue.fromS(sortKey(entry)));
        item.put("id", AttributeValue.fromS(entry.id()));
        item.put("walletId", AttributeValue.fromS(entry.walletId().toString()));
        item.put("type", AttributeValue.fromS(entry.type().name()));
        item.put("amount", AttributeValue.fromS(entry.amount().toPlainString()));
        item.put("currency", AttributeValue.fromS(entry.currency()));
        if (entry.counterpartyWalletId() != null) {
            item.put("counterpartyWalletId", AttributeValue.fromS(entry.counterpartyWalletId().toString()));
        }
        item.put("referenceId", AttributeValue.fromS(entry.referenceId().toString()));
        item.put("occurredAt", AttributeValue.fromS(entry.occurredAt().toString()));
        return item;
    }

    private static ActivityEntry fromItem(Map<String, AttributeValue> item) {
        AttributeValue counterparty = item.get("counterpartyWalletId");
        return new ActivityEntry(
                item.get("id").s(),
                UUID.fromString(item.get(OWNER_ID).s()),
                UUID.fromString(item.get("walletId").s()),
                ActivityType.valueOf(item.get("type").s()),
                new BigDecimal(item.get("amount").s()),
                item.get("currency").s(),
                counterparty == null ? null : UUID.fromString(counterparty.s()),
                UUID.fromString(item.get("referenceId").s()),
                Instant.parse(item.get("occurredAt").s()));
    }
}
