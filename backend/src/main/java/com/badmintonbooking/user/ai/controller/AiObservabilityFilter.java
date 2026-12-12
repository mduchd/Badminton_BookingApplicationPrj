package com.badmintonbooking.user.ai.controller;

import com.badmintonbooking.common.web.RequestIdFilter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.slf4j.*;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Đo thời gian xử lý luồng AI. Mã yêu cầu do {@link RequestIdFilter} cấp; chỉ tự sinh khi chạy riêng lẻ. */
@Component
public class AiObservabilityFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(AiObservabilityFilter.class);
    private final MeterRegistry metrics;
    public AiObservabilityFilter(MeterRegistry metrics) { this.metrics = metrics; }
    @Override protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/v1/ai/");
    }
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String existing = MDC.get(RequestIdFilter.MDC_KEY);
        String id = existing != null ? existing : UUID.randomUUID().toString();
        if (existing == null) response.setHeader(RequestIdFilter.HEADER, id);
        long start = System.nanoTime();
        try (MDC.MDCCloseable ignored = existing == null ? MDC.putCloseable(RequestIdFilter.MDC_KEY, id) : null) {
            chain.doFilter(request, response);
        } finally {
            long elapsed = System.nanoTime() - start;
            metrics.timer("ai.http.duration", "status", Integer.toString(response.getStatus()))
                    .record(elapsed, TimeUnit.NANOSECONDS);
            log.info("AI request completed: requestId={}, status={}, elapsedMs={}", id, response.getStatus(), TimeUnit.NANOSECONDS.toMillis(elapsed));
        }
    }
}
