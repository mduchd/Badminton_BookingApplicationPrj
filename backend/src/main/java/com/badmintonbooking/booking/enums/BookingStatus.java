package com.badmintonbooking.booking.enums;

import java.util.EnumSet;
import java.util.Set;

/**
 * Trạng thái đơn đặt sân và các bước chuyển hợp lệ.
 *
 * <pre>
 * HELD ──► PENDING_PAYMENT ──► CONFIRMED ──► COMPLETED
 *   │             │                │
 *   │             │                └──► CANCELLED
 *   ├─────────────┴──► CANCELLED
 *   └─────────────┴──► EXPIRED
 * HELD ──► CONFIRMED (thanh toán giả lập khi chưa mở phiên checkout)
 * </pre>
 *
 * COMPLETED, CANCELLED và EXPIRED là trạng thái cuối, không chuyển tiếp được.
 */
public enum BookingStatus {
    HELD,
    PENDING_PAYMENT,
    CONFIRMED,
    COMPLETED,
    CANCELLED,
    EXPIRED;

    /** Các trạng thái đích hợp lệ khi đi ra từ trạng thái này. */
    public Set<BookingStatus> allowedNext() {
        return switch (this) {
            case HELD -> EnumSet.of(PENDING_PAYMENT, CONFIRMED, CANCELLED, EXPIRED);
            case PENDING_PAYMENT -> EnumSet.of(CONFIRMED, CANCELLED, EXPIRED);
            case CONFIRMED -> EnumSet.of(COMPLETED, CANCELLED);
            case COMPLETED, CANCELLED, EXPIRED -> EnumSet.noneOf(BookingStatus.class);
        };
    }

    public boolean canTransitionTo(BookingStatus next) {
        return next != null && allowedNext().contains(next);
    }

    public boolean isTerminal() {
        return allowedNext().isEmpty();
    }
}
