package io.github.emmanuelml78.activityservice.activity.application.port.in;

import io.github.emmanuelml78.activityservice.activity.domain.ActivityEntry;
import java.util.UUID;
import reactor.core.publisher.Flux;

public interface ActivityQueries {

    /** The user's latest entries, newest first. */
    Flux<ActivityEntry> recent(UUID ownerId, int limit);

    /** Entries recorded from now on, as they happen. Never completes on its own. */
    Flux<ActivityEntry> live(UUID ownerId);
}
