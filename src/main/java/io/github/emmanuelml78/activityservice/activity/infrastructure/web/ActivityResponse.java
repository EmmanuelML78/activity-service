package io.github.emmanuelml78.activityservice.activity.infrastructure.web;

import io.github.emmanuelml78.activityservice.activity.domain.ActivityEntry;
import io.github.emmanuelml78.activityservice.activity.domain.ActivityType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** One line of the activity feed as the API returns it (the owner is implied by the token). */
record ActivityResponse(
        String id,
        ActivityType type,
        UUID walletId,
        BigDecimal amount,
        String currency,
        UUID counterpartyWalletId,
        UUID referenceId,
        Instant occurredAt) {

    static ActivityResponse from(ActivityEntry entry) {
        return new ActivityResponse(entry.id(), entry.type(), entry.walletId(), entry.amount(), entry.currency(),
                entry.counterpartyWalletId(), entry.referenceId(), entry.occurredAt());
    }
}
