package com.cardsettlement.mock.bank.common.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class TraceIdFilterTest {

    private final TraceIdFilter filter = new TraceIdFilter();

    @Test
    void populatesAndCleansUpMdcOnNormalRequest() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(TraceIdFilter.HEADER, "valid-trace_01.ok");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> mdcInsideChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> mdcInsideChain.set(MDC.get(TraceIdFilter.MDC_KEY)));

        assertThat(mdcInsideChain.get()).isEqualTo("valid-trace_01.ok");
        assertThat(response.getHeader(TraceIdFilter.HEADER)).isEqualTo("valid-trace_01.ok");
        assertThat(MDC.get(TraceIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void cleansUpMdcWhenDownstreamThrowsException() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(TraceIdFilter.HEADER, "trace-error-case");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThatThrownBy(() -> filter.doFilter(request, response, (req, res) -> {
            assertThat(MDC.get(TraceIdFilter.MDC_KEY)).isEqualTo("trace-error-case");
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(MDC.get(TraceIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void rejectsLogInjectionPayloadWithNewlines() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(TraceIdFilter.HEADER, "abc\r\nFAKE LOG ENTRY");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> {
            String mdc = MDC.get(TraceIdFilter.MDC_KEY);
            assertThat(mdc).matches("[a-f0-9]{32}");
        });

        assertThat(response.getHeader(TraceIdFilter.HEADER)).matches("[a-f0-9]{32}");
        assertThat(MDC.get(TraceIdFilter.MDC_KEY)).isNull();
    }
}
