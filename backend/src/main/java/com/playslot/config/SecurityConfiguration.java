package com.playslot.config;

import com.playslot.shared.api.ApiProblemException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.servlet.HandlerExceptionResolver;

@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {

    @Bean
    SecurityFilterChain webSecurity(
        HttpSecurity http, @Qualifier("handlerExceptionResolver") HandlerExceptionResolver resolver
    ) throws Exception {
        var apiRequests = PathPatternRequestMatcher.withDefaults().matcher("/api/**");
        return http.sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .csrf(csrf -> csrf.ignoringRequestMatchers(apiRequests))
            .exceptionHandling(handling -> handling
                .authenticationEntryPoint((request, response, exception) -> {
                    ApiProblemException problem;
                    if (apiRequests.matches(request)) {
                        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
                        problem = new ApiProblemException(HttpStatus.UNAUTHORIZED, "INVALID_ACCESS_TOKEN",
                            "A valid bearer access token is required.");
                    } else {
                        problem = forbidden();
                    }
                    resolver.resolveException(request, response, null, problem);
                })
                .accessDeniedHandler((request, response, exception) ->
                    resolver.resolveException(request, response, null, forbidden())))
            .authorizeHttpRequests(requests -> requests
                .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                .anyRequest().denyAll())
            .build();
    }

    private static ApiProblemException forbidden() {
        return new ApiProblemException(HttpStatus.FORBIDDEN, "FORBIDDEN", "The request is not permitted.");
    }
}
