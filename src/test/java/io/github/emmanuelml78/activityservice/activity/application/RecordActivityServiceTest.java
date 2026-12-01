package io.github.emmanuelml78.activityservice.activity.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.emmanuelml78.activityservice.activity.application.port.out.ActivityFeed;
import io.github.emmanuelml78.activityservice.activity.application.port.out.ActivityRepository;
import io.github.emmanuelml78.activityservice.activity.application.service.ActivityQueryService;
import io.github.emmanuelml78.activityservice.activity.application.service.RecordActivityService;
import io.github.emmanuelml78.activityservice.activity.domain.ActivityEntry;
import io.github.emmanuelml78.activityservice.activity.domain.ActivityType;
import io.github.emmanuelml78.activityservice.activity.domain.MoneyDeposited;
import io.github.emmanuelml78.activityservice.activity.domain.MoneyTransferred;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

/** Use cases with in-memory ports: no Spring, no broker, no database. */
class RecordActivityServiceTest {

    private final Repository repository = new Repository();
    private final Feed feed = new Feed();
    private final RecordActivityService record = new RecordActivityService(repository, feed);
    private final ActivityQueryService queries = new ActivityQueryService(repository, feed);

    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    @Test
    void storesAndAnnouncesEveryEntryOfAnEvent() {
        StepVerifier.create(record.record(transfer(Instant.parse("2026-12-01T10:00:00Z")))).verifyComplete();

        assertThat(repository.entries.values()).extracting(ActivityEntry::type)
                .containsExactly(ActivityType.TRANSFER_SENT, ActivityType.TRANSFER_RECEIVED);
        assertThat(feed.published).hasSize(2);
    }

    @Test
    void aRedeliveredEventIsStoredAndAnnouncedOnce() {
        MoneyDeposited deposit = deposit(Instant.parse("2026-12-01T10:00:00Z"));

        StepVerifier.create(record.record(deposit).then(record.record(deposit))).verifyComplete();

        assertThat(repository.entries).hasSize(1);
        assertThat(feed.published).hasSize(1);
    }

    @Test
    void recentActivityIsNewestFirstAndLimited() {
        record.record(deposit(Instant.parse("2026-12-01T10:00:00Z"))).block();
        record.record(deposit(Instant.parse("2026-12-01T12:00:00Z"))).block();
        record.record(deposit(Instant.parse("2026-12-01T11:00:00Z"))).block();

        StepVerifier.create(queries.recent(alice, 2).map(ActivityEntry::occurredAt))
                .expectNext(Instant.parse("2026-12-01T12:00:00Z"), Instant.parse("2026-12-01T11:00:00Z"))
                .verifyComplete();
    }

    @Test
    void usersOnlySeeTheirOwnActivity() {
        record.record(deposit(Instant.parse("2026-12-01T10:00:00Z"))).block();

        StepVerifier.create(queries.recent(bob, 10)).verifyComplete();
        StepVerifier.create(queries.live(bob).take(Duration.ofMillis(50))).verifyComplete();
    }

    private MoneyDeposited deposit(Instant at) {
        return new MoneyDeposited(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), alice,
                new BigDecimal("100.00"), "COP", at);
    }

    private MoneyTransferred transfer(Instant at) {
        return new MoneyTransferred(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                alice, bob, new BigDecimal("40.00"), "COP", at);
    }

    private static final class Repository implements ActivityRepository {

        private final Map<String, ActivityEntry> entries = new LinkedHashMap<>();

        @Override
        public Mono<Boolean> addIfAbsent(ActivityEntry entry) {
            return Mono.fromSupplier(() -> entries.putIfAbsent(entry.id(), entry) == null);
        }

        @Override
        public Flux<ActivityEntry> findRecent(UUID ownerId, int limit) {
            return Flux.fromIterable(entries.values())
                    .filter(entry -> entry.ownerId().equals(ownerId))
                    .sort(ActivityEntry.NEWEST_FIRST)
                    .take(limit);
        }
    }

    private static final class Feed implements ActivityFeed {

        private final List<ActivityEntry> published = new ArrayList<>();

        @Override
        public void publish(ActivityEntry entry) {
            published.add(entry);
        }

        @Override
        public Flux<ActivityEntry> follow(UUID ownerId) {
            return Flux.fromIterable(published).filter(entry -> entry.ownerId().equals(ownerId));
        }
    }
}
