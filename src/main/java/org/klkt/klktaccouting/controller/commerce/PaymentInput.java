package org.klkt.klktaccouting.controller.commerce;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.time.format.DateTimeParseException;

public final class PaymentInput {
    private PaymentInput() {}

    public static Instant paidAt(String value) {
        if (value == null || value.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nhập thời điểm chuyển khoản.");
        Instant at;
        try {
            at = OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException e) {
            try {
                at = Instant.parse(value);
            } catch (DateTimeParseException e2) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Thời điểm chuyển khoản không hợp lệ.");
            }
        }
        if (at.isAfter(Instant.now().plus(Duration.ofMinutes(5)))) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Thời điểm chuyển khoản không được ở tương lai.");
        if (at.isBefore(Instant.now().minus(Duration.ofDays(60)))) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Thời điểm chuyển khoản quá xa.");
        return at;
    }

}
