package io.github.emmanuelml78.activityservice.activity.infrastructure.messaging;

import io.github.emmanuelml78.activityservice.activity.application.port.in.RecordActivityUseCase;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.transport.ReceiverContext;
import io.micrometer.tracing.handler.TracingObservationHandler;
import java.time.Duration;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;

/**
 * Consumes wallet events from SQS without blocking a thread.
 *
 * <p>A reactive loop long-polls the queue, processes up to {@value #CONCURRENCY}
 * messages at a time and deletes each one only after it was recorded. A message
 * that fails is not deleted: SQS makes it visible again after the visibility
 * timeout and, after a few failed attempts, the queue's redrive policy moves it
 * to a dead-letter queue. Delivery is therefore at-least-once, which the use case
 * absorbs by being idempotent.
 *
 * <p>Each message is processed in one observation, which gives both a consumer
 * span and a timer. The span continues the trace wallet-api recorded with the
 * event, so a deposit and its activity entry show up as one trace across both
 * services. The timer ({@code wallet.event.process}) counts messages by outcome
 * ({@code processed}, {@code ignored}, {@code failed}) and measures how long they take.
 */
class SqsWalletEventListener implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(SqsWalletEventListener.class);

    /** SQS returns at most 10 messages per receive call. */
    private static final int BATCH_SIZE = 10;
    private static final int CONCURRENCY = 10;
    private static final String OUTCOME = "outcome";

    private final SqsAsyncClient sqs;
    private final WalletEventParser parser;
    private final RecordActivityUseCase recordActivity;
    private final SqsProperties properties;
    private final ObservationRegistry observations;

    private volatile Disposable subscription;

    SqsWalletEventListener(SqsAsyncClient sqs, WalletEventParser parser, RecordActivityUseCase recordActivity,
                           SqsProperties properties, ObservationRegistry observations) {
        this.sqs = sqs;
        this.parser = parser;
        this.recordActivity = recordActivity;
        this.properties = properties;
        this.observations = observations;
    }

    @Override
    public void start() {
        subscription = Mono.defer(this::receive)
                .flatMapIterable(ReceiveMessageResponse::messages)
                .flatMap(this::handle, CONCURRENCY)
                .repeat()
                // Network or permission errors: back off instead of spinning, and keep going.
                .retryWhen(Retry.backoff(Long.MAX_VALUE, Duration.ofSeconds(1)).maxBackoff(Duration.ofSeconds(30))
                        .doBeforeRetry(signal -> log.warn("Polling {} failed, retrying: {}", properties.queueUrl(),
                                signal.failure().toString())))
                .subscribe();
        log.info("Listening for wallet events on {}", properties.queueUrl());
    }

    @Override
    public void stop() {
        Disposable current = subscription;
        if (current != null) {
            current.dispose();
        }
    }

    @Override
    public boolean isRunning() {
        Disposable current = subscription;
        return current != null && !current.isDisposed();
    }

    private Mono<ReceiveMessageResponse> receive() {
        return Mono.fromFuture(() -> sqs.receiveMessage(request -> request
                .queueUrl(properties.queueUrl())
                .maxNumberOfMessages(BATCH_SIZE)
                .waitTimeSeconds((int) properties.waitTime().toSeconds())));
    }

    private Flux<Void> handle(Message message) {
        // The tracing handler continues the trace in the carrier; without a traceparent it starts a new one.
        ReceiverContext<Map<String, String>> context = new ReceiverContext<>(Map::get);
        context.setCarrier(parser.traceContext(message.body()));
        Observation observation = Observation.createNotStarted("wallet.event.process", () -> context, observations)
                .contextualName("process wallet-event")
                .lowCardinalityKeyValue("messaging.system", "aws_sqs")
                // Overwritten below; a default keeps the tag set identical if processing is cancelled early.
                .lowCardinalityKeyValue(OUTCOME, "cancelled")
                .highCardinalityKeyValue("messaging.message.id", message.messageId())
                .start();
        return Mono.defer(() -> parser.parse(message.body())
                        .map(event -> {
                            observation.lowCardinalityKeyValue(OUTCOME, "processed");
                            return recordActivity.record(event);
                        })
                        .orElseGet(() -> {
                            observation.lowCardinalityKeyValue(OUTCOME, "ignored");
                            log.debug("Ignoring message {} with an unknown event type", message.messageId());
                            return Mono.empty();
                        }))
                .then(Mono.defer(() -> delete(message)))
                .onErrorResume(error -> {
                    observation.lowCardinalityKeyValue(OUTCOME, "failed");
                    observation.error(error);
                    log.warn("Could not process message {} (trace {}); it will be redelivered: {}",
                            message.messageId(), traceId(context), error.toString());
                    return Mono.empty();
                })
                .doFinally(signal -> observation.stop())
                .flux();
    }

    private static String traceId(Observation.Context context) {
        TracingObservationHandler.TracingContext tracing = context.get(TracingObservationHandler.TracingContext.class);
        return tracing == null || tracing.getSpan() == null ? "-" : tracing.getSpan().context().traceId();
    }

    private Mono<Void> delete(Message message) {
        return Mono.fromFuture(() -> sqs.deleteMessage(request -> request
                .queueUrl(properties.queueUrl())
                .receiptHandle(message.receiptHandle()))).then();
    }
}
