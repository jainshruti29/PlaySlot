package com.playslot.config;

import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.playslot.identity.application.port.out.AccessTokens;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

@Configuration(proxyBeanMethods = false)
class AccessTokenConfiguration {

    private static final MacAlgorithm ALGORITHM = MacAlgorithm.HS256;
    private static final String TOKEN_TYPE = "playslot-access";

    @Bean
    SecretKey accessSigningKey(@Value("${PLAYSLOT_JWT_SECRET_BASE64:}") String encoded) {
        byte[] key;
        try {
            key = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException ignored) {
            throw new IllegalStateException("PLAYSLOT_JWT_SECRET_BASE64 must be valid Base64.");
        }
        if (key.length < 32) {
            throw new IllegalStateException("PLAYSLOT_JWT_SECRET_BASE64 must contain at least 32 random bytes.");
        }
        return new SecretKeySpec(key, "HmacSHA256");
    }

    @Bean
    AccessTokens accessTokens(SecretKey key, @Value("${playslot.auth.issuer}") String issuer,
                              @Value("${playslot.auth.audience}") String audience) {
        var encoder = NimbusJwtEncoder.withSecretKey(key).algorithm(ALGORITHM).build();
        var header = JwsHeader.with(ALGORITHM).type("JWT").build();
        return (userId, sessionId, now) -> {
            var claims = JwtClaimsSet.builder().issuer(issuer).audience(List.of(audience))
                .subject(userId.toString()).claim("sid", sessionId.toString()).claim("token_use", TOKEN_TYPE)
                .id(UUID.randomUUID().toString()).issuedAt(now).notBefore(now)
                .expiresAt(now.plusSeconds(AccessTokens.LIFETIME_SECONDS)).build();
            return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        };
    }

    @Bean
    JwtDecoder accessTokenDecoder(SecretKey key, Clock clock, @Value("${playslot.auth.issuer}") String issuer,
                                  @Value("${playslot.auth.audience}") String audience) {
        var decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(ALGORITHM).build();
        var timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setClock(clock);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
            new JwtIssuerValidator(issuer), timestamps, jwt -> validateClaims(jwt, clock, audience)));
        return decoder;
    }

    private static OAuth2TokenValidatorResult validateClaims(Jwt jwt, Clock clock, String audience) {
        var issued = jwt.getIssuedAt();
        var expires = jwt.getExpiresAt();
        if (issued != null && expires != null && !issued.isAfter(clock.instant())
            && expires.isAfter(clock.instant()) && expires.isAfter(issued)
            && !expires.isAfter(issued.plusSeconds(AccessTokens.LIFETIME_SECONDS))
            && jwt.getAudience() != null && jwt.getAudience().contains(audience)
            && TOKEN_TYPE.equals(jwt.getClaims().get("token_use"))
            && isUuid(jwt.getClaims().get("sub")) && isUuid(jwt.getClaims().get("sid"))
            && isUuid(jwt.getClaims().get("jti"))) {
            return OAuth2TokenValidatorResult.success();
        }
        return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
    }

    private static boolean isUuid(Object value) {
        if (!(value instanceof String text)) {
            return false;
        }
        try {
            return UUID.fromString(text).toString().equals(text);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }
}
