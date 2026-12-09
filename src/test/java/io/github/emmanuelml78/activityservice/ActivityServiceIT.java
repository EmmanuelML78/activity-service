package io.github.emmanuelml78.activityservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import io.micrometer.registry.otlp.OtlpMeterRegistry;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.localstack.LocalStackContainer;
import org.testcontainers.utility.DockerImageName;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/**
 * The whole service against SQS and DynamoDB on LocalStack: messages shaped exactly like the
 * ones EventBridge delivers from wallet-api go in, and the HTTP API is checked
 * with real JWTs.
 *
 * <p>LocalStack is pinned to 4.14.0, the last image that runs without an account token.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
                "activity.sqs.wait-time=1s",
                "activity.dynamodb.create-table=true"
        })
@AutoConfigureTracing
@AutoConfigureMetrics
class ActivityServiceIT {

    /** Keeps finished spans in memory so tests can look at them. */
    @TestConfiguration
    static class Spans {
        @Bean
        InMemorySpanExporter inMemorySpanExporter() {
            return InMemorySpanExporter.create();
        }
    }

    /** Stands in for wallet-api's signing key; only its public half is published. */
    private static final RSAKey WALLET_API_KEY = rsaKey();
    /** A key nobody trusts: tokens signed with it must be rejected. */
    private static final RSAKey UNKNOWN_KEY = rsaKey();
    /** Serves WALLET_API_KEY as a JWKS, like wallet-api's /.well-known/jwks.json. */
    private static final HttpServer JWKS_SERVER = jwksServer();

    private static final LocalStackContainer LOCALSTACK =
            new LocalStackContainer(DockerImageName.parse("localstack/localstack:4.14.0"))
                    .withServices("sqs", "dynamodb");

    private static final SqsClient SQS;
    private static final String QUEUE_URL;

    static {
        LOCALSTACK.start();
        SQS = SqsClient.builder()
                .endpointOverride(LOCALSTACK.getEndpoint())
                .region(Region.of(LOCALSTACK.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(LOCALSTACK.getAccessKey(), LOCALSTACK.getSecretKey())))
                .build();
        QUEUE_URL = SQS.createQueue(b -> b.queueName("wallet-activity")).queueUrl();
    }

    @DynamicPropertySource
    static void sqs(DynamicPropertyRegistry registry) {
        // The SDK's default credentials chain reads these system properties first.
        System.setProperty("aws.accessKeyId", LOCALSTACK.getAccessKey());
        System.setProperty("aws.secretAccessKey", LOCALSTACK.getSecretKey());
        registry.add("activity.sqs.queue-url", () -> QUEUE_URL);
        registry.add("activity.aws.region", LOCALSTACK::getRegion);
        registry.add("activity.aws.endpoint", () -> LOCALSTACK.getEndpoint().toString());
        registry.add("activity.security.jwt.jwk-set-uri",
                () -> "http://localhost:" + JWKS_SERVER.getAddress().getPort() + "/.well-known/jwks.json");
    }

    private static RSAKey rsaKey() {
        try {
            return new RSAKeyGenerator(2048).keyIDFromThumbprint(true).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static HttpServer jwksServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            byte[] jwks = new JWKSet(WALLET_API_KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            server.createContext("/.well-known/jwks.json", exchange -> {
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, jwks.length);
                exchange.getResponseBody().write(jwks);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @LocalServerPort
    int port;

    @LocalManagementPort
    int managementPort;

    WebTestClient http;

    @Autowired
    InMemorySpanExporter spans;

    @Autowired
    org.springframework.context.ApplicationContext context;

    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        http = WebTestClient.bindToServer().baseUrl("http://localhost:" + port)
                .responseTimeout(Duration.ofSeconds(20)).build();
    }

    @Test
    void consumesWalletEventsIntoEachUsersFeed() {
        UUID aliceWallet = UUID.randomUUID();
        UUID bobWallet = UUID.randomUUID();
        send(deposit(UUID.randomUUID(), aliceWallet, alice, "1000.00", "2026-12-01T10:00:00Z"));
        send(transfer(UUID.randomUUID(), aliceWallet, bobWallet, alice, bob, "250.50", "2026-12-01T11:00:00Z"));

        await().atMost(Duration.ofSeconds(15)).until(() -> activityOf(alice).size() == 2);

        assertThat(activityOf(alice)).satisfiesExactly(
                sent -> {
                    assertThat(sent).containsEntry("type", "TRANSFER_SENT")
                            .containsEntry("counterpartyWalletId", bobWallet.toString())
                            .containsEntry("currency", "COP");
                    assertThat(sent.get("amount").toString()).isEqualTo("250.5");
                },
                deposit -> assertThat(deposit).containsEntry("type", "DEPOSIT")
                        .containsEntry("walletId", aliceWallet.toString()));
        assertThat(activityOf(bob)).singleElement().satisfies(received -> assertThat(received)
                .containsEntry("type", "TRANSFER_RECEIVED")
                .containsEntry("counterpartyWalletId", aliceWallet.toString()));
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(messagesLeftInQueue()).isZero());
    }

    @Test
    void aRedeliveredEventAppearsOnce() {
        String event = deposit(UUID.randomUUID(), UUID.randomUUID(), alice, "10.00", "2026-12-01T10:00:00Z");
        send(event);
        send(event);

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(messagesLeftInQueue()).isZero());

        assertThat(activityOf(alice)).hasSize(1);
    }

    @Test
    void streamsNewActivityAsServerSentEvents() {
        Flux<ServerSentEvent<String>> stream = http.get().uri("/api/activity/stream")
                .header("Authorization", "Bearer " + tokenFor(alice, WALLET_API_KEY, "wallet-api"))
                .accept(MediaType.TEXT_EVENT_STREAM)
                .exchange()
                .expectStatus().isOk()
                .returnResult(new ParameterizedTypeReference<ServerSentEvent<String>>() { })
                .getResponseBody();

        StepVerifier.create(stream)
                .expectNextMatches(event -> "connected".equals(event.comment()))
                .then(() -> send(deposit(UUID.randomUUID(), UUID.randomUUID(), alice, "77.00", "2026-12-01T10:00:00Z")))
                .expectNextMatches(event -> "activity".equals(event.event())
                        && event.data() != null && event.data().contains("\"type\":\"DEPOSIT\""))
                .thenCancel()
                .verify(Duration.ofSeconds(20));
    }

    @Test
    void continuesTheTraceWalletApiStartedForTheEvent() {
        String traceId = UUID.randomUUID().toString().replace("-", "");
        String parentSpanId = "%016x".formatted(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));

        send(deposit(UUID.randomUUID(), UUID.randomUUID(), alice, "5.00", "2026-12-01T10:00:00Z",
                "00-" + traceId + "-" + parentSpanId + "-01"));

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(spans.getFinishedSpanItems())
                .filteredOn(span -> span.getTraceId().equals(traceId))
                .singleElement()
                .satisfies(span -> {
                    assertThat(span.getParentSpanId()).isEqualTo(parentSpanId);
                    assertThat(span.getKind()).isEqualTo(SpanKind.CONSUMER);
                    assertThat(span.getName()).isEqualTo("process wallet-event");
                }));
    }

    @Test
    void countsProcessedAndIgnoredEventsForPrometheus() {
        send(deposit(UUID.randomUUID(), UUID.randomUUID(), alice, "3.00", "2026-12-01T10:00:00Z"));
        send(envelope("WalletClosed", "{}"));

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(scrapeMetrics())
                .containsPattern("wallet_event_process_seconds_count\\{[^}]*outcome=\"processed\"[^}]*} [1-9]")
                .containsPattern("wallet_event_process_seconds_count\\{[^}]*outcome=\"ignored\"[^}]*} [1-9]"));
    }

    @Test
    void doesNotPushMetricsOverOtlp() {
        // The OpenTelemetry starter brings an OTLP metrics registry; Prometheus pulls instead.
        assertThat(context.getBeanNamesForType(OtlpMeterRegistry.class)).isEmpty();
    }

    @Test
    void servesMetricsOnlyOnTheManagementPort() {
        WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build()
                .get().uri("/actuator/prometheus").exchange()
                .expectStatus().value(status -> assertThat(status).isNotEqualTo(200));
    }

    @Test
    void requiresAValidTokenFromWalletApi() {
        http.get().uri("/api/activity").exchange().expectStatus().isUnauthorized();
        http.get().uri("/api/activity")
                .header("Authorization", "Bearer " + tokenFor(alice, UNKNOWN_KEY, "wallet-api"))
                .exchange().expectStatus().isUnauthorized();
        http.get().uri("/api/activity")
                .header("Authorization", "Bearer " + tokenFor(alice, WALLET_API_KEY, "someone-else"))
                .exchange().expectStatus().isUnauthorized();
        // The old shared-secret tokens are no longer accepted.
        http.get().uri("/api/activity")
                .header("Authorization", "Bearer " + hs256TokenFor(alice))
                .exchange().expectStatus().isUnauthorized();
    }

    @Test
    void rejectsALimitOutOfRange() {
        http.get().uri("/api/activity?limit=500")
                .header("Authorization", "Bearer " + tokenFor(alice, WALLET_API_KEY, "wallet-api"))
                .exchange()
                .expectStatus().isBadRequest()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
    }

    // --- helpers -----------------------------------------------------------------------------

    private List<Map<String, Object>> activityOf(UUID owner) {
        return http.get().uri("/api/activity")
                .header("Authorization", "Bearer " + tokenFor(owner, WALLET_API_KEY, "wallet-api"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(new ParameterizedTypeReference<List<Map<String, Object>>>() { })
                .returnResult()
                .getResponseBody();
    }

    private String scrapeMetrics() {
        return WebTestClient.bindToServer().baseUrl("http://localhost:" + managementPort).build()
                .get().uri("/actuator/prometheus").exchange()
                .expectStatus().isOk()
                .expectBody(String.class).returnResult().getResponseBody();
    }

    private static void send(String body) {
        SQS.sendMessage(b -> b.queueUrl(QUEUE_URL).messageBody(body));
    }

    private static int messagesLeftInQueue() {
        Map<QueueAttributeName, String> attributes = SQS.getQueueAttributes(b -> b.queueUrl(QUEUE_URL).attributeNames(
                QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES,
                QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE)).attributes();
        return Integer.parseInt(attributes.get(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES))
                + Integer.parseInt(attributes.get(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE));
    }

    /** Signs a token the way wallet-api does: RS256 with a key id, issuer and the user id as subject. */
    private static String tokenFor(UUID userId, RSAKey key, String issuer) {
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(),
                claims(userId, issuer))).getTokenValue();
    }

    private static String hs256TokenFor(UUID userId) {
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableSecret<>(
                "integration-test-secret-0123456789abcdef".getBytes(StandardCharsets.UTF_8)));
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
                claims(userId, "wallet-api"))).getTokenValue();
    }

    private static JwtClaimsSet claims(UUID userId, String issuer) {
        Instant now = Instant.now();
        return JwtClaimsSet.builder().issuer(issuer).issuedAt(now).expiresAt(now.plusSeconds(300))
                .subject(userId.toString()).build();
    }

    /** The JSON EventBridge puts in the queue for a wallet-api MoneyDeposited event. */
    private static String deposit(UUID eventId, UUID walletId, UUID ownerId, String amount, String at) {
        return envelope("MoneyDeposited", """
                {"eventId":"%s","eventType":"MoneyDeposited","occurredAt":"%s","depositId":"%s",
                 "walletId":"%s","ownerId":"%s","amount":"%s","currency":"COP"}"""
                .formatted(eventId, at, UUID.randomUUID(), walletId, ownerId, amount));
    }

    /** A deposit recorded inside a wallet-api trace carries its W3C traceparent. */
    private static String deposit(UUID eventId, UUID walletId, UUID ownerId, String amount, String at,
                                  String traceparent) {
        return envelope("MoneyDeposited", """
                {"eventId":"%s","eventType":"MoneyDeposited","occurredAt":"%s","depositId":"%s",
                 "walletId":"%s","ownerId":"%s","amount":"%s","currency":"COP","traceparent":"%s"}"""
                .formatted(eventId, at, UUID.randomUUID(), walletId, ownerId, amount, traceparent));
    }

    private static String transfer(UUID eventId, UUID source, UUID target, UUID sourceOwner, UUID targetOwner,
                                   String amount, String at) {
        return envelope("MoneyTransferred", """
                {"eventId":"%s","eventType":"MoneyTransferred","occurredAt":"%s","transferId":"%s",
                 "sourceWalletId":"%s","targetWalletId":"%s","sourceOwnerId":"%s","targetOwnerId":"%s",
                 "amount":"%s","currency":"COP"}"""
                .formatted(eventId, at, UUID.randomUUID(), source, target, sourceOwner, targetOwner, amount));
    }

    private static String envelope(String detailType, String detail) {
        return """
                {"version":"0","id":"%s","detail-type":"%s","source":"wallet-api","account":"000000000000",
                 "time":"2026-12-01T10:00:00Z","region":"us-east-1","resources":[],"detail":%s}"""
                .formatted(UUID.randomUUID(), detailType, detail);
    }
}
