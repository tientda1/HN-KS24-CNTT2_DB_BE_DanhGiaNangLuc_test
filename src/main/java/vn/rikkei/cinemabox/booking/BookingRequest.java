package vn.rikkei.cinemabox.booking;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** Body đặt vé. Cả 3 trường bắt buộc; quantity từ 1 đến 10. */
public record BookingRequest(
        @NotNull(message = "customerId không được thiếu")
        Long customerId,

        @NotNull(message = "showtimeId không được thiếu")
        Long showtimeId,

        @NotNull(message = "quantity không được thiếu")
        @Min(value = 1, message = "quantity phải từ 1 đến 10")
        @Max(value = 10, message = "quantity phải từ 1 đến 10")
        Integer quantity) {
}
