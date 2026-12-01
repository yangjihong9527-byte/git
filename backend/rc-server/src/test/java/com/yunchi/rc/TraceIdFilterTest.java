package com.yunchi.rc;

import com.yunchi.rc.web.TraceIdFilter;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TraceIdFilterTest {

    private final TraceIdFilter filter = new TraceIdFilter();
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void traceIdExistsDuringRequestAndIsClearedAfterward() throws Exception {
        AtomicReference<String> observed = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> observed.set(MDC.get("traceId")));

        assertNotNull(observed.get());
        assertFalse(observed.get().isBlank());
        assertNull(MDC.get("traceId"));
        assertEquals(observed.get(), request.getAttribute(TraceIdFilter.TRACE_ID_ATTRIBUTE));
    }

    @Test
    void traceIdIsClearedWhenRequestChainThrows() {
        AtomicReference<String> observed = new AtomicReference<>();

        assertThrows(IOException.class, () -> filter.doFilter(request, response,
                (req, res) -> {
                    observed.set(MDC.get("traceId"));
                    throw new IOException("downstream failed");
                }));

        assertNotNull(observed.get());
        assertNull(MDC.get("traceId"));
    }
}
