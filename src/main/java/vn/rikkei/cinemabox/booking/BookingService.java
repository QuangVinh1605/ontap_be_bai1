package vn.rikkei.cinemabox.booking;

import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import vn.rikkei.cinemabox.booking.BookingTxService.BookingPricingContext;
import vn.rikkei.cinemabox.booking.BookingTxService.ReserveResult;
import vn.rikkei.cinemabox.booking.ShowtimeFlightTracker.ShowtimeState;
import vn.rikkei.cinemabox.booking.dto.BookingRequest;
import vn.rikkei.cinemabox.booking.dto.BookingResponse;
import vn.rikkei.cinemabox.payment.PaymentGateway;

/**
 * Điều phối quy trình đặt vé: giữ ghế nguyên tử trong DB, gọi cổng thanh toán ngoài transaction
 * để không giữ lock DB lâu, rồi chốt booking hoặc hoàn ghế nếu thanh toán thất bại.
 */
@Service
public class BookingService {

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);
    private static final long MAX_WAIT_MILLIS = 10_000L;

    private final BookingTxService bookingTxService;
    private final PaymentGateway paymentGateway;
    private final ShowtimeFlightTracker flightTracker;

    public BookingService(BookingTxService bookingTxService,
                          PaymentGateway paymentGateway,
                          ShowtimeFlightTracker flightTracker) {
        this.bookingTxService = bookingTxService;
        this.paymentGateway = paymentGateway;
        this.flightTracker = flightTracker;
    }

    public BookingResponse create(BookingRequest request) {
        Long customerId = request.customerId();
        Long showtimeId = request.showtimeId();
        int quantity = request.quantity();

        BookingPricingContext context = bookingTxService.loadPricingContext(customerId, showtimeId, quantity);
        ShowtimeState flightState = flightTracker.forShowtime(showtimeId);

        reserveSeatsWithWait(showtimeId, quantity, flightState);

        boolean confirmed = false;
        try {
            String paymentRef = paymentGateway.charge(context.customerId(), context.totalAmount());
            BookingResponse response = bookingTxService.confirmBooking(
                    context.customerId(),
                    context.showtimeId(),
                    quantity,
                    context.totalAmount(),
                    paymentRef);
            confirmed = true;
            return response;
        } finally {
            if (!confirmed) {
                try {
                    bookingTxService.releaseSeats(showtimeId, quantity);
                } catch (RuntimeException ex) {
                    log.error("Không thể hoàn trả {} ghế cho suất chiếu id={}", quantity, showtimeId, ex);
                }
            }
            flightState.finishCharge(quantity);
        }
    }

    private void reserveSeatsWithWait(Long showtimeId, int quantity, ShowtimeState flightState) {
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(MAX_WAIT_MILLIS);
        while (true) {
            long seenVersion = flightState.beginReserve();
            boolean reserved = false;
            int availableSeats = 0;
            try {
                ReserveResult result = bookingTxService.tryReserveSeats(showtimeId, quantity);
                reserved = result.reserved();
                availableSeats = result.availableSeats();
            } finally {
                flightState.endReserve(reserved ? quantity : 0);
            }

            if (reserved) {
                return;
            }

            long remainingNanos = deadlineNanos - System.nanoTime();
            if (remainingNanos <= 0
                    || !flightState.waitForPotentialRelease(seenVersion, availableSeats, quantity, remainingNanos)) {
                throw new NotEnoughSeatsException(
                        "Suất chiếu id=" + showtimeId + " không còn đủ " + quantity + " ghế trống");
            }
        }
    }
}
