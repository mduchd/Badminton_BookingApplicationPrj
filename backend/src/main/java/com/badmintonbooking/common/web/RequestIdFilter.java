package com.badmintonbooking.common.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Gán mã yêu cầu cho mọi request. Mã này:
 * <ul>
 *   <li>lấy từ header {@code X-Request-ID} của client nếu hợp lệ, ngược lại sinh mới;</li>
 *   <li>trả lại trong header phản hồi {@code X-Request-ID};</li>
 *   <li>nằm trong MDC ({@code requestId}) nên xuất hiện ở mọi dòng log của request đó,
 *       kể cả log gọi payOS, xử lý webhook và lỗi.</li>
 * </ul>
 * Chạy trước Spring Security nên các phản hồi 401/403 cũng có mã.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Request-ID";
    public static final String MDC_KEY = "requestId";
    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9._-]{8,64}");
    private static final Logger log = LoggerFactory.getLogger(RequestIdFilter.class);

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return uri.startsWith("/actuator/") || uri.startsWith("/ws");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String id = resolveId(request.getHeader(HEADER));
        response.setHeader(HEADER, id);
        long start = System.nanoTime();
        try (MDC.MDCCloseable ignored = MDC.putCloseable(MDC_KEY, id)) {
            chain.doFilter(request, response);
        } finally {
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;
            // Chỉ ghi đường dẫn, không ghi query string để tránh lộ token hoặc dữ liệu cá nhân.
            // Đặt trong try-with-resources đã đóng MDC, nên ghi mã thủ công.
            log.info("HTTP {} {} -> {} ({} ms) requestId={}", request.getMethod(), request.getRequestURI(),
                    response.getStatus(), elapsedMs, id);
        }
    }

    static String resolveId(String incoming) {
        if (incoming != null && SAFE_ID.matcher(incoming).matches()) return incoming;
        return UUID.randomUUID().toString();
    }
}
