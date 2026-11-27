package vn.rikkei.cinemabox;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import vn.rikkei.cinemabox.booking.Booking;
import vn.rikkei.cinemabox.booking.BookingRepository;
import vn.rikkei.cinemabox.booking.dto.BookingRequest;
import vn.rikkei.cinemabox.movie.MovieRepository;
import vn.rikkei.cinemabox.showtime.RoomRepository;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class BookingConcurrencyTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ShowtimeRepository showtimeRepository;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private BookingRepository bookingRepository;

    private record HttpResult(int status, JsonNode body) {
    }

    private Showtime createShowtime(long price, int availableSeats) {
        Showtime s = new Showtime();
        s.setMovie(movieRepository.getReferenceById(1L));
        s.setRoom(roomRepository.getReferenceById(1L));
        s.setStartTime(LocalDateTime.of(2026, 12, 11, 20, 0));
        s.setPrice(price);
        s.setAvailableSeats(availableSeats);
        return showtimeRepository.saveAndFlush(s);
    }

    private HttpResult postBooking(Long customerId, Long showtimeId, int quantity) throws Exception {
        ResponseEntity<String> resp = restTemplate.postForEntity(
                "/api/bookings",
                new BookingRequest(customerId, showtimeId, quantity),
                String.class);
        JsonNode body = objectMapper.readTree(resp.getBody());
        return new HttpResult(resp.getStatusCode().value(), body);
    }

    @Test
    void concurrent10SeatsMixed20RequestsPreserveInvariantAndReturnExactErrors() throws Exception {
        int initialSeats = 10;
        Showtime showtime = createShowtime(200_000L, initialSeats);
        Long showtimeId = showtime.getId();

        int validThreads = 15;   // mỗi request 1 vé -> 200.000 (hợp lệ), vượt quá 10 ghế
        int failingThreads = 5;  // mỗi request 6 vé -> 1.200.000 (> 1.000.000 -> PAYMENT_FAILED)
        int totalThreads = validThreads + failingThreads;

        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<HttpResult>> futures = new ArrayList<>();

        for (int i = 0; i < totalThreads; i++) {
            final int qty = (i < failingThreads) ? 6 : 1;
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                return postBooking(2L, showtimeId, qty);
            }));
        }

        ready.await();
        start.countDown();

        int createdCount = 0;
        int paymentFailedCount = 0;
        int conflictCount = 0;
        for (Future<HttpResult> f : futures) {
            HttpResult res = f.get();
            if (res.status() == HttpStatus.CREATED.value()) {
                createdCount++;
                assertThat(res.body().get("status").asText()).isEqualTo("CONFIRMED");
                assertThat(res.body().get("paymentRef").asText()).isNotBlank().startsWith("PAY-");
            } else if (res.status() == HttpStatus.PAYMENT_REQUIRED.value()) {
                paymentFailedCount++;
                assertThat(res.body().get("error").asText()).isEqualTo("PAYMENT_FAILED");
            } else if (res.status() == HttpStatus.CONFLICT.value()) {
                conflictCount++;
                assertThat(res.body().get("error").asText()).isEqualTo("NOT_ENOUGH_SEATS");
            } else {
                throw new AssertionError("HTTP status bất ngờ: " + res.status() + " body=" + res.body());
            }
        }
        pool.shutdown();

        Integer remainingSeats = showtimeRepository.findAvailableSeatsById(showtimeId);
        List<Booking> confirmedBookings = bookingRepository.findAll().stream()
                .filter(b -> b.getShowtime().getId().equals(showtimeId) && "CONFIRMED".equals(b.getStatus()))
                .toList();
        int soldSeats = confirmedBookings.stream().mapToInt(Booking::getQuantity).sum();

        assertThat(remainingSeats).isNotNull().isGreaterThanOrEqualTo(0);
        assertThat(createdCount).isEqualTo(10);
        assertThat(soldSeats).isEqualTo(10);
        assertThat(remainingSeats).isZero();
        assertThat(remainingSeats + soldSeats).isEqualTo(initialSeats);
        assertThat(conflictCount).isGreaterThanOrEqualTo(5);
        assertThat(createdCount + paymentFailedCount + conflictCount).isEqualTo(totalThreads);
        assertThat(confirmedBookings)
                .hasSize(10)
                .allSatisfy(b -> assertThat(b.getPaymentRef()).isNotBlank().startsWith("PAY-"));
    }

    @Test
    void concurrentMixedValidAndFailingPaymentsPreserveSeatInvariant() throws Exception {
        int initialSeats = 12;
        Showtime showtime = createShowtime(120_000L, initialSeats);
        Long showtimeId = showtime.getId();

        int validThreads = 15;   // mỗi request 2 vé = 240.000 (thành công)
        int failingThreads = 15; // mỗi request 9 vé = 1.080.000 (PaymentFailedException -> 402)
        int totalThreads = validThreads + failingThreads;

        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<HttpResult>> futures = new ArrayList<>();

        for (int i = 0; i < totalThreads; i++) {
            final int qty = (i % 2 == 0) ? 2 : 9;
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                return postBooking(2L, showtimeId, qty);
            }));
        }

        ready.await();
        start.countDown();

        int createdCount = 0;
        int paymentFailedCount = 0;
        int conflictCount = 0;
        for (Future<HttpResult> f : futures) {
            HttpResult res = f.get();
            if (res.status() == HttpStatus.CREATED.value()) {
                createdCount++;
            } else if (res.status() == HttpStatus.PAYMENT_REQUIRED.value()) {
                paymentFailedCount++;
                assertThat(res.body().get("error").asText()).isEqualTo("PAYMENT_FAILED");
            } else if (res.status() == HttpStatus.CONFLICT.value()) {
                conflictCount++;
                assertThat(res.body().get("error").asText()).isEqualTo("NOT_ENOUGH_SEATS");
            } else {
                throw new AssertionError("HTTP status bất ngờ: " + res.status());
            }
        }
        pool.shutdown();

        Integer remainingSeats = showtimeRepository.findAvailableSeatsById(showtimeId);
        List<Booking> confirmedBookings = bookingRepository.findAll().stream()
                .filter(b -> b.getShowtime().getId().equals(showtimeId) && "CONFIRMED".equals(b.getStatus()))
                .toList();
        int soldSeats = confirmedBookings.stream().mapToInt(Booking::getQuantity).sum();

        assertThat(remainingSeats).isNotNull().isGreaterThanOrEqualTo(0);
        assertThat(createdCount).isEqualTo(6);
        assertThat(soldSeats).isEqualTo(12);
        assertThat(remainingSeats).isZero();
        assertThat(remainingSeats + soldSeats).isEqualTo(initialSeats);
        assertThat(paymentFailedCount + conflictCount).isEqualTo(totalThreads - createdCount);
        assertThat(confirmedBookings)
                .hasSize(6)
                .allSatisfy(b -> assertThat(b.getPaymentRef()).isNotBlank().startsWith("PAY-"));
    }

    @Test
    void validRequestsAreNotRejectedWith409WhenSeatsAreOnlyHeldByFailingRequests() throws Exception {
        int initialSeats = 20;
        Showtime showtime = createShowtime(120_000L, initialSeats);
        Long showtimeId = showtime.getId();

        int failingThreads = 10; // mỗi request 9 vé -> tổng tiền 1.080.000 -> lỗi 402
        int validThreads = 5;    // mỗi request 2 vé -> tổng 10 vé <= 20 ghế trống
        int totalThreads = failingThreads + validThreads;

        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<HttpResult>> validFutures = new ArrayList<>();
        List<Future<HttpResult>> failingFutures = new ArrayList<>();

        for (int i = 0; i < failingThreads; i++) {
            failingFutures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                return postBooking(2L, showtimeId, 9);
            }));
        }
        for (int i = 0; i < validThreads; i++) {
            validFutures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                return postBooking(2L, showtimeId, 2);
            }));
        }

        ready.await();
        start.countDown();

        for (Future<HttpResult> f : validFutures) {
            HttpResult res = f.get();
            assertThat(res.status()).isEqualTo(HttpStatus.CREATED.value());
            assertThat(res.body().get("status").asText()).isEqualTo("CONFIRMED");
            assertThat(res.body().get("paymentRef").asText()).isNotBlank().startsWith("PAY-");
        }
        for (Future<HttpResult> f : failingFutures) {
            HttpResult res = f.get();
            assertThat(res.status()).isEqualTo(HttpStatus.PAYMENT_REQUIRED.value());
            assertThat(res.body().get("error").asText()).isEqualTo("PAYMENT_FAILED");
        }
        pool.shutdown();

        Integer remainingSeats = showtimeRepository.findAvailableSeatsById(showtimeId);
        List<Booking> confirmedBookings = bookingRepository.findAll().stream()
                .filter(b -> b.getShowtime().getId().equals(showtimeId) && "CONFIRMED".equals(b.getStatus()))
                .toList();
        int soldSeats = confirmedBookings.stream().mapToInt(Booking::getQuantity).sum();

        assertThat(soldSeats).isEqualTo(10);
        assertThat(remainingSeats).isEqualTo(10);
        assertThat(remainingSeats + soldSeats).isEqualTo(initialSeats);
        assertThat(confirmedBookings)
                .hasSize(5)
                .allSatisfy(b -> assertThat(b.getPaymentRef()).isNotBlank().startsWith("PAY-"));
    }

    @Test
    void highConcurrencySameShowtimeDoesNotTimeoutOrOversell() throws Exception {
        int initialSeats = 50;
        Showtime showtime = createShowtime(80_000L, initialSeats);
        Long showtimeId = showtime.getId();

        int totalThreads = 60;
        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<HttpResult>> futures = new ArrayList<>();

        for (int i = 0; i < totalThreads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                return postBooking(2L, showtimeId, 1);
            }));
        }

        ready.await();
        long t0 = System.currentTimeMillis();
        start.countDown();

        int createdCount = 0;
        int conflictCount = 0;
        for (Future<HttpResult> f : futures) {
            HttpResult res = f.get();
            if (res.status() == HttpStatus.CREATED.value()) {
                createdCount++;
            } else if (res.status() == HttpStatus.CONFLICT.value()) {
                conflictCount++;
                assertThat(res.body().get("error").asText()).isEqualTo("NOT_ENOUGH_SEATS");
            } else {
                throw new AssertionError("HTTP status bất ngờ: " + res.status());
            }
        }
        long elapsedMs = System.currentTimeMillis() - t0;
        pool.shutdown();

        Integer remainingSeats = showtimeRepository.findAvailableSeatsById(showtimeId);
        int soldSeats = bookingRepository.findAll().stream()
                .filter(b -> b.getShowtime().getId().equals(showtimeId) && "CONFIRMED".equals(b.getStatus()))
                .mapToInt(Booking::getQuantity)
                .sum();

        assertThat(createdCount).isEqualTo(50);
        assertThat(conflictCount).isEqualTo(10);
        assertThat(remainingSeats).isZero();
        assertThat(soldSeats).isEqualTo(50);
        assertThat(elapsedMs).isLessThan(3500L);
    }
}
