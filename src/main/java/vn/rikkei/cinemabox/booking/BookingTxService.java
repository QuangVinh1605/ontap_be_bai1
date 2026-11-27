package vn.rikkei.cinemabox.booking;

import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.cinemabox.booking.dto.BookingResponse;
import vn.rikkei.cinemabox.common.ResourceNotFoundException;
import vn.rikkei.cinemabox.customer.Customer;
import vn.rikkei.cinemabox.customer.CustomerRepository;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

/**
 * Thực hiện các thao tác CSDL ngắn gọn cho quy trình đặt vé, tách khỏi bước gọi PaymentGateway.
 */
@Service
public class BookingTxService {

    private static final BigDecimal GOLD_DISCOUNT_RATE = new BigDecimal("0.9");

    private final CustomerRepository customerRepository;
    private final ShowtimeRepository showtimeRepository;
    private final BookingRepository bookingRepository;

    public BookingTxService(CustomerRepository customerRepository,
                            ShowtimeRepository showtimeRepository,
                            BookingRepository bookingRepository) {
        this.customerRepository = customerRepository;
        this.showtimeRepository = showtimeRepository;
        this.bookingRepository = bookingRepository;
    }

    public record BookingPricingContext(Long customerId, Long showtimeId, long totalAmount) {
    }

    public record ReserveResult(boolean reserved, int availableSeats) {
    }

    @Transactional(readOnly = true)
    public BookingPricingContext loadPricingContext(Long customerId, Long showtimeId, int quantity) {
        Customer customer = customerRepository.findById(customerId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy khách hàng id=" + customerId));
        Showtime showtime = showtimeRepository.findById(showtimeId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy suất chiếu id=" + showtimeId));

        long totalAmount = calculateTotalAmount(showtime.getPrice(), quantity, customer.getMemberLevel());
        return new BookingPricingContext(customer.getId(), showtime.getId(), totalAmount);
    }

    private static long calculateTotalAmount(long price, int quantity, String memberLevel) {
        BigDecimal rawAmount = BigDecimal.valueOf(price).multiply(BigDecimal.valueOf(quantity));
        if ("GOLD".equalsIgnoreCase(memberLevel)) {
            return rawAmount.multiply(GOLD_DISCOUNT_RATE)
                    .setScale(0, RoundingMode.FLOOR)
                    .longValueExact();
        }
        return rawAmount.longValueExact();
    }

    @Transactional
    public ReserveResult tryReserveSeats(Long showtimeId, int quantity) {
        int updated = showtimeRepository.reserveSeats(showtimeId, quantity);
        if (updated > 0) {
            return new ReserveResult(true, 0);
        }
        Integer availableSeats = showtimeRepository.findAvailableSeatsById(showtimeId);
        if (availableSeats == null) {
            throw new ResourceNotFoundException("Không tìm thấy suất chiếu id=" + showtimeId);
        }
        return new ReserveResult(false, availableSeats);
    }

    @Transactional
    public BookingResponse confirmBooking(Long customerId, Long showtimeId, int quantity,
                                          long totalAmount, String paymentRef) {
        Booking booking = new Booking();
        booking.setCustomer(customerRepository.getReferenceById(customerId));
        booking.setShowtime(showtimeRepository.getReferenceById(showtimeId));
        booking.setQuantity(quantity);
        booking.setTotalAmount(totalAmount);
        booking.setStatus("CONFIRMED");
        booking.setPaymentRef(paymentRef);

        Booking saved = bookingRepository.saveAndFlush(booking);
        return new BookingResponse(
                saved.getId(),
                customerId,
                showtimeId,
                saved.getQuantity(),
                saved.getTotalAmount(),
                saved.getStatus(),
                saved.getPaymentRef(),
                saved.getCreatedAt());
    }

    @Transactional
    public void releaseSeats(Long showtimeId, int quantity) {
        showtimeRepository.releaseSeats(showtimeId, quantity);
    }
}
