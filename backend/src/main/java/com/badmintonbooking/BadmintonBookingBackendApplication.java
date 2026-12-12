package com.badmintonbooking;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class BadmintonBookingBackendApplication {

    public static void main(String[] args) {
        System.setProperty("user.timezone", "Asia/Ho_Chi_Minh");
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Ho_Chi_Minh"));
        Class<?> application = switch (System.getenv().getOrDefault("SOA_ROLE", "booking")) {
            case "booking" -> BadmintonBookingBackendApplication.class;
            case "court" -> soa.CourtApplication.class;
            case "payment" -> soa.PaymentApplication.class;
            default -> throw new IllegalArgumentException("SOA_ROLE không hợp lệ");
        };
        SpringApplication.run(application, args);
    }

}
