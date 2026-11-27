package vn.rikkei.cinemabox.customer.dto;

import java.time.LocalDateTime;
import vn.rikkei.cinemabox.customer.Customer;

public record CustomerResponse(
        Long id,
        String fullName,
        String email,
        String phone,
        String memberLevel,
        LocalDateTime createdAt
) {

    public static CustomerResponse from(Customer customer) {
        return new CustomerResponse(customer.getId(), customer.getFullName(), customer.getEmail(),
                customer.getPhone(), customer.getMemberLevel(), customer.getCreatedAt());
    }
}
