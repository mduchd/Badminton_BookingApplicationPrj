package com.badmintonbooking.booking.scheduler;

import com.badmintonbooking.booking.service.PaymentService;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Bù cho trường hợp người dùng đóng trình duyệt ngay sau khi gửi thanh toán. */
@Component
@Profile("soa-booking")
public class SettlementReconciler {
    private final JdbcTemplate db;
    private final PaymentService payments;

    public SettlementReconciler(JdbcTemplate db, PaymentService payments) {
        this.db = db;
        this.payments = payments;
    }

    @Scheduled(fixedDelay = 10000)
    public void sweep() {
        record Pending(long booking, long customer) {}
        var pending = db.query("""
                select b.id, b.customer_id from bookings b join payments p on p.booking_id=b.id
                where b.status='PENDING_PAYMENT' and p.status='PENDING' and p.provider='MOCK'
                  and p.provider_order_code >= 1000000000000
                """, (rs, i) -> new Pending(rs.getLong(1), rs.getLong(2)));
        for (var item : pending) {
            try {
                payments.getPaymentByBookingId(item.booking(), item.customer());
            } catch (RuntimeException e) {
                LoggerFactory.getLogger(getClass()).warn("Chưa đối soát được đơn {}", item.booking(), e);
            }
        }
    }
}
