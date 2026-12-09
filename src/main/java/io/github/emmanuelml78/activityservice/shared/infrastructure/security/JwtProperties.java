package io.github.emmanuelml78.activityservice.shared.infrastructure.security;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * How to verify the JWTs issued by wallet-api: its public keys, published as a
 * JWKS, and the expected issuer. The service holds no secret, so it can verify
 * tokens but never create one. It refuses to start without the JWKS URL.
 */
@Validated
@ConfigurationProperties("activity.security.jwt")
public record JwtProperties(
        @NotBlank(message = "is required: set JWT_JWK_SET_URI to wallet-api's /.well-known/jwks.json")
        String jwkSetUri,
        @NotBlank String issuer) {
}
