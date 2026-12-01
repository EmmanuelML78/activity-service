package io.github.emmanuelml78.activityservice.activity.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Money was added to a wallet. */
public record MoneyDeposited(
        UUID eventId,
        UUID depositId,
        UUID walletId,
        UUID ownerId,
        BigDecimal amount,
        String currency,
        Instant occurredAt) implements WalletEvent {

    @Override
    public List<ActivityEntry> toActivity() {
        return List.of(new ActivityEntry(eventId.toString(), ownerId, walletId, ActivityType.DEPOSIT, amount,
                currency, null, depositId, occurredAt));
    }
}
