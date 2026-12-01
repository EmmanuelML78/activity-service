package io.github.emmanuelml78.activityservice.activity.infrastructure.web;

import io.github.emmanuelml78.activityservice.activity.application.port.in.ActivityQueries;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Duration;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

/**
 * The caller's own activity. There is no user or wallet id in the URL: the owner
 * is always the subject of the JWT issued by wallet-api, so nobody can ask for
 * someone else's feed.
 */
@RestController
@RequestMapping("/api/activity")
@SecurityRequirement(name = "bearer")
class ActivityController {

    /** Idle connections are closed by proxies and load balancers; a comment keeps them open. */
    private static final Duration HEARTBEAT = Duration.ofSeconds(15);

    private final ActivityQueries queries;

    ActivityController(ActivityQueries queries) {
        this.queries = queries;
    }

    @GetMapping
    @Operation(summary = "Latest activity of the authenticated user, newest first")
    Flux<ActivityResponse> recent(@AuthenticationPrincipal Jwt jwt,
                                  @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return queries.recent(ownerOf(jwt), limit).map(ActivityResponse::from);
    }

    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Live activity of the authenticated user (Server-Sent Events)")
    Flux<ServerSentEvent<ActivityResponse>> stream(@AuthenticationPrincipal Jwt jwt) {
        Flux<ServerSentEvent<ActivityResponse>> activity = queries.live(ownerOf(jwt))
                .map(entry -> ServerSentEvent.builder(ActivityResponse.from(entry))
                        .id(entry.id())
                        .event("activity")
                        .build());
        Flux<ServerSentEvent<ActivityResponse>> heartbeat = Flux.interval(HEARTBEAT)
                .map(tick -> ServerSentEvent.<ActivityResponse>builder().comment("heartbeat").build());
        // The first comment flushes the response headers right away, so the client
        // knows the stream is open before any activity happens.
        return Flux.concat(Flux.just(ServerSentEvent.<ActivityResponse>builder().comment("connected").build()),
                activity.mergeWith(heartbeat));
    }

    private static UUID ownerOf(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
