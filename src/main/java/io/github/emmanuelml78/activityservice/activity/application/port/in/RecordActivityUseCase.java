package io.github.emmanuelml78.activityservice.activity.application.port.in;

import io.github.emmanuelml78.activityservice.activity.domain.WalletEvent;
import reactor.core.publisher.Mono;

/**
 * Applies a wallet event to the activity feeds.
 *
 * <p>Idempotent: events arrive at-least-once, so a redelivered event completes
 * without storing or announcing anything new.
 */
public interface RecordActivityUseCase {

    Mono<Void> record(WalletEvent event);
}
