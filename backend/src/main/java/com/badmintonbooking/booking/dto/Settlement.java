package com.badmintonbooking.booking.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public record Settlement(long orderCode, long bookingId, BigDecimal amount, String outcome, OffsetDateTime recordedAt) {
    public enum Scenario { SUCCESS, FAILED, DELAYED_SUCCESS, CLOSE }
    public record Command(long bookingId, BigDecimal amount, OffsetDateTime expiresAt, Scenario scenario) {}
}
