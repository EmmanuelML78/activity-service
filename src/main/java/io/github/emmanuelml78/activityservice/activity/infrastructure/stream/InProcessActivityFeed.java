package io.github.emmanuelml78.activityservice.activity.infrastructure.stream;

import io.github.emmanuelml78.activityservice.activity.application.port.out.ActivityFeed;
import io.github.emmanuelml78.activityservice.activity.domain.ActivityEntry;
import java.util.UUID;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

/**
 * Fans new entries out to the live streams open on this instance.
 *
 * <p>A multicast sink with best-effort delivery: a subscriber that cannot keep up
 * misses entries instead of slowing everyone else down (it can always reload the
 * feed). Limitation: it only sees events consumed by this instance. With several
 * replicas sharing one queue, a user connected to replica A misses events that
 * replica B consumed; fixing that needs a shared fan-out (for example an SNS topic
 * with a queue per replica, or Redis pub/sub).
 */
@Component
class InProcessActivityFeed implements ActivityFeed {

    private final Sinks.Many<ActivityEntry> sink = Sinks.many().multicast().directBestEffort();

    @Override
    public synchronized void publish(ActivityEntry entry) {
        // Synchronized because entries arrive from several consumer threads and a sink
        // must be fed serially. Having no subscribers is not an error.
        sink.tryEmitNext(entry);
    }

    @Override
    public Flux<ActivityEntry> follow(UUID ownerId) {
        return sink.asFlux().filter(entry -> entry.ownerId().equals(ownerId));
    }
}
