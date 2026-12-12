package com.badmintonbooking.common;

import com.badmintonbooking.common.web.RequestIdFilter;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class RequestIdFilterTest {
    private final RequestIdFilter filter = new RequestIdFilter();

    @Test
    void generatesIdExposesItInMdcAndHeaderThenClearsMdc() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/facilities");
        var response = new MockHttpServletResponse();
        AtomicReference<String> seenInChain = new AtomicReference<>();
        FilterChain chain = (req, res) -> seenInChain.set(MDC.get(RequestIdFilter.MDC_KEY));

        filter.doFilter(request, response, chain);

        String header = response.getHeader(RequestIdFilter.HEADER);
        assertNotNull(header);
        assertEquals(header, seenInChain.get());
        assertNull(MDC.get(RequestIdFilter.MDC_KEY));
    }

    @Test
    void keepsSafeClientSuppliedId() throws Exception {
        var request = new MockHttpServletRequest("POST", "/api/bookings");
        request.addHeader(RequestIdFilter.HEADER, "client-req-12345");
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> { });

        assertEquals("client-req-12345", response.getHeader(RequestIdFilter.HEADER));
    }

    @Test
    void replacesUnsafeClientSuppliedId() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/facilities");
        request.addHeader(RequestIdFilter.HEADER, "bad id\r\nInjected: yes");
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> { });

        String header = response.getHeader(RequestIdFilter.HEADER);
        assertNotNull(header);
        assertFalse(header.contains("Injected"));
    }

    @Test
    void mdcIsClearedEvenWhenChainFails() {
        var request = new MockHttpServletRequest("GET", "/api/facilities");
        var response = new MockHttpServletResponse();

        assertThrows(IllegalStateException.class, () -> filter.doFilter(request, response, (req, res) -> {
            throw new IllegalStateException("boom");
        }));
        assertNull(MDC.get(RequestIdFilter.MDC_KEY));
    }
}
