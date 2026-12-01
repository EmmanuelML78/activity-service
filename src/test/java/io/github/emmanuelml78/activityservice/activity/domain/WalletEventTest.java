package io.github.emmanuelml78.activityservice.activity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WalletEventTest {

    private static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");

    @Test
    void aDepositBecomesOneEntryForTheOwner() {
        MoneyDeposited event = new MoneyDeposited(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), new BigDecimal("1500.50"), "COP", AT);

        assertThat(event.toActivity()).singleElement().satisfies(entry -> {
            assertThat(entry.id()).isEqualTo(event.eventId().toString());
            assertThat(entry.ownerId()).isEqualTo(event.ownerId());
            assertThat(entry.walletId()).isEqualTo(event.walletId());
            assertThat(entry.type()).isEqualTo(ActivityType.DEPOSIT);
            assertThat(entry.amount()).isEqualByComparingTo("1500.50");
            assertThat(entry.currency()).isEqualTo("COP");
            assertThat(entry.counterpartyWalletId()).isNull();
            assertThat(entry.referenceId()).isEqualTo(event.depositId());
            assertThat(entry.occurredAt()).isEqualTo(AT);
        });
    }

    @Test
    void aTransferBecomesOneEntryForEachOwner() {
        MoneyTransferred event = new MoneyTransferred(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("250.00"), "COP", AT);

        assertThat(event.toActivity()).satisfiesExactly(
                sent -> {
                    assertThat(sent.type()).isEqualTo(ActivityType.TRANSFER_SENT);
                    assertThat(sent.ownerId()).isEqualTo(event.sourceOwnerId());
                    assertThat(sent.walletId()).isEqualTo(event.sourceWalletId());
                    assertThat(sent.counterpartyWalletId()).isEqualTo(event.targetWalletId());
                    assertThat(sent.referenceId()).isEqualTo(event.transferId());
                },
                received -> {
                    assertThat(received.type()).isEqualTo(ActivityType.TRANSFER_RECEIVED);
                    assertThat(received.ownerId()).isEqualTo(event.targetOwnerId());
                    assertThat(received.walletId()).isEqualTo(event.targetWalletId());
                    assertThat(received.counterpartyWalletId()).isEqualTo(event.sourceWalletId());
                });
    }

    @Test
    void entryIdsAreDerivedFromTheEventSoRedeliveriesCollide() {
        MoneyTransferred event = new MoneyTransferred(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), BigDecimal.TEN, "COP", AT);

        assertThat(event.toActivity()).extracting(ActivityEntry::id)
                .containsExactly(event.eventId() + ":sent", event.eventId() + ":received");
    }

    @Test
    void rejectsNonPositiveAmounts() {
        MoneyDeposited event = new MoneyDeposited(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), BigDecimal.ZERO, "COP", AT);

        assertThatThrownBy(event::toActivity).isInstanceOf(IllegalArgumentException.class);
    }
}
