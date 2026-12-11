package by.bsuir.kyrsach4;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

@ExtendWith(OutputCaptureExtension.class)
class RequestTraceFilterTest {
    @AfterEach void clearContext() { MDC.clear(); }

    @Test
    void restoresParentCorrelationAndUsesTemplateInsteadOfPrivatePath(CapturedOutput output) throws Exception {
        MDC.put("requestId", "parent-request");
        var request = new MockHttpServletRequest("GET", "/api/analyses/private-user-value");
        var response = new MockHttpServletResponse();
        new RequestTraceFilter().doFilter(request, response, (incoming, outgoing) -> {
            assertThat(MDC.get("requestId")).isEqualTo(response.getHeader("X-Request-ID"));
            request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/analyses/{id}");
        });
        assertThat(UUID.fromString(response.getHeader("X-Request-ID"))).isNotNull();
        assertThat(MDC.get("requestId")).isEqualTo("parent-request");
        assertThat(output.getOut()).contains("route=/api/analyses/{id}").doesNotContain("private-user-value");
    }

    @Test
    void clearsCorrelationOnFailureAndDoesNotLogExceptionContent(CapturedOutput output) {
        var request = new MockHttpServletRequest("POST", "/api/auth/login");
        var response = new MockHttpServletResponse();
        var error = new IllegalStateException("private-password-canary");
        assertThatThrownBy(() -> new RequestTraceFilter().doFilter(request, response,
                (incoming, outgoing) -> { throw error; })).isSameAs(error);
        assertThat(MDC.get("requestId")).isNull();
        assertThat(output.getOut()).contains("status=500").doesNotContain("private-password-canary");
    }
}
