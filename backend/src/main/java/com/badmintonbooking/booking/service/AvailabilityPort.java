package com.badmintonbooking.booking.service;

import com.badmintonbooking.booking.dto.CheckAvailabilityResponse;
import com.badmintonbooking.booking.dto.CourtAvailabilityResponse;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

public interface AvailabilityPort {
    CourtAvailabilityResponse getCourtAvailability(Long courtId, LocalDate date);
    CheckAvailabilityResponse checkIntervalAvailability(Long courtId, LocalDate date, LocalTime start, LocalTime end);
    Map<Long, CheckAvailabilityResponse> checkIntervals(List<Long> ids, LocalDate date, LocalTime start, LocalTime end);

    record Batch(List<Long> ids, LocalDate date, LocalTime start, LocalTime end) {}
}
