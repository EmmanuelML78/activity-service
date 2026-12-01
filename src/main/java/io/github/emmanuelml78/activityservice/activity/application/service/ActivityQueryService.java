package io.github.emmanuelml78.activityservice.activity.application.service;

import io.github.emmanuelml78.activityservice.activity.application.port.in.ActivityQueries;
import io.github.emmanuelml78.activityservice.activity.application.port.out.ActivityFeed;
import io.github.emmanuelml78.activityservice.activity.application.port.out.ActivityRepository;
import io.github.emmanuelml78.activityservice.activity.domain.ActivityEntry;
import java.util.UUID;
import reactor.core.publisher.Flux;

public class ActivityQueryService implements ActivityQueries {

    private final ActivityRepository repository;
    private final ActivityFeed feed;

    public ActivityQueryService(ActivityRepository repository, ActivityFeed feed) {
        this.repository = repository;
        this.feed = feed;
    }

    @Override
    public Flux<ActivityEntry> recent(UUID ownerId, int limit) {
        return repository.findRecent(ownerId, limit);
    }

    @Override
    public Flux<ActivityEntry> live(UUID ownerId) {
        return feed.follow(ownerId);
    }
}
