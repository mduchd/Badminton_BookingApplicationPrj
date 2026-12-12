package soa;

import com.badmintonbooking.booking.dto.Settlement;
import com.badmintonbooking.booking.dto.Settlement.Command;
import com.badmintonbooking.booking.dto.Settlement.Scenario;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@EnableAutoConfiguration
@Import(InternalSecurity.class)
@RestController
@RequestMapping("/api/settlements")
public class PaymentApplication {
    private final JdbcTemplate db;

    public PaymentApplication(JdbcTemplate db) {
        this.db = db;
    }

    @GetMapping("/{code}")
    Settlement lookup(@PathVariable long code) {
        return db.query("select * from soa_payment.receipts where order_code = ?", (rs, i) ->
                new Settlement(code, rs.getLong("booking_id"), rs.getBigDecimal("amount"),
                        rs.getString("outcome"), rs.getObject("recorded_at", java.time.OffsetDateTime.class)), code)
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    // Ghi kết quả nguyên tử trước khi mô phỏng mất phản hồi. Lệnh CLOSE cũng chiếm cùng khóa.
    @PutMapping("/{code}")
    Settlement settle(@PathVariable long code, @RequestBody Command command) throws InterruptedException {
        if (code <= 0 || command.bookingId() <= 0 || command.amount() == null || command.amount().signum() < 0
                || command.expiresAt() == null || command.scenario() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String outcome = switch (command.scenario()) {
            case SUCCESS, DELAYED_SUCCESS -> "SUCCESS";
            case FAILED -> "FAILED";
            case CLOSE -> "EXPIRED";
        };
        int inserted = db.update("""
                insert into soa_payment.receipts(order_code,booking_id,amount,outcome)
                values (?,?,?,case when clock_timestamp() >= ? then 'EXPIRED' else ? end)
                on conflict do nothing
                """, code, command.bookingId(), command.amount(), command.expiresAt(), outcome);
        var result = lookup(code);
        if (result.bookingId() != command.bookingId() || result.amount().compareTo(command.amount()) != 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        if (inserted == 1 && command.scenario() == Scenario.DELAYED_SUCCESS) Thread.sleep(6000);
        return result;
    }
}
