package io.github.emmanuelml78.activityservice.activity.infrastructure.persistence;

import io.github.emmanuelml78.activityservice.activity.application.port.out.ActivityRepository;
import io.github.emmanuelml78.activityservice.activity.domain.ActivityEntry;
import java.util.Map;
import java.util.NavigableSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListSet;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Keeps the activity feeds in memory.
 *
 * <p>Good enough to run and test the service, but lost on restart and not shared
 * between replicas. It sits behind {@link ActivityRepository}, so a durable store
 * (DynamoDB is the planned one) replaces it without touching the use cases.
 */
@Component
class InMemoryActivityRepository implements ActivityRepository {

    private final Map<String, ActivityEntry> byId = new ConcurrentHashMap<>();
    private final Map<UUID, NavigableSet<ActivityEntry>> byOwner = new ConcurrentHashMap<>();

    @Override
    public Mono<Boolean> addIfAbsent(ActivityEntry entry) {
        return Mono.fromSupplier(() -> {
            // putIfAbsent is atomic: if two consumers race on the same event, only one wins.
            if (byId.putIfAbsent(entry.id(), entry) != null) {
                return false;
            }
            byOwner.computeIfAbsent(entry.ownerId(), owner -> new ConcurrentSkipListSet<>(ActivityEntry.NEWEST_FIRST))
                    .add(entry);
            return true;
        });
    }

    @Override
    public Flux<ActivityEntry> findRecent(UUID ownerId, int limit) {
        return Flux.defer(() -> Flux.fromIterable(byOwner.getOrDefault(ownerId, new ConcurrentSkipListSet<>())))
                .take(limit);
    }
}
