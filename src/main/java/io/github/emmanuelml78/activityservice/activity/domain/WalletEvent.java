package io.github.emmanuelml78.activityservice.activity.domain;

import java.util.List;
import java.util.UUID;

/**
 * An event published by wallet-api, as this service understands it.
 *
 * <p>This is our own model of their contract, not a shared library: the two
 * services evolve independently and only agree on the JSON. Each event knows how
 * it appears in the users' activity feeds.
 */
public sealed interface WalletEvent permits MoneyDeposited, MoneyTransferred {

    UUID eventId();

    List<ActivityEntry> toActivity();
}
