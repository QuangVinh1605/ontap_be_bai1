package vn.rikkei.cinemabox.booking.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record BookingRequest(
        @NotNull(message = "không được để trống")
        Long customerId,

        @NotNull(message = "không được để trống")
        Long showtimeId,

        @NotNull(message = "không được để trống")
        @Min(value = 1, message = "phải từ 1 đến 10")
        @Max(value = 10, message = "phải từ 1 đến 10")
        Integer quantity) {
}
