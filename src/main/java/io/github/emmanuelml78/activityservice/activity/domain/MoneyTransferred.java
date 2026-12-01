package io.github.emmanuelml78.activityservice.activity.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Money moved between two wallets: the sender and the receiver each see one entry. */
public record MoneyTransferred(
        UUID eventId,
        UUID transferId,
        UUID sourceWalletId,
        UUID targetWalletId,
        UUID sourceOwnerId,
        UUID targetOwnerId,
        BigDecimal amount,
        String currency,
        Instant occurredAt) implements WalletEvent {

    @Override
    public List<ActivityEntry> toActivity() {
        return List.of(
                new ActivityEntry(eventId + ":sent", sourceOwnerId, sourceWalletId, ActivityType.TRANSFER_SENT,
                        amount, currency, targetWalletId, transferId, occurredAt),
                new ActivityEntry(eventId + ":received", targetOwnerId, targetWalletId,
                        ActivityType.TRANSFER_RECEIVED, amount, currency, sourceWalletId, transferId, occurredAt));
    }
}
