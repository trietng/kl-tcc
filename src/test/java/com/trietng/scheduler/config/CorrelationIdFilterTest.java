package com.trietng.scheduler.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CorrelationIdFilterTest {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @Test
    void echoesIncomingRequestIdInMdcAndResponseHeaderAndClearsMdcAfterChain() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/dealerships");
        request.addHeader("X-Request-ID", "  req-12345-abc  ");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> mdcInsideChain = new AtomicReference<>();

        FilterChain chain = (req, res) -> mdcInsideChain.set(MDC.get("requestId"));

        filter.doFilter(request, response, chain);

        assertThat(mdcInsideChain.get()).isEqualTo("req-12345-abc");
        assertThat(response.getHeader("X-Request-ID")).isEqualTo("req-12345-abc");
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void capsIncomingRequestIdAt128CharactersAndSanitizesControlCharacters() throws ServletException, IOException {
        String raw = "ab\r\n" + "x".repeat(200);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/service-types");
        request.addHeader("X-Request-ID", raw);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> mdcInsideChain = new AtomicReference<>();

        FilterChain chain = (req, res) -> mdcInsideChain.set(MDC.get("requestId"));

        filter.doFilter(request, response, chain);

        String expected = ("ab" + "x".repeat(200)).substring(0, 128);
        assertThat(mdcInsideChain.get()).isEqualTo(expected).hasSize(128);
        assertThat(response.getHeader("X-Request-ID")).isEqualTo(expected).hasSize(128);
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void generatesUuidWhenRequestIdHeaderIsMissing() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/appointments");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> mdcInsideChain = new AtomicReference<>();

        FilterChain chain = (req, res) -> mdcInsideChain.set(MDC.get("requestId"));

        filter.doFilter(request, response, chain);

        String generated = response.getHeader("X-Request-ID");
        assertThat(generated).isNotBlank();
        assertThat(UUID.fromString(generated)).isNotNull();
        assertThat(mdcInsideChain.get()).isEqualTo(generated);
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void generatesUuidWhenRequestIdHeaderIsBlank() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/appointments");
        request.addHeader("X-Request-ID", "   \t  ");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> mdcInsideChain = new AtomicReference<>();

        FilterChain chain = (req, res) -> mdcInsideChain.set(MDC.get("requestId"));

        filter.doFilter(request, response, chain);

        String generated = response.getHeader("X-Request-ID");
        assertThat(generated).isNotBlank();
        assertThat(UUID.fromString(generated)).isNotNull();
        assertThat(mdcInsideChain.get()).isEqualTo(generated);
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void clearsMdcWhenFilterChainThrowsRuntimeException() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/appointments");
        request.addHeader("X-Request-ID", "req-boom-999");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> mdcInsideChain = new AtomicReference<>();

        FilterChain chain = (req, res) -> {
            mdcInsideChain.set(MDC.get("requestId"));
            throw new RuntimeException("simulated failure");
        };

        assertThatThrownBy(() -> filter.doFilter(request, response, chain))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("simulated failure");

        assertThat(mdcInsideChain.get()).isEqualTo("req-boom-999");
        assertThat(response.getHeader("X-Request-ID")).isEqualTo("req-boom-999");
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void preservesHighestPrecedenceOrder() {
        Order order = CorrelationIdFilter.class.getAnnotation(Order.class);
        assertThat(order).isNotNull();
        assertThat(order.value()).isEqualTo(Ordered.HIGHEST_PRECEDENCE);
    }
}
