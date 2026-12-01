package io.github.emmanuelml78.activityservice.activity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.emmanuelml78.activityservice.activity.domain.ActivityEntry;
import io.github.emmanuelml78.activityservice.activity.domain.ActivityType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.testcontainers.localstack.LocalStackContainer;
import org.testcontainers.utility.DockerImageName;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;
import reactor.test.StepVerifier;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;

/**
 * The DynamoDB adapter against DynamoDB on LocalStack, without Spring.
 *
 * <p>LocalStack is pinned to 4.14.0, the last image that runs without an account token.
 */
class DynamoDbActivityRepositoryIT {

    private static final LocalStackContainer LOCALSTACK =
            new LocalStackContainer(DockerImageName.parse("localstack/localstack:4.14.0")).withServices("dynamodb");

    private static final DynamoDbAsyncClient DYNAMODB;
    private static final String TABLE = "wallet-activity";

    static {
        LOCALSTACK.start();
        DYNAMODB = DynamoDbAsyncClient.builder()
                .endpointOverride(LOCALSTACK.getEndpoint())
                .region(Region.of(LOCALSTACK.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(LOCALSTACK.getAccessKey(), LOCALSTACK.getSecretKey())))
                .build();
        ActivityTable.createIfMissing(DYNAMODB, TABLE);
    }

    private final DynamoDbActivityRepository repository = new DynamoDbActivityRepository(DYNAMODB, TABLE);
    private final UUID owner = UUID.randomUUID();

    @Test
    void storesAnEntryOnceAndReadsItBackUnchanged() {
        ActivityEntry entry = transferSent(owner, "2026-12-01T10:00:00Z", "250.50");

        StepVerifier.create(repository.addIfAbsent(entry)).expectNext(true).verifyComplete();
        StepVerifier.create(repository.addIfAbsent(entry)).expectNext(false).verifyComplete();

        StepVerifier.create(repository.findRecent(owner, 10))
                .assertNext(stored -> {
                    assertThat(stored).isEqualTo(entry);
                    assertThat(stored.amount().toPlainString()).as("scale is kept").isEqualTo("250.50");
                })
                .verifyComplete();
    }

    @Test
    void anEntryWithoutCounterpartyRoundTrips() {
        ActivityEntry deposit = new ActivityEntry(UUID.randomUUID().toString(), owner, UUID.randomUUID(),
                ActivityType.DEPOSIT, new BigDecimal("1000.00"), "COP", null, UUID.randomUUID(),
                Instant.parse("2026-12-01T10:00:00Z"));

        repository.addIfAbsent(deposit).block();

        StepVerifier.create(repository.findRecent(owner, 10)).expectNext(deposit).verifyComplete();
    }

    @Test
    void concurrentWritesOfTheSameEntryStoreItExactlyOnce() {
        ActivityEntry entry = transferSent(owner, "2026-12-01T10:00:00Z", "10.00");

        List<Boolean> results = Flux.range(0, 10)
                .flatMap(i -> repository.addIfAbsent(entry).subscribeOn(Schedulers.parallel()))
                .collectList()
                .block();

        assertThat(results).containsOnlyOnce(true).hasSize(10);
    }

    @Test
    void recentActivityIsNewestFirstAndLimited() {
        repository.addIfAbsent(transferSent(owner, "2026-12-01T09:00:00Z", "1.00")).block();
        repository.addIfAbsent(transferSent(owner, "2026-12-01T11:00:00Z", "2.00")).block();
        repository.addIfAbsent(transferSent(owner, "2026-12-01T10:00:00Z", "3.00")).block();

        StepVerifier.create(repository.findRecent(owner, 2).map(ActivityEntry::occurredAt))
                .expectNext(Instant.parse("2026-12-01T11:00:00Z"), Instant.parse("2026-12-01T10:00:00Z"))
                .verifyComplete();
    }

    @Test
    void fractionalSecondsSortCorrectly() {
        // Instant.toString() drops trailing zeros, so as plain text "10:00:00.5Z" sorts
        // before "10:00:00Z". The sort key must use a fixed-width timestamp.
        repository.addIfAbsent(transferSent(owner, "2026-12-01T10:00:00Z", "1.00")).block();
        repository.addIfAbsent(transferSent(owner, "2026-12-01T10:00:00.500Z", "2.00")).block();
        repository.addIfAbsent(transferSent(owner, "2026-12-01T10:00:00.000000001Z", "3.00")).block();

        StepVerifier.create(repository.findRecent(owner, 10).map(ActivityEntry::occurredAt))
                .expectNext(Instant.parse("2026-12-01T10:00:00.500Z"),
                        Instant.parse("2026-12-01T10:00:00.000000001Z"),
                        Instant.parse("2026-12-01T10:00:00Z"))
                .verifyComplete();
    }

    @Test
    void ownersOnlySeeTheirOwnEntries() {
        repository.addIfAbsent(transferSent(owner, "2026-12-01T10:00:00Z", "1.00")).block();

        StepVerifier.create(repository.findRecent(UUID.randomUUID(), 10)).verifyComplete();
    }

    @Test
    void readsAcrossManyEntriesUpToTheLimit() {
        IntStream.range(0, 30).forEach(i -> repository.addIfAbsent(
                transferSent(owner, Instant.parse("2026-12-01T10:00:00Z").plusSeconds(i).toString(), "1.00")).block());

        StepVerifier.create(repository.findRecent(owner, 25).count()).expectNext(25L).verifyComplete();
    }

    private static ActivityEntry transferSent(UUID owner, String at, String amount) {
        return new ActivityEntry(UUID.randomUUID() + ":sent", owner, UUID.randomUUID(), ActivityType.TRANSFER_SENT,
                new BigDecimal(amount), "COP", UUID.randomUUID(), UUID.randomUUID(), Instant.parse(at));
    }
}
