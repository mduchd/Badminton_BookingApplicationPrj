package com.badmintonbooking.booking.service;

import com.badmintonbooking.booking.dto.Settlement;
import com.badmintonbooking.booking.entity.Booking;
import com.badmintonbooking.booking.entity.Payment;
import com.badmintonbooking.common.exception.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

@Service
@Profile("soa-booking")
public class RemoteSettlement {
    private final RestClient http;

    public RemoteSettlement(@Value("${soa.payment.url}") String url, @Value("${soa.key}") String key) {
        http = ServiceHttp.connect(url, key, 2);
    }

    public Settlement resolve(Booking booking, Payment payment, Settlement.Scenario scenario) {
        long code = payment.getProviderOrderCode();
        // Luôn tra cứu trước khi gửi lại. Cùng mã chỉ có thể có một kết quả cuối.
        Settlement receipt;
        try {
            receipt = ServiceHttp.read(http.get().uri("/api/settlements/{code}", code),
                    new ParameterizedTypeReference<>() {});
        } catch (ResourceNotFoundException missing) {
            if (scenario == null) return null;
            var command = new Settlement.Command(booking.getId(), payment.getAmount(), booking.getHoldExpiresAt(), scenario);
            receipt = ServiceHttp.read(http.put().uri("/api/settlements/{code}", code).body(command),
                    new ParameterizedTypeReference<>() {});
        }
        if (receipt.bookingId() != booking.getId() || receipt.orderCode() != code
                || receipt.amount().compareTo(payment.getAmount()) != 0) {
            throw new ExternalServiceException("Kết quả đối soát không khớp.");
        }
        return receipt;
    }
}
