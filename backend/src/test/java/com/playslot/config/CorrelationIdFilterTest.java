package com.playslot.config;

import java.util.UUID;

import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CorrelationIdFilterTest {

    @Test
    void restoresThePreviousMdcWhenProcessingThrows() {
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        String previous = UUID.randomUUID().toString();
        MDC.put("traceId", previous);

        try {
            assertThatThrownBy(() -> new CorrelationIdFilter().doFilter(request, response, (incoming, outgoing) -> {
                String header = response.getHeader(CorrelationIdFilter.HEADER);
                assertThat(header).isNotBlank().isNotEqualTo(previous);
                assertThat(incoming.getAttribute(CorrelationIdFilter.ATTRIBUTE)).isEqualTo(header);
                assertThat(MDC.get("traceId")).isEqualTo(header);
                throw new ServletException("test failure");
            })).isInstanceOf(ServletException.class);
            assertThat(MDC.get("traceId")).isEqualTo(previous);
        } finally {
            MDC.remove("traceId");
        }
    }
}
