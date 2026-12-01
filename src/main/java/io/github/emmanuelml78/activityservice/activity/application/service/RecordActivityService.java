package io.github.emmanuelml78.activityservice.activity.application.service;

import io.github.emmanuelml78.activityservice.activity.application.port.in.RecordActivityUseCase;
import io.github.emmanuelml78.activityservice.activity.application.port.out.ActivityFeed;
import io.github.emmanuelml78.activityservice.activity.application.port.out.ActivityRepository;
import io.github.emmanuelml78.activityservice.activity.domain.WalletEvent;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Stores each entry of an event and announces only the ones that were new, so a
 * redelivered event does not show up twice in a live feed either.
 *
 * <p>Plain Java plus Reactor types: in a reactive service {@code Mono} and
 * {@code Flux} are the vocabulary of asynchronous results, not a framework the
 * core could avoid without wrapping them in something equivalent.
 */
public class RecordActivityService implements RecordActivityUseCase {

    private final ActivityRepository repository;
    private final ActivityFeed feed;

    public RecordActivityService(ActivityRepository repository, ActivityFeed feed) {
        this.repository = repository;
        this.feed = feed;
    }

    @Override
    public Mono<Void> record(WalletEvent event) {
        return Flux.fromIterable(event.toActivity())
                .concatMap(entry -> repository.addIfAbsent(entry)
                        .filter(stored -> stored)
                        .doOnNext(stored -> feed.publish(entry)))
                .then();
    }
}
