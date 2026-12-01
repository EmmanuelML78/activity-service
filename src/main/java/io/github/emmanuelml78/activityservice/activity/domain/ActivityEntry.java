package io.github.emmanuelml78.activityservice.activity.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.Objects;
import java.util.UUID;

/**
 * One line of a user's activity feed.
 *
 * <p>This is a read model: it is derived from wallet events and can be rebuilt by
 * replaying them. The {@code id} comes from the event id, so processing the same
 * event twice produces the same entry and is detected as a duplicate.
 *
 * @param counterpartyWalletId the other wallet of a transfer; {@code null} for deposits
 * @param referenceId          the deposit or transfer id in wallet-api
 */
public record ActivityEntry(
        String id,
        UUID ownerId,
        UUID walletId,
        ActivityType type,
        BigDecimal amount,
        String currency,
        UUID counterpartyWalletId,
        UUID referenceId,
        Instant occurredAt) {

    /** Newest first; the id breaks ties so the order is stable. */
    public static final Comparator<ActivityEntry> NEWEST_FIRST =
            Comparator.comparing(ActivityEntry::occurredAt).reversed().thenComparing(ActivityEntry::id);

    public ActivityEntry {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(walletId, "walletId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(referenceId, "referenceId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("Activity amount must be positive, got " + amount);
        }
    }
}
