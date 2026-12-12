package com.badmintonbooking.booking;

import com.badmintonbooking.booking.service.PayOsHelper;
import com.badmintonbooking.booking.service.PayOsHelper.ErrorType;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Gọi payOS thật qua HTTP tới máy chủ giả trên localhost: kiểm tra phân loại lỗi và thử lại. */
class PayOsHelperTest {
    private HttpServer server;
    private final AtomicInteger calls = new AtomicInteger();
    private final List<Integer> script = new CopyOnWriteArrayList<>();
    private final List<String> bodies = new CopyOnWriteArrayList<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/v2/payment-requests", exchange -> {
            int n = calls.getAndIncrement();
            int status = n < script.size() ? script.get(n) : 200;
            String body = n < bodies.size() ? bodies.get(n) : "{}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private PayOsHelper helper() {
        return helperFor("http://127.0.0.1:" + server.getAddress().getPort());
    }

    private static PayOsHelper helperFor(String baseUrl) {
        try {
            var ctor = PayOsHelper.class.getDeclaredConstructor(HttpClient.class, String.class, long.class);
            ctor.setAccessible(true);
            return ctor.newInstance(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build(), baseUrl, 1L);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private PayOsHelper.PayOsPaymentLinkResult create(PayOsHelper helper) {
        return helper.createPaymentLink("id", "key", "checksum", 1001L, 120000L, "SMC 1", "https://x/ok", "https://x/cancel");
    }

    private static final String OK_BODY =
            "{\"code\":\"00\",\"desc\":\"success\",\"data\":{\"checkoutUrl\":\"https://pay.payos.vn/web/abc\","
                    + "\"qrCode\":\"000201-qr\",\"paymentLinkId\":\"abc123\"}}";

    @Test
    void successOnFirstCall() {
        bodies.add(OK_BODY);
        var result = create(helper());
        assertTrue(result.success());
        assertEquals(ErrorType.NONE, result.errorType());
        assertEquals("https://pay.payos.vn/web/abc", result.checkoutUrl());
        assertEquals(1, calls.get());
    }

    @Test
    void transientServerErrorIsRetriedThenSucceeds() {
        script.addAll(List.of(503, 502, 200));
        bodies.addAll(List.of("{}", "{}", OK_BODY));
        var result = create(helper());
        assertTrue(result.success());
        assertEquals(3, calls.get());
    }

    @Test
    void persistentServerErrorStopsAtMaxAttemptsAsConnectionFailure() {
        script.addAll(List.of(503, 503, 503, 503, 503));
        var result = create(helper());
        assertFalse(result.success());
        assertEquals(ErrorType.CONNECTION, result.errorType());
        assertEquals(3, calls.get());
    }

    @Test
    void rateLimitIsTreatedAsTransient() {
        script.addAll(List.of(429, 200));
        bodies.addAll(List.of("{}", OK_BODY));
        assertTrue(create(helper()).success());
        assertEquals(2, calls.get());
    }

    @Test
    void businessRejectionIsNotRetried() {
        script.add(200);
        bodies.add("{\"code\":\"231\",\"desc\":\"Đơn hàng đã tồn tại\"}");
        var result = create(helper());
        assertFalse(result.success());
        assertEquals(ErrorType.BUSINESS, result.errorType());
        assertEquals("Đơn hàng đã tồn tại", result.message());
        assertEquals(1, calls.get());
    }

    @Test
    void clientErrorIsBusinessAndNotRetried() {
        script.add(400);
        bodies.add("{\"code\":\"20\",\"desc\":\"Dữ liệu không hợp lệ\"}");
        var result = create(helper());
        assertEquals(ErrorType.BUSINESS, result.errorType());
        assertEquals(1, calls.get());
    }

    @Test
    void refusedConnectionIsConnectionFailure() {
        int port = server.getAddress().getPort();
        server.stop(0);
        var result = create(helperFor("http://127.0.0.1:" + port));
        assertFalse(result.success());
        assertEquals(ErrorType.CONNECTION, result.errorType());
        assertEquals(0, calls.get());
    }

    @Test
    void missingKeysAreConfigErrorWithoutAnyCall() {
        var result = helper().createPaymentLink("", "key", "checksum", 1L, 1000L, "d", "r", "c");
        assertEquals(ErrorType.CONFIG, result.errorType());
        assertEquals(0, calls.get());
    }
}
