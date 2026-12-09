package io.github.emmanuelml78.activityservice.activity.infrastructure.messaging;

import io.github.emmanuelml78.activityservice.activity.domain.MoneyDeposited;
import io.github.emmanuelml78.activityservice.activity.domain.MoneyTransferred;
import io.github.emmanuelml78.activityservice.activity.domain.WalletEvent;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the EventBridge envelope that SQS delivers ({@code detail-type} plus the
 * wallet-api payload in {@code detail}) into a domain event.
 *
 * <p>Unknown event types are ignored, so wallet-api can start publishing new
 * events without breaking this consumer. A known type with missing fields is an
 * error: it is left in the queue and ends in the dead-letter queue.
 */
class WalletEventParser {

    private final JsonMapper json;

    WalletEventParser(JsonMapper json) {
        this.json = json;
    }

    Optional<WalletEvent> parse(String body) {
        JsonNode envelope;
        try {
            envelope = json.readTree(body);
        } catch (JacksonException e) {
            throw new MalformedEventException("Message body is not JSON", e);
        }
        JsonNode detail = envelope.path("detail");
        return switch (envelope.path("detail-type").asString("")) {
            case "MoneyDeposited" -> Optional.of(new MoneyDeposited(
                    uuid(detail, "eventId"), uuid(detail, "depositId"), uuid(detail, "walletId"),
                    uuid(detail, "ownerId"), amount(detail), text(detail, "currency"), instant(detail)));
            case "MoneyTransferred" -> Optional.of(new MoneyTransferred(
                    uuid(detail, "eventId"), uuid(detail, "transferId"), uuid(detail, "sourceWalletId"),
                    uuid(detail, "targetWalletId"), uuid(detail, "sourceOwnerId"), uuid(detail, "targetOwnerId"),
                    amount(detail), text(detail, "currency"), instant(detail)));
            default -> Optional.empty();
        };
    }

    /**
     * The W3C trace context wallet-api recorded with the event, as propagation
     * headers ({@code traceparent}), or an empty map when there is none.
     */
    Map<String, String> traceContext(String body) {
        try {
            String traceparent = json.readTree(body).path("detail").path("traceparent").asString("");
            return traceparent.isBlank() ? Map.of() : Map.of("traceparent", traceparent);
        } catch (JacksonException e) {
            return Map.of(); // parse() rejects the message; tracing never blocks it.
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || value.asString("").isBlank()) {
            throw new MalformedEventException("Missing field '" + field + "'");
        }
        return value.asString();
    }

    private static UUID uuid(JsonNode node, String field) {
        try {
            return UUID.fromString(text(node, field));
        } catch (IllegalArgumentException e) {
            throw new MalformedEventException("Field '" + field + "' is not a UUID", e);
        }
    }

    private static BigDecimal amount(JsonNode node) {
        try {
            return new BigDecimal(text(node, "amount"));
        } catch (NumberFormatException e) {
            throw new MalformedEventException("Field 'amount' is not a decimal number", e);
        }
    }

    private static Instant instant(JsonNode node) {
        try {
            return Instant.parse(text(node, "occurredAt"));
        } catch (RuntimeException e) {
            throw new MalformedEventException("Field 'occurredAt' is not an ISO-8601 instant", e);
        }
    }
}
