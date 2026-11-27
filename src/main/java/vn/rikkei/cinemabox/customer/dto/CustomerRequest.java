package vn.rikkei.cinemabox.customer.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CustomerRequest(
        @NotBlank(message = "không được để trống")
        @Size(max = 100, message = "tối đa 100 ký tự")
        String fullName,

        @NotBlank(message = "không được để trống")
        @Email(message = "phải là email hợp lệ")
        @Size(max = 150, message = "tối đa 150 ký tự")
        String email,

        @Pattern(regexp = "^0\\d{9}$", message = "phải gồm đúng 10 chữ số và bắt đầu bằng 0")
        String phone,

        @Pattern(regexp = "^(STANDARD|GOLD)$", message = "chỉ nhận STANDARD hoặc GOLD")
        String memberLevel) {
}
