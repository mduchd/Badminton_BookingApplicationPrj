package com.badmintonbooking.booking.scheduler;

import com.badmintonbooking.booking.entity.Booking;
import com.badmintonbooking.booking.entity.CourtOccupancy;
import com.badmintonbooking.booking.enums.ActiveStatus;
import com.badmintonbooking.booking.enums.BookingStatus;
import com.badmintonbooking.booking.repository.BookingRepository;
import com.badmintonbooking.booking.repository.CourtOccupancyRepository;
import com.badmintonbooking.booking.websocket.SlotEventPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import com.badmintonbooking.booking.service.PaymentService;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

@Component
public class BookingExpirationScheduler {

    private static final Logger log = LoggerFactory.getLogger(BookingExpirationScheduler.class);

    @Autowired
    private PaymentService payments;
    @Autowired
    private TransactionTemplate transactions;

    private final BookingRepository bookingRepository;
    private final CourtOccupancyRepository occupancyRepository;
    private final SlotEventPublisher slotEventPublisher;

    public BookingExpirationScheduler(BookingRepository bookingRepository,
                                      CourtOccupancyRepository occupancyRepository,
                                      SlotEventPublisher slotEventPublisher) {
        this.bookingRepository = bookingRepository;
        this.occupancyRepository = occupancyRepository;
        this.slotEventPublisher = slotEventPublisher;
    }

    @Scheduled(fixedDelay = 30000) // Quét mỗi 30 giây
    public void sweepExpiredHoldBookings() {
        var states = Set.of(BookingStatus.HELD, BookingStatus.PENDING_PAYMENT);
        var now = OffsetDateTime.now();
        for (Long id : bookingRepository.expiredIds(states, now)) {
            try {
                transactions.executeWithoutResult(tx -> {
                    Booking booking = bookingRepository.findByIdForUpdate(id).orElse(null);
                    if (booking == null || !states.contains(booking.getStatus()) || booking.getHoldExpiresAt() == null
                            || booking.getHoldExpiresAt().isAfter(now) || !payments.canRelease(booking)) return;
                    release(booking, now);
                });
            } catch (RuntimeException ex) {
                log.warn("Giữ nguyên đơn {} để kiểm tra lại ở lượt sau", id, ex);
            }
        }
    }

    private void release(Booking booking, OffsetDateTime now) {
        booking.transitionTo(BookingStatus.EXPIRED);
        booking.setUpdatedAt(now);
        bookingRepository.save(booking);

        List<CourtOccupancy> occupancies = occupancyRepository.findByBookingId(booking.getId());
        for (CourtOccupancy occ : occupancies) {
            occ.setActiveStatus(ActiveStatus.RELEASED);
            occupancyRepository.save(occ);
        }

        // Phát sự kiện WebSocket STOMP nhả slot
        slotEventPublisher.publishSlotChange(
                booking.getFacilityId(),
                booking.getCourtId(),
                booking.getBookingDate(),
                booking.getStartTime(),
                booking.getEndTime(),
                "RELEASED",
                "Khung giờ đã được giải phóng do hết hạn giữ chỗ"
        );

        log.info("Released expired booking hold: id={}, court={}", booking.getId(), booking.getCourtId());
    }
}
