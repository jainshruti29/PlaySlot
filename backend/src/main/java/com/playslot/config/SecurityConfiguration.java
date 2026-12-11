package com.playslot.config;

import java.time.Clock;
import java.util.Map;
import java.util.UUID;

import com.playslot.identity.application.port.out.AuthenticationSessions;
import com.playslot.shared.api.ApiProblemException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.web.servlet.HandlerExceptionResolver;

@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
class SecurityConfiguration {
    private static final String SESSION_STORE_UNAVAILABLE = "session_store_unavailable";

    @Bean
    PasswordEncoder passwordEncoder() {
        String version = "pbkdf2-sha256-v1";
        var encoder = new Pbkdf2PasswordEncoder("", 16, 600_000,
            Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256);
        return new DelegatingPasswordEncoder(version, Map.of(version, encoder));
    }

    @Bean
    SecurityFilterChain webSecurity(
        HttpSecurity http, @Qualifier("handlerExceptionResolver") HandlerExceptionResolver resolver,
        JwtDecoder decoder, AuthenticationSessions sessions, Clock clock
    ) throws Exception {
        var paths = PathPatternRequestMatcher.withDefaults();
        var apiRequests = paths.matcher("/api/**");
        var requestsWithOwnAuthentication = new OrRequestMatcher(
            paths.matcher(HttpMethod.POST, "/api/v1/webhooks/razorpay"),
            paths.matcher(HttpMethod.POST, "/api/v1/auth/register"),
            paths.matcher(HttpMethod.POST, "/api/v1/auth/login"),
            paths.matcher(HttpMethod.POST, "/api/v1/auth/refresh"),
            paths.matcher(HttpMethod.POST, "/api/v1/auth/logout"),
            paths.matcher(HttpMethod.POST, "/api/v1/auth/email-verification/request"),
            paths.matcher(HttpMethod.POST, "/api/v1/auth/email-verification/confirm"),
            paths.matcher(HttpMethod.POST, "/api/v1/auth/password-reset/request"),
            paths.matcher(HttpMethod.POST, "/api/v1/auth/password-reset/confirm"));
        var bearer = new DefaultBearerTokenResolver();
        bearer.setAllowFormEncodedBodyParameter(false);
        bearer.setAllowUriQueryParameter(false);
        AuthenticationEntryPoint entryPoint = (request, response, exception) -> {
            ApiProblemException problem = forbidden();
            if (apiRequests.matches(request)) {
                response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
                if (exception instanceof OAuth2AuthenticationException oauth
                    && SESSION_STORE_UNAVAILABLE.equals(oauth.getError().getErrorCode())) {
                    problem = new ApiProblemException(HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE",
                        "Session verification is temporarily unavailable.");
                } else {
                    response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
                    problem = new ApiProblemException(HttpStatus.UNAUTHORIZED, "INVALID_ACCESS_TOKEN",
                        "A valid bearer access token is required.");
                }
            }
            resolver.resolveException(request, response, null, problem);
        };
        return http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .formLogin(AbstractHttpConfigurer::disable)
            .httpBasic(AbstractHttpConfigurer::disable)
            .logout(AbstractHttpConfigurer::disable)
            // API credentials are explicitly sent in a header or JSON body. Cookies confer no authority.
            .csrf(csrf -> csrf.ignoringRequestMatchers(apiRequests))
            .exceptionHandling(handling -> handling
                .authenticationEntryPoint(entryPoint)
                .accessDeniedHandler((request, response, exception) ->
                    resolver.resolveException(request, response, null, forbidden())))
            .oauth2ResourceServer(oauth -> oauth.authenticationEntryPoint(entryPoint)
                .bearerTokenResolver(request -> requestsWithOwnAuthentication.matches(request) ? null : bearer.resolve(request))
                .jwt(jwt -> jwt.decoder(decoder).jwtAuthenticationConverter(token -> {
                    try {
                        var roles = sessions.activeRoles(UUID.fromString(token.getSubject()),
                            UUID.fromString(token.getClaimAsString("sid")), clock.instant())
                            .orElseThrow(() -> new InvalidBearerTokenException("The session is invalid."));
                        var authorities = roles.stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList();
                        return new JwtAuthenticationToken(token, authorities);
                    } catch (DataAccessResourceFailureException | TransientDataAccessException unavailable) {
                        throw new OAuth2AuthenticationException(new OAuth2Error(SESSION_STORE_UNAVAILABLE), unavailable);
                    }
                })))
            .authorizeHttpRequests(requests -> requests
                .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                .requestMatchers(requestsWithOwnAuthentication).permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/me").authenticated()
                .requestMatchers(HttpMethod.PATCH, "/api/v1/me").authenticated()
                .requestMatchers(HttpMethod.POST, "/api/v1/me/password").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/v1/venues/{venueId}").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/venues/{venueId}/availability", "/api/v1/courts/{courtId}/slots").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/discovery/venues", "/api/v1/discovery/sports").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/venues/{venueId}/media/{mediaId}").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/partner/onboarding").hasRole("CUSTOMER")
                .requestMatchers(HttpMethod.GET, "/api/v1/partner/onboarding").authenticated()
                .requestMatchers("/api/v1/partner/venues/**").hasRole("PARTNER")
                .requestMatchers(HttpMethod.GET, "/api/v1/partner/venues", "/api/v1/partner/venue-options").hasRole("PARTNER")
                .requestMatchers(HttpMethod.GET, "/api/v1/bookings", "/api/v1/bookings/{bookingId}").hasRole("CUSTOMER")
                .requestMatchers(HttpMethod.GET, "/api/v1/me/payments", "/api/v1/bookings/{bookingId}/receipt")
                    .hasRole("CUSTOMER")
                .requestMatchers(HttpMethod.GET, "/api/v1/me/support-cases", "/api/v1/me/support-cases/**")
                    .hasRole("CUSTOMER")
                .requestMatchers(HttpMethod.POST, "/api/v1/me/support-cases", "/api/v1/me/support-cases/{caseId}/comments")
                    .hasRole("CUSTOMER")
                .requestMatchers(HttpMethod.GET, "/api/v1/bookings/{bookingId}/payment-orders/{paymentId}").hasRole("CUSTOMER")
                .requestMatchers(HttpMethod.POST, "/api/v1/booking-quotes", "/api/v1/bookings",
                    "/api/v1/bookings/{bookingId}/payment-orders").hasRole("CUSTOMER")
                .requestMatchers(HttpMethod.POST, "/api/v1/bookings/{bookingId}/cancellations")
                    .hasAnyRole("CUSTOMER", "PARTNER")
                .requestMatchers(HttpMethod.POST, "/api/v1/venues", "/api/v1/venues/{venueId}/courts",
                    "/api/v1/courts/{courtId}/maintenance-blocks", "/api/v1/courts/{courtId}/walk-ins").hasRole("PARTNER")
                .requestMatchers(HttpMethod.PATCH, "/api/v1/venues/{venueId}",
                    "/api/v1/venues/{venueId}/courts/{courtId}").hasRole("PARTNER")
                .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                .anyRequest().denyAll())
            .build();
    }

    private static ApiProblemException forbidden() {
        return new ApiProblemException(HttpStatus.FORBIDDEN, "FORBIDDEN", "The request is not permitted.");
    }
}
