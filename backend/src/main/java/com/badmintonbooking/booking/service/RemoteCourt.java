package com.badmintonbooking.booking.service;

import com.badmintonbooking.booking.dto.*;
import com.badmintonbooking.common.dto.ApiResponse;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

@Service
@Profile("soa-booking")
public class RemoteCourt implements AvailabilityPort {
    private final RestClient http;

    public RemoteCourt(@Value("${soa.court.url}") String url, @Value("${soa.key}") String key) {
        http = ServiceHttp.connect(url, key, 6);
    }

    public CourtAvailabilityResponse getCourtAvailability(Long courtId, LocalDate date) {
        return ServiceHttp.read(http.get().uri("/api/courts/{id}/availability?date={date}", courtId, date),
                new ParameterizedTypeReference<ApiResponse<CourtAvailabilityResponse>>() {}).data();
    }

    public CheckAvailabilityResponse checkIntervalAvailability(Long id, LocalDate date, LocalTime start, LocalTime end) {
        return ServiceHttp.read(http.post().uri("/api/courts/check-availability")
                        .body(new CheckAvailabilityRequest(id, date, start, end)),
                new ParameterizedTypeReference<ApiResponse<CheckAvailabilityResponse>>() {}).data();
    }

    public Map<Long, CheckAvailabilityResponse> checkIntervals(List<Long> ids, LocalDate date, LocalTime start, LocalTime end) {
        return ServiceHttp.read(http.post().uri("/api/courts/check-batch").body(new Batch(ids, date, start, end)),
                new ParameterizedTypeReference<>() {});
    }
}
