package com.badmintonbooking.booking.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class PayOsHelper {

    private static final Logger log = LoggerFactory.getLogger(PayOsHelper.class);

    static final String DEFAULT_BASE_URL = "https://api-merchant.payos.vn";
    /** Số lần gọi tối đa cho một thao tác tạo link (1 lần đầu + 2 lần thử lại). */
    static final int MAX_ATTEMPTS = 3;
    private static final long DEFAULT_BACKOFF_MILLIS = 400;

    /** Phân loại kết quả lỗi để tầng gọi phản hồi đúng mã HTTP cho client. */
    public enum ErrorType {
        /** Không có lỗi. */
        NONE,
        /** Thiếu cấu hình khoá payOS. */
        CONFIG,
        /** payOS trả lời nhưng từ chối yêu cầu (dữ liệu sai, mã đơn trùng...). Gọi lại y nguyên sẽ không khá hơn. */
        BUSINESS,
        /** Không liên lạc được với payOS: hết thời gian chờ, mất kết nối, HTTP 5xx/429. Có thể thử lại sau. */
        CONNECTION
    }

    public record PayOsPaymentLinkResult(
            boolean success,
            String checkoutUrl,
            String qrCode,
            String paymentLinkId,
            String message,
            ErrorType errorType
    ) {
        public PayOsPaymentLinkResult(boolean success, String checkoutUrl, String qrCode, String paymentLinkId, String message) {
            this(success, checkoutUrl, qrCode, paymentLinkId, message, success ? ErrorType.NONE : ErrorType.BUSINESS);
        }

        static PayOsPaymentLinkResult failure(ErrorType type, String message) {
            return new PayOsPaymentLinkResult(false, null, null, null, message, type);
        }
    }

    private final HttpClient client;
    private final String baseUrl;
    private final long backoffMillis;

    @Autowired
    public PayOsHelper() {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build(), DEFAULT_BASE_URL, DEFAULT_BACKOFF_MILLIS);
    }

    PayOsHelper(HttpClient client, String baseUrl, long backoffMillis) {
        this.client = client;
        this.baseUrl = baseUrl;
        this.backoffMillis = backoffMillis;
    }

    /**
     * Tạo mã HMAC_SHA256 để xác thực signature từ Webhook payOS
     */
    public String calculateHmacSha256(String data, String key) {
        try {
            Mac hmacSha256 = Mac.getInstance("HmacSHA256");
            SecretKeySpec secretKey = new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
            hmacSha256.init(secretKey);
            byte[] hash = hmacSha256.doFinal(data.getBytes(StandardCharsets.UTF_8));

            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (Exception e) {
            log.error("Lỗi tạo chữ ký HMAC-SHA256: ", e);
            return "";
        }
    }

    /**
     * Tạo chữ ký chuẩn khi gọi API tạo link thanh toán của payOS (/v2/payment-requests)
     * Format: amount={amount}&cancelUrl={cancelUrl}&description={description}&orderCode={orderCode}&returnUrl={returnUrl}
     */
    public String createPaymentLinkSignature(long amount, String cancelUrl, String description, long orderCode, String returnUrl, String checksumKey) {
        String dataString = String.format("amount=%d&cancelUrl=%s&description=%s&orderCode=%d&returnUrl=%s",
                amount,
                cancelUrl != null ? cancelUrl : "",
                description != null ? description : "",
                orderCode,
                returnUrl != null ? returnUrl : ""
        );
        return calculateHmacSha256(dataString, checksumKey);
    }

    /**
     * Gọi API chính thức của payOS v2 để sinh link thanh toán và mã QR thật.
     *
     * <p>Lỗi kết nối, hết thời gian chờ, HTTP 5xx và 429 được thử lại tối đa {@value #MAX_ATTEMPTS} lần
     * với độ trễ tăng dần. Lỗi do payOS từ chối yêu cầu (HTTP 4xx hoặc code khác "00") không được thử lại.
     * Nếu lần gọi trước đã tạo được link nhưng phản hồi bị mất, lần thử lại sẽ nhận lỗi "mã đơn đã tồn tại"
     * và tầng gọi cấp mã đơn mới.</p>
     */
    public PayOsPaymentLinkResult createPaymentLink(
            String clientId, String apiKey, String checksumKey,
            long orderCode, long amount, String description,
            String returnUrl, String cancelUrl
    ) {
        if (clientId == null || clientId.isBlank() || apiKey == null || apiKey.isBlank() || checksumKey == null || checksumKey.isBlank()) {
            return PayOsPaymentLinkResult.failure(ErrorType.CONFIG, "Chưa cấu hình đủ bộ 3 key payOS");
        }

        HttpRequest request;
        try {
            // payOS giới hạn độ dài description tối đa 25 ký tự, không chứa ký tự đặc biệt
            String desc = description != null ? description : "Thanh toan san";
            if (desc.length() > 25) {
                desc = desc.substring(0, 25);
            }

            String retUrl = (returnUrl != null && !returnUrl.isBlank()) ? returnUrl : "http://localhost:5173/payment/success";
            String canUrl = (cancelUrl != null && !cancelUrl.isBlank()) ? cancelUrl : "http://localhost:5173/payment/cancel";

            String signature = createPaymentLinkSignature(amount, canUrl, desc, orderCode, retUrl, checksumKey);

            String jsonPayload = String.format(
                    "{\"orderCode\":%d,\"amount\":%d,\"description\":\"%s\",\"cancelUrl\":\"%s\",\"returnUrl\":\"%s\",\"signature\":\"%s\"}",
                    orderCode,
                    amount,
                    escapeJson(desc),
                    escapeJson(canUrl),
                    escapeJson(retUrl),
                    signature
            );

            request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/v2/payment-requests"))
                    .header("Content-Type", "application/json")
                    .header("x-client-id", clientId.trim())
                    .header("x-api-key", apiKey.trim())
                    .POST(HttpRequest.BodyPublishers.ofString(jsonPayload, StandardCharsets.UTF_8))
                    .timeout(Duration.ofSeconds(15))
                    .build();
        } catch (RuntimeException e) {
            log.error("Không dựng được yêu cầu tạo link payOS: orderCode={}", orderCode, e);
            return PayOsPaymentLinkResult.failure(ErrorType.BUSINESS, "Yêu cầu thanh toán không hợp lệ");
        }

        PayOsPaymentLinkResult last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                int status = response.statusCode();
                log.info("payOS createPaymentLink: orderCode={}, attempt={}/{}, status={}", orderCode, attempt, MAX_ATTEMPTS, status);

                if (status == 429 || status >= 500) {
                    last = PayOsPaymentLinkResult.failure(ErrorType.CONNECTION, "payOS tạm thời không phản hồi (HTTP " + status + ")");
                } else {
                    return parseCreateResponse(response.body(), orderCode);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return PayOsPaymentLinkResult.failure(ErrorType.CONNECTION, "Yêu cầu tới payOS bị gián đoạn");
            } catch (IOException e) {
                log.warn("Lỗi kết nối tới payOS: orderCode={}, attempt={}/{}, lỗi={}", orderCode, attempt, MAX_ATTEMPTS, e.toString());
                last = PayOsPaymentLinkResult.failure(ErrorType.CONNECTION, "Không kết nối được tới payOS");
            }

            if (attempt < MAX_ATTEMPTS && !pause(backoffMillis * attempt)) {
                return PayOsPaymentLinkResult.failure(ErrorType.CONNECTION, "Yêu cầu tới payOS bị gián đoạn");
            }
        }
        log.error("payOS không phản hồi sau {} lần thử: orderCode={}", MAX_ATTEMPTS, orderCode);
        return last;
    }

    private PayOsPaymentLinkResult parseCreateResponse(String body, long orderCode) {
        if (body != null && body.contains("\"code\":\"00\"")) {
            String checkoutUrl = extractJsonString(body, "checkoutUrl");
            String qrCode = extractJsonString(body, "qrCode");
            String paymentLinkId = extractJsonString(body, "paymentLinkId");

            log.info("Tạo link thanh toán payOS thành công: orderCode={}, paymentLinkId={}", orderCode, paymentLinkId);
            return new PayOsPaymentLinkResult(true, checkoutUrl, qrCode, paymentLinkId, "Thành công");
        }
        String descError = extractJsonString(body, "desc");
        if (descError == null) descError = "Lỗi phản hồi từ cổng payOS";
        log.warn("payOS từ chối yêu cầu: orderCode={}, lý do={}", orderCode, descError);
        return PayOsPaymentLinkResult.failure(ErrorType.BUSINESS, descError);
    }

    /** @return false nếu luồng bị ngắt khi đang chờ. */
    private boolean pause(long millis) {
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * Xác thực và đăng ký Webhook URL với payOS qua API /confirm-webhook (bỏ ngrok, dùng Render trực tiếp)
     */
    public boolean confirmWebhookUrl(String clientId, String apiKey, String webhookUrl) {
        if (clientId == null || clientId.isBlank() || apiKey == null || apiKey.isBlank() || webhookUrl == null || webhookUrl.isBlank()) {
            return false;
        }

        try {
            String jsonPayload = String.format("{\"webhookUrl\":\"%s\"}", escapeJson(webhookUrl));

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/confirm-webhook"))
                    .header("Content-Type", "application/json")
                    .header("x-client-id", clientId.trim())
                    .header("x-api-key", apiKey.trim())
                    .POST(HttpRequest.BodyPublishers.ofString(jsonPayload, StandardCharsets.UTF_8))
                    .timeout(Duration.ofSeconds(15))
                    .build();

            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            log.info("payOS confirmWebhook response [{}]: {}", response.statusCode(), response.body());
            return response.statusCode() == 200 && response.body() != null && response.body().contains("\"code\":\"00\"");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            log.warn("Lỗi khi tự động xác nhận webhook payOS: {}", e.getMessage());
            return false;
        }
    }

    private String escapeJson(String raw) {
        if (raw == null) return "";
        return raw.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private String extractJsonString(String json, String key) {
        if (json == null) return null;
        Pattern p = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]+)\"");
        Matcher m = p.matcher(json);
        if (m.find()) {
            return m.group(1).replace("\\/", "/");
        }
        return null;
    }
}
