package io.github.emmanuelml78.activityservice.activity.application.port.out;

import io.github.emmanuelml78.activityservice.activity.domain.ActivityEntry;
import java.util.UUID;
import reactor.core.publisher.Flux;

/** Pushes newly recorded entries to users who are watching their feed live. */
public interface ActivityFeed {

    void publish(ActivityEntry entry);

    Flux<ActivityEntry> follow(UUID ownerId);
}
