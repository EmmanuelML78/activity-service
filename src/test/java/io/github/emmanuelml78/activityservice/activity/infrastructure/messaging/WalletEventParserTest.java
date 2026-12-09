package io.github.emmanuelml78.activityservice.activity.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.emmanuelml78.activityservice.activity.domain.MoneyDeposited;
import io.github.emmanuelml78.activityservice.activity.domain.MoneyTransferred;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class WalletEventParserTest {

    private final WalletEventParser parser = new WalletEventParser(JsonMapper.builder().build());

    @Test
    void parsesAMoneyDepositedEnvelope() {
        UUID eventId = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        String body = envelope("MoneyDeposited", """
                {"eventId":"%s","eventType":"MoneyDeposited","occurredAt":"2026-12-01T10:00:00.123Z",
                 "depositId":"%s","walletId":"%s","ownerId":"%s","amount":"1500.50","currency":"COP"}"""
                .formatted(eventId, UUID.randomUUID(), UUID.randomUUID(), owner));

        assertThat(parser.parse(body)).hasValueSatisfying(event -> {
            assertThat(event).isInstanceOf(MoneyDeposited.class);
            MoneyDeposited deposit = (MoneyDeposited) event;
            assertThat(deposit.eventId()).isEqualTo(eventId);
            assertThat(deposit.ownerId()).isEqualTo(owner);
            assertThat(deposit.amount()).isEqualByComparingTo("1500.50");
            assertThat(deposit.currency()).isEqualTo("COP");
            assertThat(deposit.occurredAt()).isEqualTo(Instant.parse("2026-12-01T10:00:00.123Z"));
        });
    }

    @Test
    void parsesAMoneyTransferredEnvelope() {
        UUID sourceOwner = UUID.randomUUID();
        UUID targetOwner = UUID.randomUUID();
        String body = envelope("MoneyTransferred", """
                {"eventId":"%s","eventType":"MoneyTransferred","occurredAt":"2026-12-01T10:00:00Z",
                 "transferId":"%s","sourceWalletId":"%s","targetWalletId":"%s",
                 "sourceOwnerId":"%s","targetOwnerId":"%s","amount":"250.00","currency":"COP"}"""
                .formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                        sourceOwner, targetOwner));

        assertThat(parser.parse(body)).hasValueSatisfying(event -> {
            MoneyTransferred transfer = (MoneyTransferred) event;
            assertThat(transfer.sourceOwnerId()).isEqualTo(sourceOwner);
            assertThat(transfer.targetOwnerId()).isEqualTo(targetOwner);
            assertThat(transfer.amount()).isEqualByComparingTo("250.00");
        });
    }

    @Test
    void ignoresEventTypesItDoesNotKnow() {
        assertThat(parser.parse(envelope("WalletClosed", "{\"walletId\":\"" + UUID.randomUUID() + "\"}"))).isEmpty();
    }

    @Test
    void rejectsAKnownEventWithMissingFields() {
        String body = envelope("MoneyDeposited", "{\"eventId\":\"" + UUID.randomUUID() + "\"}");

        assertThatThrownBy(() -> parser.parse(body))
                .isInstanceOf(MalformedEventException.class)
                .hasMessageContaining("depositId");
    }

    @Test
    void rejectsABodyThatIsNotJson() {
        assertThatThrownBy(() -> parser.parse("not json")).isInstanceOf(MalformedEventException.class);
    }

    private static String envelope(String detailType, String detail) {
        return """
                {"version":"0","id":"%s","detail-type":"%s","source":"wallet-api","account":"000000000000",
                 "time":"2026-12-01T10:00:00Z","region":"us-east-1","resources":[],"detail":%s}"""
                .formatted(UUID.randomUUID(), detailType, detail);
    }

    @Test
    void readsTheTraceparentWalletApiRecorded() {
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        String body = """
                {"detail-type":"MoneyDeposited","detail":{"eventId":"x","traceparent":"%s"}}""".formatted(traceparent);

        assertThat(parser.traceContext(body)).containsExactly(java.util.Map.entry("traceparent", traceparent));
    }

    @Test
    void anEventWithoutTraceparentOrNotJsonHasNoTraceContext() {
        assertThat(parser.traceContext("""
                {"detail-type":"MoneyDeposited","detail":{"eventId":"x"}}""")).isEmpty();
        assertThat(parser.traceContext("not json")).isEmpty();
    }
}
