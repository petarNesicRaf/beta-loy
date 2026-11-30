package com.beta.loyalty.observability;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequestLoggingFilterTest {

    private final Logger filterLogger = (Logger) LoggerFactory.getLogger(RequestLoggingFilter.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeEach
    void attachAppender() {
        appender.start();
        filterLogger.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        filterLogger.detachAppender(appender);
        MDC.clear();
    }

    private RequestLoggingFilter filter(boolean requestLogging, long slowMs) {
        return new RequestLoggingFilter(new ObservabilityProperties(requestLogging, slowMs));
    }

    @Test
    void generatesRequestIdExposesItInMdcAndResponseHeaderThenClearsIt() throws Exception {
        AtomicReference<String> seenInChain = new AtomicReference<>();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter(true, 1000).doFilter(new MockHttpServletRequest("GET", "/api/v1/venues"), response,
                (req, res) -> seenInChain.set(MDC.get(RequestLoggingFilter.MDC_REQUEST_ID)));

        String header = response.getHeader("X-Request-Id");
        assertThat(header).isNotBlank();
        assertThat(seenInChain.get()).isEqualTo(header);
        assertThat(MDC.get(RequestLoggingFilter.MDC_REQUEST_ID)).as("MDC cleaned up afterwards").isNull();
    }

    @Test
    void honoursASafeIncomingRequestId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/venues");
        request.addHeader("X-Request-Id", "client-req-12345");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter(true, 1000).doFilter(request, response, new MockFilterChain());

        assertThat(response.getHeader("X-Request-Id")).isEqualTo("client-req-12345");
    }

    @Test
    void replacesAnUnsafeIncomingRequestId() throws Exception {
        for (String bad : new String[]{"short", "has spaces in it 12345", "line\nbreak-injected-12345", "x".repeat(200)}) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/venues");
            request.addHeader("X-Request-Id", bad);
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter(true, 1000).doFilter(request, response, new MockFilterChain());

            assertThat(response.getHeader("X-Request-Id")).as("for %s", bad).isNotEqualTo(bad).hasSize(36);
        }
    }

    @Test
    void accessLogContainsMethodPathStatusDurationAndUserButNotTheQueryString() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/customer/receipts/claim");
        request.setQueryString("token=secret");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter(true, 1000).doFilter(request, response, (req, res) -> {
            MDC.put(RequestLoggingFilter.MDC_USER_ID, "user-42"); // as JwtAuthFilter would
            ((MockHttpServletResponse) res).setStatus(201);
        });

        assertThat(appender.list).hasSize(1);
        ILoggingEvent event = appender.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.INFO);
        assertThat(event.getFormattedMessage())
                .contains("method=POST", "path=/api/v1/customer/receipts/claim", "status=201", "userId=user-42")
                .containsPattern("durationMs=\\d+")
                .doesNotContain("secret");
        assertThat(MDC.get(RequestLoggingFilter.MDC_USER_ID)).as("user cleared too").isNull();
    }

    @Test
    void serverErrorsLogAtErrorAndSlowRequestsAtWarn() throws Exception {
        MockHttpServletResponse serverError = new MockHttpServletResponse();
        filter(true, 1000).doFilter(new MockHttpServletRequest("GET", "/api/v1/x"), serverError,
                (req, res) -> ((MockHttpServletResponse) res).setStatus(503));

        filter(true, 1).doFilter(new MockHttpServletRequest("GET", "/api/v1/y"), new MockHttpServletResponse(),
                (req, res) -> {
                    try {
                        Thread.sleep(20);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });

        assertThat(appender.list.get(0).getLevel()).isEqualTo(Level.ERROR);
        assertThat(appender.list.get(1).getLevel()).isEqualTo(Level.WARN);
        assertThat(appender.list.get(1).getFormattedMessage()).contains("SLOW");
    }

    @Test
    void exceptionEscapingTheChainIsLoggedAs500AndRethrownWithMdcCleared() {
        assertThatThrownBy(() -> filter(true, 1000).doFilter(
                new MockHttpServletRequest("GET", "/api/v1/boom"), new MockHttpServletResponse(),
                (req, res) -> {
                    throw new ServletException("boom");
                })).isInstanceOf(ServletException.class);

        assertThat(appender.list).hasSize(1);
        assertThat(appender.list.get(0).getLevel()).isEqualTo(Level.ERROR);
        assertThat(appender.list.get(0).getFormattedMessage()).contains("status=500");
        assertThat(MDC.get(RequestLoggingFilter.MDC_REQUEST_ID)).isNull();
    }

    @Test
    void quietPathsAndDisabledLoggingProduceNoAccessLogButStillGetAnId() throws Exception {
        MockHttpServletResponse actuator = new MockHttpServletResponse();
        filter(true, 1000).doFilter(new MockHttpServletRequest("GET", "/actuator/health"), actuator, new MockFilterChain());

        MockHttpServletResponse disabled = new MockHttpServletResponse();
        filter(false, 1000).doFilter(new MockHttpServletRequest("GET", "/api/v1/venues"), disabled, new MockFilterChain());

        assertThat(appender.list).isEmpty();
        assertThat(actuator.getHeader("X-Request-Id")).isNotBlank();
        assertThat(disabled.getHeader("X-Request-Id")).isNotBlank();
    }
}
