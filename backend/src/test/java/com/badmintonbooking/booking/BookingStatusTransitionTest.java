package com.badmintonbooking.booking;

import com.badmintonbooking.booking.entity.Booking;
import com.badmintonbooking.booking.enums.BookingStatus;
import com.badmintonbooking.common.exception.BadRequestException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static com.badmintonbooking.booking.enums.BookingStatus.*;
import static org.junit.jupiter.api.Assertions.*;

class BookingStatusTransitionTest {

    @ParameterizedTest
    @CsvSource({
            "HELD,PENDING_PAYMENT", "HELD,CONFIRMED", "HELD,CANCELLED", "HELD,EXPIRED",
            "PENDING_PAYMENT,CONFIRMED", "PENDING_PAYMENT,CANCELLED", "PENDING_PAYMENT,EXPIRED",
            "CONFIRMED,COMPLETED", "CONFIRMED,CANCELLED"
    })
    void validTransitionsAreAccepted(BookingStatus from, BookingStatus to) {
        Booking booking = new Booking();
        booking.setStatus(from);
        booking.transitionTo(to);
        assertEquals(to, booking.getStatus());
    }

    @ParameterizedTest
    @CsvSource({
            "HELD,COMPLETED", "PENDING_PAYMENT,HELD", "PENDING_PAYMENT,COMPLETED",
            "CONFIRMED,HELD", "CONFIRMED,PENDING_PAYMENT", "CONFIRMED,EXPIRED",
            "COMPLETED,CANCELLED", "COMPLETED,CONFIRMED",
            "CANCELLED,CONFIRMED", "CANCELLED,PENDING_PAYMENT",
            "EXPIRED,CONFIRMED", "EXPIRED,CANCELLED", "EXPIRED,PENDING_PAYMENT"
    })
    void invalidTransitionsAreRejectedAndStateIsUnchanged(BookingStatus from, BookingStatus to) {
        Booking booking = new Booking();
        booking.setStatus(from);
        assertThrows(BadRequestException.class, () -> booking.transitionTo(to));
        assertEquals(from, booking.getStatus());
    }

    @Test
    void sameStateIsNoOp() {
        Booking booking = new Booking();
        booking.setStatus(PENDING_PAYMENT);
        booking.transitionTo(PENDING_PAYMENT);
        assertEquals(PENDING_PAYMENT, booking.getStatus());
    }

    @Test
    void terminalStatesHaveNoExit() {
        assertTrue(COMPLETED.isTerminal());
        assertTrue(CANCELLED.isTerminal());
        assertTrue(EXPIRED.isTerminal());
        assertFalse(HELD.isTerminal());
        assertFalse(CONFIRMED.isTerminal());
    }
}
