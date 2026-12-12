package com.badmintonbooking.booking.service;

import com.badmintonbooking.admin.service.SystemSettingService;
import com.badmintonbooking.booking.dto.CheckoutRequest;
import com.badmintonbooking.booking.dto.Settlement;
import com.badmintonbooking.booking.dto.Settlement.Scenario;
import com.badmintonbooking.booking.dto.CheckoutResponse;
import com.badmintonbooking.booking.entity.Booking;
import com.badmintonbooking.booking.entity.CourtOccupancy;
import com.badmintonbooking.booking.entity.Payment;
import com.badmintonbooking.booking.entity.PaymentWebhookEvent;
import com.badmintonbooking.booking.enums.ActiveStatus;
import com.badmintonbooking.booking.enums.BookingStatus;
import com.badmintonbooking.booking.enums.OccupancyType;
import com.badmintonbooking.booking.enums.PaymentProvider;
import com.badmintonbooking.booking.enums.PaymentStatus;
import com.badmintonbooking.booking.event.BookingPaymentConfirmedEvent;
import com.badmintonbooking.booking.repository.BookingRepository;
import com.badmintonbooking.booking.repository.CourtOccupancyRepository;
import com.badmintonbooking.booking.repository.PaymentRepository;
import com.badmintonbooking.booking.repository.PaymentWebhookEventRepository;
import com.badmintonbooking.common.exception.BadRequestException;
import com.badmintonbooking.common.exception.ExternalServiceException;
import com.badmintonbooking.common.exception.ResourceNotFoundException;
import com.badmintonbooking.court.entity.Court;
import com.badmintonbooking.court.entity.Facility;
import com.badmintonbooking.court.repository.CourtRepository;
import com.badmintonbooking.court.repository.FacilityRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    @Value("${payos.client-id:}")
    private String payOsClientId;

    @Value("${payos.api-key:}")
    private String payOsApiKey;

    @Value("${payos.checksum-key:}")
    private String payOsChecksumKey;

    @Value("${PAYOS_ENABLED:${payos.enabled:true}}")
    private boolean payOsEnabled;

    @Value("${payment.mock-enabled:false}")
    private boolean mockEnabled;

    @Value("${payment.frontend-url:https://smashcourt-booking.netlify.app}")
    private String frontendUrl;

    @Value("${payos.webhook-url:https://badminton-booking-api-pjtn.onrender.com/api/webhooks/payos}")
    private String payOsWebhookUrl;

    public boolean confirmPayOsWebhook() {
        if (isBlank(payOsClientId) || isBlank(payOsApiKey) || isBlank(payOsWebhookUrl)) {
            log.warn("Thiếu thông tin để confirm Webhook payOS: clientId={}, webhookUrl={}", payOsClientId, payOsWebhookUrl);
            return false;
        }
        return payOsHelper.confirmWebhookUrl(payOsClientId, payOsApiKey, payOsWebhookUrl);
    }

    private final BookingRepository bookingRepository;
    private final CourtOccupancyRepository occupancyRepository;
    private final PaymentRepository paymentRepository;
    private final PaymentWebhookEventRepository webhookEventRepository;
    private final CourtRepository courtRepository;
    private final FacilityRepository facilityRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final PayOsHelper payOsHelper;
    private final Environment environment;
    @Autowired(required = false)
    private RemoteSettlement settlement;
    private SystemSettingService systemSettingService;

    public PaymentService(BookingRepository bookingRepository,
                          CourtOccupancyRepository occupancyRepository,
                          PaymentRepository paymentRepository,
                          PaymentWebhookEventRepository webhookEventRepository,
                          CourtRepository courtRepository,
                          FacilityRepository facilityRepository,
                          ApplicationEventPublisher eventPublisher,
                          PayOsHelper payOsHelper,
                          Environment environment) {
        this.bookingRepository = bookingRepository;
        this.occupancyRepository = occupancyRepository;
        this.paymentRepository = paymentRepository;
        this.webhookEventRepository = webhookEventRepository;
        this.courtRepository = courtRepository;
        this.facilityRepository = facilityRepository;
        this.eventPublisher = eventPublisher;
        this.payOsHelper = payOsHelper;
        this.environment = environment;
    }

    @Autowired(required = false)
    public void setSystemSettingService(SystemSettingService systemSettingService) {
        this.systemSettingService = systemSettingService;
    }

    @Transactional
    public CheckoutResponse createCheckout(Long bookingId, CheckoutRequest request, Long customerId) {
        Booking booking = requireOwnedBooking(bookingRepository.findByIdForUpdate(bookingId), customerId);

        if (booking.getStatus() == BookingStatus.CONFIRMED || booking.getStatus() == BookingStatus.COMPLETED) {
            throw new BadRequestException("Đơn đặt sân này đã được thanh toán xác nhận thành công!");
        }

        if (booking.getStatus() == BookingStatus.CANCELLED || booking.getStatus() == BookingStatus.EXPIRED) {
            throw new BadRequestException("Đơn đặt sân này đã bị hủy hoặc hết hạn giữ chỗ!");
        }

        OffsetDateTime now = OffsetDateTime.now();
        if (booking.getHoldExpiresAt() != null && booking.getHoldExpiresAt().isBefore(now)) {
            booking.transitionTo(BookingStatus.EXPIRED);
            bookingRepository.save(booking);
            throw new BadRequestException("Đã hết thời gian giữ chỗ. Vui lòng chọn lại khung giờ mới!");
        }

        String method = request.getResolvedPaymentMethod();
        if (settlement != null && !"MOCK".equals(method)) {
            throw new BadRequestException("Bản SOA local chỉ dùng thanh toán mô phỏng.");
        }
        if (!method.equals("PAYOS") && !method.equals("MOCK")) throw new BadRequestException("Phương thức thanh toán không hợp lệ");
        if (method.equals("MOCK") && !mockAllowed()) throw new BadRequestException("Thanh toán thử nghiệm không khả dụng");
        PaymentProvider provider = method.equals("PAYOS") ? PaymentProvider.PAYOS : PaymentProvider.MOCK;
        if (provider == PaymentProvider.PAYOS && (!payOsEnabled || isBlank(payOsClientId) || isBlank(payOsApiKey) || isBlank(payOsChecksumKey))) {
            throw new BadRequestException("Thanh toán trực tuyến tạm thời chưa khả dụng. Cấu hình cổng thanh toán chưa hoàn tất.");
        }

        Optional<Payment> existing = paymentRepository.findByBookingId(bookingId);
        if (existing.isPresent() && existing.get().getStatus() == PaymentStatus.SUCCESS) {
            throw new BadRequestException("Đơn đặt sân này đã được thanh toán xác nhận thành công!");
        }

        if (settlement != null && existing.isPresent()) {
            Payment saved = existing.get();
            if (saved.getProvider() != PaymentProvider.MOCK || saved.getStatus() != PaymentStatus.PENDING) {
                throw new BadRequestException("Phiên đã đóng. Vui lòng kiểm tra đơn hiện tại.");
            }
            return toCheckoutResponse(booking, saved.getProviderOrderCode(), "Dùng lại phiên đã tạo.");
        }

        // Tái sử dụng Payment record nếu đã tồn tại để đảm bảo Idempotent Checkout
        Payment payment = existing.orElseGet(() -> {
            Payment p = new Payment();
            p.setBookingId(bookingId);
            return p;
        });

        long orderCode = payment.getProviderOrderCode() != null
                ? payment.getProviderOrderCode()
                : (System.currentTimeMillis() % 1000000000L) + (long) (Math.random() * 1000);

        if (settlement != null) orderCode = 1_000_000_000_000L + bookingId;
        payment.setProvider(provider);
        payment.setProviderOrderCode(orderCode);
        payment.setAmount(booking.getTotalAmount());
        payment.setStatus(PaymentStatus.PENDING);
        paymentRepository.save(payment);

        booking.transitionTo(BookingStatus.PENDING_PAYMENT);
        booking.setUpdatedAt(now);
        bookingRepository.save(booking);

        String checkoutUrl = "/booking/checkout/" + booking.getId();
        String qrUrl = null;

        if (provider == PaymentProvider.PAYOS) {
            // Nếu phiên cũ đã có paymentLinkId hợp lệ, tái sử dụng link checkout trực tiếp
            if (!isBlank(payment.getTransactionRef()) && payment.getTransactionRef().length() > 5) {
                checkoutUrl = "https://pay.payos.vn/web/" + payment.getTransactionRef();
                qrUrl = payment.getQrCode();
            } else {
                String returnUrl = !isBlank(request.returnUrl()) ? request.returnUrl() : (frontendUrl + "/payment/success");
                String cancelUrl = !isBlank(request.cancelUrl()) ? request.cancelUrl() : (frontendUrl + "/payment/cancel");
                // Chuẩn payOS: tối đa 25 ký tự, không dấu, không chứa ký tự đặc biệt như #
                String desc = "SMC " + booking.getId();

                PayOsHelper.PayOsPaymentLinkResult payOsRes = payOsHelper.createPaymentLink(
                        payOsClientId, payOsApiKey, payOsChecksumKey,
                        orderCode, booking.getTotalAmount().longValueExact(), desc, returnUrl, cancelUrl);

                // Nếu payOS báo mã đơn hàng đã tồn tại, tự động cấp mã orderCode mới và thử lại
                if (!payOsRes.success() && payOsRes.message() != null && payOsRes.message().toLowerCase().contains("tồn tại")) {
                    orderCode = (System.currentTimeMillis() % 1000000000L) + (long) (Math.random() * 10000);
                    payment.setProviderOrderCode(orderCode);
                    payOsRes = payOsHelper.createPaymentLink(
                            payOsClientId, payOsApiKey, payOsChecksumKey,
                            orderCode, booking.getTotalAmount().longValueExact(), desc, returnUrl, cancelUrl);
                }

                if (payOsRes.errorType() == PayOsHelper.ErrorType.CONNECTION) {
                    log.error("payOS không khả dụng khi tạo phiên thanh toán cho đơn #{}: {}", booking.getId(), payOsRes.message());
                    throw new ExternalServiceException("Cổng thanh toán payOS tạm thời không phản hồi. Giữ chỗ của bạn vẫn còn, vui lòng thử lại sau ít phút.");
                }

                if (!payOsRes.success() || isBlank(payOsRes.checkoutUrl()) || !payOsRes.checkoutUrl().startsWith("https://")) {
                    String msg = !isBlank(payOsRes.message()) ? payOsRes.message() : "Không thể tạo phiên thanh toán. Vui lòng thử lại sau.";
                    log.error("Tạo link thanh toán payOS thất bại cho đơn #{}: {}", booking.getId(), msg);
                    throw new BadRequestException("Không thể tạo phiên thanh toán payOS: " + msg);
                }

                checkoutUrl = payOsRes.checkoutUrl();
                qrUrl = payOsRes.qrCode();
                payment.setQrCode(qrUrl);
                if (!isBlank(payOsRes.paymentLinkId())) {
                    payment.setTransactionRef(payOsRes.paymentLinkId());
                }
                paymentRepository.save(payment);
            }
        }

        return new CheckoutResponse(
                booking.getId(),
                orderCode,
                booking.getTotalAmount(),
                provider.name(),
                checkoutUrl,
                qrUrl,
                booking.getStatus().name(),
                booking.getHoldExpiresAt(),
                "Khởi tạo phiên thanh toán " + provider.name() + " thành công."
        );
    }

    @Transactional
    public CheckoutResponse processMockSuccess(Long bookingId, Long orderCode, Long customerId) {
        return simulate(bookingId, orderCode, customerId, Scenario.SUCCESS);
    }

    @Transactional
    public CheckoutResponse simulate(Long bookingId, Long orderCode, Long customerId, Scenario scenario) {
        if (scenario == null || scenario == Scenario.CLOSE || (settlement == null && scenario != Scenario.SUCCESS)) {
            throw new BadRequestException("Kịch bản không hợp lệ.");
        }
        if (!mockAllowed()) throw new BadRequestException("Thanh toán thử nghiệm không khả dụng");
        Booking booking = requireOwnedBooking(bookingRepository.findByIdForUpdate(bookingId), customerId);

        if (booking.getStatus() == BookingStatus.CONFIRMED) {
            return toCheckoutResponse(booking, orderCode, "Đơn đã được xác nhận thanh toán trước đó.");
        }

        if (booking.getStatus() == BookingStatus.CANCELLED || booking.getStatus() == BookingStatus.EXPIRED) {
            throw new BadRequestException("Không thể thanh toán đơn đã bị hủy hoặc hết hạn!");
        }

        OffsetDateTime now = OffsetDateTime.now();

        List<CourtOccupancy> occupancies = occupancyRepository.findByBookingId(bookingId);
        if (!hasActiveHold(booking, now, occupancies)) {
            throw new BadRequestException("Đơn không còn giữ khung giờ.");
        }

        if (settlement != null) {
            Payment pending = requiredMock(bookingId);
            if (orderCode != null && !orderCode.equals(pending.getProviderOrderCode())) {
                throw new BadRequestException("Mã giao dịch không khớp.");
            }
            if (pending.getStatus() == PaymentStatus.PENDING) {
                try {
                    reconcile(booking, pending, scenario);
                } catch (ExternalServiceException unavailable) {
                    log.warn("Chờ đối soát đơn {}", bookingId);
                    return toCheckoutResponse(booking, pending.getProviderOrderCode(), "Chưa rõ kết quả. Đang đối soát.");
                }
            }
            return toCheckoutResponse(booking, pending.getProviderOrderCode(), pending.getStatus().name());
        }

        // 1. Cập nhật Payment
        Payment payment = paymentRepository.findByBookingId(bookingId).orElseGet(() -> {
            Payment p = new Payment();
            p.setBookingId(bookingId);
            p.setProvider(PaymentProvider.MOCK);
            p.setProviderOrderCode(orderCode != null ? orderCode : System.currentTimeMillis());
            p.setAmount(booking.getTotalAmount());
            return p;
        });

        return recordSuccess(booking, payment, occupancies, now, "MOCK-TXN-" + System.currentTimeMillis());
    }

    private Payment requiredMock(Long bookingId) {
        return paymentRepository.findByBookingId(bookingId)
                .filter(p -> p.getProvider() == PaymentProvider.MOCK)
                .orElseThrow(() -> new BadRequestException("Cần khởi tạo phiên MOCK trước."));
    }

    private void reconcile(Booking booking, Payment payment, Scenario command) {
        Settlement receipt = settlement.resolve(booking, payment, command);
        if (receipt == null) return;
        switch (receipt.outcome()) {
            case "SUCCESS" -> {
                var holds = occupancyRepository.findByBookingId(booking.getId());
                if (!hasActiveHold(booking, receipt.recordedAt(), holds)) {
                    throw new ExternalServiceException("Cần đối soát thủ công, giữ nguyên trạng thái đơn.");
                }
                recordSuccess(booking, payment, holds, receipt.recordedAt(), "SOA-" + receipt.orderCode());
            }
            case "FAILED" -> payment.setStatus(PaymentStatus.FAILED);
            case "EXPIRED" -> payment.setStatus(PaymentStatus.EXPIRED);
            default -> throw new ExternalServiceException("Chưa xác định kết quả thanh toán.");
        }
    }

    // Chỉ gọi sau khi đã khóa đơn. Nếu không liên lạc được, không tự ý nhả sân.
    @Transactional
    public boolean canRelease(Booking booking) {
        if (settlement == null) return true;
        if (booking.getStatus() == BookingStatus.CONFIRMED) {
            throw new BadRequestException("Đơn đã thu tiền, cần xử lý hoàn tiền trước khi hủy.");
        }
        if (booking.getStatus() != BookingStatus.PENDING_PAYMENT) return true;
        Payment payment = requiredMock(booking.getId());
        if (payment.getStatus() == PaymentStatus.PENDING) reconcile(booking, payment, Scenario.CLOSE);
        return payment.getStatus() == PaymentStatus.FAILED || payment.getStatus() == PaymentStatus.EXPIRED;
    }

    private CheckoutResponse recordSuccess(Booking booking, Payment payment, List<CourtOccupancy> occupancies,
                                           OffsetDateTime now, String reference) {
        Long bookingId = booking.getId();
        double currentRate = systemSettingService != null ? systemSettingService.getEffectiveCommissionRate() : 5.0;
        BigDecimal fee = payment.getAmount() != null
                ? payment.getAmount().multiply(BigDecimal.valueOf(currentRate / 100.0)).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        payment.setStatus(PaymentStatus.SUCCESS);
        payment.setPaidAt(now);
        payment.setTransactionRef(reference);
        payment.setCommissionRate(currentRate);
        payment.setCommissionAmount(fee);
        paymentRepository.save(payment);

        // 2. Chuyển Booking sang CONFIRMED
        booking.transitionTo(BookingStatus.CONFIRMED);
        booking.setUpdatedAt(now);
        bookingRepository.save(booking);

        // 3. Đổi occupancy sang BOOKING
        for (CourtOccupancy occ : occupancies) {
            occ.setOccupancyType(OccupancyType.BOOKING);
            occupancyRepository.save(occ);
        }

        // 4. Bắn Spring Event nội bộ cho TV1 (Notification, WebSocket, Calendar sync)
        publishConfirmedEvent(booking, payment.getProviderOrderCode(), "MOCK");

        log.info("Mock payment completed successfully: bookingId={}, amount={}, fee={}",
                bookingId, booking.getTotalAmount(), fee);

        return toCheckoutResponse(booking, payment.getProviderOrderCode(), "Thanh toán giả lập thành công! Lịch đã được xác nhận.");
    }

    @Transactional
    public boolean processPayOsWebhook(Map<String, Object> payload) {
        if (!payOsEnabled) throw new BadRequestException("Thanh toán payOS chưa được kích hoạt");
        if (isBlank(payOsChecksumKey)) throw new BadRequestException("Webhook thanh toán chưa được cấu hình");
        if (payload == null || !(payload.get("data") instanceof Map<?, ?> rawData)
                || !(payload.get("signature") instanceof String signature) || signature.isBlank()) {
            throw new BadRequestException("Webhook thanh toán không hợp lệ");
        }
        TreeMap<String, String> fields = new TreeMap<>();
        for (var entry : rawData.entrySet()) {
            if (!(entry.getKey() instanceof String key)) throw new BadRequestException("Webhook không hợp lệ");
            Object value = entry.getValue();
            if (value instanceof Map || value instanceof List) throw new BadRequestException("Webhook không hợp lệ");
            String text = value == null ? "" : value.toString();
            fields.put(key, (text.equals("null") || text.equals("undefined")) ? "" : text);
        }
        String signed = fields.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue())
                .collect(java.util.stream.Collectors.joining("&"));
        String expected = payOsHelper.calculateHmacSha256(signed, payOsChecksumKey);
        if (isBlank(expected) || !MessageDigest.isEqual(expected.toLowerCase(java.util.Locale.ROOT).getBytes(StandardCharsets.US_ASCII),
                signature.toLowerCase(java.util.Locale.ROOT).getBytes(StandardCharsets.US_ASCII))) {
            throw new BadRequestException("Chữ ký webhook payOS không hợp lệ");
        }
        // Only signed successful transactions can alter bookings.
        if (!Boolean.TRUE.equals(payload.get("success")) || !"00".equals(fields.get("code"))) return true;
        final long orderCode;
        final BigDecimal amount;
        try {
            orderCode = Long.parseLong(fields.getOrDefault("orderCode", ""));
            amount = new BigDecimal(fields.getOrDefault("amount", ""));
        } catch (NumberFormatException e) {
            throw new BadRequestException("Thông tin giao dịch không hợp lệ");
        }
        String reference = fields.getOrDefault("reference", "");
        if (reference.isBlank()) throw new BadRequestException("Thiếu mã giao dịch");
        Optional<Payment> paymentOpt = paymentRepository.findByProviderOrderCode(orderCode);
        // payOS sends signed sample payloads to verify webhook setup.
        if (paymentOpt.isEmpty()) return true;
        Payment existingPayment = paymentOpt.get();
        if (existingPayment.getProvider() != PaymentProvider.PAYOS || existingPayment.getAmount() == null
                || existingPayment.getAmount().compareTo(amount) != 0 || !"VND".equals(fields.get("currency"))) {
            throw new BadRequestException("Thông tin thanh toán không khớp");
        }
        if (existingPayment.getStatus() == PaymentStatus.SUCCESS) return true;
        if (existingPayment.getTransactionRef() != null && !existingPayment.getTransactionRef().equals(fields.get("paymentLinkId"))) {
            throw new BadRequestException("Mã liên kết thanh toán không khớp");
        }
        // 3. Idempotency Check (TC04): chống xử lý trùng lặp khi webhook gửi lại nhiều lần
        String eventKey = "PAYOS-" + orderCode + "-" + reference;
        if (webhookEventRepository.existsByProviderEventKey(eventKey)) {
            log.info("Webhook payOS lặp đã được xử lý trước đó: eventKey={}", eventKey);
            return true;
        }

        if (existingPayment.getStatus() != PaymentStatus.PENDING) throw new BadRequestException("Giao dịch không còn hiệu lực");

        Payment payment = paymentOpt.get();
        Booking booking = bookingRepository.findByIdForUpdate(payment.getBookingId())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy booking tương ứng với thanh toán!"));

        OffsetDateTime now = OffsetDateTime.now();

        if (webhookEventRepository.existsByProviderEventKey(eventKey)) {
            return true;
        }

        List<CourtOccupancy> occupancies = occupancyRepository.findByBookingId(booking.getId());
        // Chuyển sang xử lý hoàn tiền nếu khung giờ đã được giải phóng.
        if (!hasActiveHold(booking, now, occupancies)) {
            log.warn("Webhook thanh toán tới sau khi đơn đã hết hạn: bookingId={}, status={}", booking.getId(), booking.getStatus());
            payment.setStatus(PaymentStatus.FAILED);
            paymentRepository.save(payment);

            PaymentWebhookEvent event = new PaymentWebhookEvent();
            event.setProviderEventKey(eventKey);
            event.setOrderCode(orderCode);
            event.setProcessedAt(now);
            event.setResult("MANUAL_REFUND_REQUIRED");
            webhookEventRepository.save(event);
            return true;
        }

        // 5. Cập nhật Payment và Booking sang trạng thái thành công + Snapshot hoa hồng
        double currentRate = systemSettingService != null ? systemSettingService.getEffectiveCommissionRate() : 5.0;
        BigDecimal fee = payment.getAmount() != null
                ? payment.getAmount().multiply(BigDecimal.valueOf(currentRate / 100.0)).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        payment.setStatus(PaymentStatus.SUCCESS);
        payment.setPaidAt(now);
        payment.setTransactionRef(reference);
        payment.setCommissionRate(currentRate);
        payment.setCommissionAmount(fee);
        paymentRepository.save(payment);

        booking.transitionTo(BookingStatus.CONFIRMED);
        booking.setUpdatedAt(now);
        bookingRepository.save(booking);

        for (CourtOccupancy occ : occupancies) {
            occ.setOccupancyType(OccupancyType.BOOKING);
            occupancyRepository.save(occ);
        }

        // 6. Ghi nhật ký Idempotency
        PaymentWebhookEvent event = new PaymentWebhookEvent();
        event.setProviderEventKey(eventKey);
        event.setOrderCode(orderCode);
        event.setProcessedAt(now);
        event.setResult("SUCCESS");
        webhookEventRepository.save(event);

        // 7. Bắn Event cho TV1
        publishConfirmedEvent(booking, orderCode, "PAYOS");

        log.info("payOS Webhook verified and processed successfully: bookingId={}, orderCode={}, fee={}",
                booking.getId(), orderCode, fee);
        return true;
    }

    @Transactional
    public Payment getPaymentByBookingId(Long bookingId, Long customerId) {
        if (settlement != null) {
            Booking booking = requireOwnedBooking(bookingRepository.findByIdForUpdate(bookingId), customerId);
            if (booking.getStatus() == BookingStatus.PENDING_PAYMENT) {
                Payment payment = requiredMock(bookingId);
                if (payment.getStatus() == PaymentStatus.PENDING) reconcile(booking, payment, null);
                return payment;
            }
        } else {
            requireOwnedBooking(bookingRepository.findById(bookingId), customerId);
        }
        return paymentRepository.findByBookingId(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giao dịch cho đơn #" + bookingId));
    }

    private Booking requireOwnedBooking(Optional<Booking> bookingResult, Long customerId) {
        Booking booking = bookingResult
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn đặt sân"));
        if (customerId == null || !customerId.equals(booking.getCustomerId())) {
            throw new ResourceNotFoundException("Không tìm thấy đơn đặt sân");
        }
        return booking;
    }

    private boolean hasActiveHold(Booking booking, OffsetDateTime now, List<CourtOccupancy> occupancies) {
        return (booking.getStatus() == BookingStatus.HELD || booking.getStatus() == BookingStatus.PENDING_PAYMENT)
                && booking.getHoldExpiresAt() != null && booking.getHoldExpiresAt().isAfter(now)
                && !occupancies.isEmpty()
                && occupancies.stream().allMatch(occupancy -> occupancy.getActiveStatus() == ActiveStatus.ACTIVE
                        && occupancy.getOccupancyType() == OccupancyType.HOLD);
    }

    private boolean mockAllowed() { return mockEnabled && !environment.acceptsProfiles(Profiles.of("prod")); }

    private static boolean isBlank(String value) { return value == null || value.isBlank(); }

    private void publishConfirmedEvent(Booking booking, Long orderCode, String paymentMethod) {
        String courtName = courtRepository.findById(booking.getCourtId()).map(Court::getName).orElse("Sân đấu");
        String facilityName = facilityRepository.findById(booking.getFacilityId()).map(Facility::getName).orElse("Cụm sân");

        BookingPaymentConfirmedEvent event = new BookingPaymentConfirmedEvent(
                booking.getId(),
                booking.getCustomerId(),
                booking.getCourtId(),
                courtName,
                booking.getFacilityId(),
                facilityName,
                booking.getBookingDate(),
                booking.getStartTime(),
                booking.getEndTime(),
                booking.getTotalAmount(),
                orderCode,
                paymentMethod
        );

        eventPublisher.publishEvent(event);
    }

    private CheckoutResponse toCheckoutResponse(Booking b, Long orderCode, String message) {
        return new CheckoutResponse(
                b.getId(),
                orderCode,
                b.getTotalAmount(),
                "MOCK",
                "/booking/checkout/" + b.getId(),
                null,
                b.getStatus().name(),
                b.getHoldExpiresAt(),
                message
        );
    }
}
