package io.github.emmanuelml78.activityservice.shared.infrastructure.security;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * How to verify the JWTs issued by wallet-api: the same HMAC secret and issuer.
 * The service refuses to start without a secret of at least 32 bytes.
 */
@Validated
@ConfigurationProperties("activity.security.jwt")
public record JwtProperties(
        @NotBlank(message = "is required: set the JWT_SECRET environment variable")
        @Size(min = 32, message = "must be at least 32 characters")
        String secret,
        @NotBlank String issuer) {
}
