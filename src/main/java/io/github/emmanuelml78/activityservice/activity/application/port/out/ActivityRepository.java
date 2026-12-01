package io.github.emmanuelml78.activityservice.activity.application.port.out;

import io.github.emmanuelml78.activityservice.activity.domain.ActivityEntry;
import java.util.UUID;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface ActivityRepository {

    /**
     * Stores the entry unless one with the same id exists. Must be atomic, because
     * two consumers may process the same event at the same time.
     *
     * @return {@code true} if it was stored, {@code false} if it was a duplicate
     */
    Mono<Boolean> addIfAbsent(ActivityEntry entry);

    /** The owner's latest entries, newest first. */
    Flux<ActivityEntry> findRecent(UUID ownerId, int limit);
}
