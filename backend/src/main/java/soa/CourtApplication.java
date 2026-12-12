package soa;

import com.badmintonbooking.admin.service.SystemSettingService;
import com.badmintonbooking.booking.controller.AvailabilityController;
import com.badmintonbooking.booking.dto.CheckAvailabilityResponse;
import com.badmintonbooking.booking.service.AvailabilityPort;
import com.badmintonbooking.booking.service.AvailabilityService;
import com.badmintonbooking.common.exception.GlobalExceptionHandler;
import java.util.Map;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.*;

@EnableAutoConfiguration
@AutoConfigurationPackage(basePackages = "com.badmintonbooking")
@Import({InternalSecurity.class, AvailabilityController.class, AvailabilityService.class,
        SystemSettingService.class, GlobalExceptionHandler.class})
@RestController
public class CourtApplication {
    @org.springframework.beans.factory.annotation.Autowired
    private AvailabilityPort service;

    @PostMapping("/api/courts/check-batch")
    Map<Long, CheckAvailabilityResponse> batch(@RequestBody AvailabilityPort.Batch request) {
        return service.checkIntervals(request.ids(), request.date(), request.start(), request.end());
    }
}
