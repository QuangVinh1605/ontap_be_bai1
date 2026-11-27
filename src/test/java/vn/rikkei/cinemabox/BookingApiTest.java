package vn.rikkei.cinemabox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.rikkei.cinemabox.booking.Booking;
import vn.rikkei.cinemabox.booking.BookingRepository;
import vn.rikkei.cinemabox.movie.MovieRepository;
import vn.rikkei.cinemabox.showtime.RoomRepository;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

@SpringBootTest
@AutoConfigureMockMvc
class BookingApiTest {

    @Autowired
    private MockMvc mvc;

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

    private Showtime createShowtime(long price, int availableSeats) {
        Showtime s = new Showtime();
        s.setMovie(movieRepository.getReferenceById(1L));
        s.setRoom(roomRepository.getReferenceById(1L));
        s.setStartTime(LocalDateTime.of(2026, 12, 10, 19, 0));
        s.setPrice(price);
        s.setAvailableSeats(availableSeats);
        return showtimeRepository.saveAndFlush(s);
    }

    @Test
    void validationFailedWhenFieldsMissingOrQuantityOutOfRange() throws Exception {
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.path").value("/api/bookings"))
                .andExpect(jsonPath("$.details.length()").value(3));

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"showtimeId\":9,\"quantity\":2}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":2,\"quantity\":2}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":2,\"showtimeId\":9}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":2,\"showtimeId\":9,\"quantity\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":2,\"showtimeId\":9,\"quantity\":-1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":2,\"showtimeId\":9,\"quantity\":11}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
    }

    @Test
    void notFoundWhenCustomerOrShowtimeMissing() throws Exception {
        Showtime showtime = createShowtime(80_000L, 10);

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":9999,\"showtimeId\":" + showtime.getId() + ",\"quantity\":2}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("NOT_FOUND"))
                .andExpect(jsonPath("$.path").value("/api/bookings"));

        assertThat(showtimeRepository.findAvailableSeatsById(showtime.getId())).isEqualTo(10);

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":2,\"showtimeId\":9999,\"quantity\":2}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("NOT_FOUND"))
                .andExpect(jsonPath("$.path").value("/api/bookings"));
    }

    @Test
    void conflictNotEnoughSeatsLeavesDatabaseUnchanged() throws Exception {
        Showtime showtime = createShowtime(80_000L, 3);
        long bookingsBefore = bookingRepository.count();

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":2,\"showtimeId\":" + showtime.getId() + ",\"quantity\":4}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("NOT_ENOUGH_SEATS"))
                .andExpect(jsonPath("$.path").value("/api/bookings"));

        assertThat(showtimeRepository.findAvailableSeatsById(showtime.getId())).isEqualTo(3);
        assertThat(bookingRepository.count()).isEqualTo(bookingsBefore);
    }

    @Test
    void standardCustomerSuccessReturns201AllEightFieldsAndDecrementsSeats() throws Exception {
        Showtime showtime = createShowtime(80_000L, 10);

        MvcResult result = mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":2,\"showtimeId\":" + showtime.getId() + ",\"quantity\":2}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.customerId").value(2))
                .andExpect(jsonPath("$.showtimeId").value(showtime.getId()))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.totalAmount").value(160_000))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.paymentRef", startsWith("PAY-")))
                .andExpect(jsonPath("$.createdAt", matchesPattern("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}$")))
                .andReturn();

        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(json.size()).isEqualTo(8);
        Long bookingId = json.get("id").asLong();

        Booking saved = bookingRepository.findById(bookingId).orElseThrow();
        assertThat(saved.getStatus()).isEqualTo("CONFIRMED");
        assertThat(saved.getPaymentRef()).isEqualTo(json.get("paymentRef").asText());
        assertThat(saved.getTotalAmount()).isEqualTo(160_000L);
        assertThat(showtimeRepository.findAvailableSeatsById(showtime.getId())).isEqualTo(8);
    }

    @Test
    void goldCustomerReceives10PercentDiscountFlooredToDong() throws Exception {
        Showtime oddPriceShowtime = createShowtime(10_001L, 10);

        // customerId=1 là hạng GOLD -> floor(10001 * 1 * 0.9) = floor(9000.9) = 9000
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":1,\"showtimeId\":" + oddPriceShowtime.getId() + ",\"quantity\":1}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(9_000))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        assertThat(showtimeRepository.findAvailableSeatsById(oddPriceShowtime.getId())).isEqualTo(9);

        Showtime standardPriceShowtime = createShowtime(120_000L, 10);

        // customerId=1 là hạng GOLD -> floor(120000 * 2 * 0.9) = 216000
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":1,\"showtimeId\":" + standardPriceShowtime.getId() + ",\"quantity\":2}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(216_000))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        assertThat(showtimeRepository.findAvailableSeatsById(standardPriceShowtime.getId())).isEqualTo(8);
    }

    @Test
    void paymentFailedReturns402AndRestoresSeatsWithNoConfirmedBooking() throws Exception {
        Showtime showtime = createShowtime(120_000L, 15);
        long bookingsBefore = bookingRepository.count();

        // customerId=2 là STANDARD -> 120000 * 9 = 1080000 > 1000000 -> PaymentFailedException
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":2,\"showtimeId\":" + showtime.getId() + ",\"quantity\":9}"))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.status").value(402))
                .andExpect(jsonPath("$.error").value("PAYMENT_FAILED"))
                .andExpect(jsonPath("$.path").value("/api/bookings"));

        assertThat(showtimeRepository.findAvailableSeatsById(showtime.getId())).isEqualTo(15);
        assertThat(bookingRepository.count()).isEqualTo(bookingsBefore);
        boolean hasConfirmedForShowtime = bookingRepository.findAll().stream()
                .anyMatch(b -> b.getShowtime().getId().equals(showtime.getId()) && "CONFIRMED".equals(b.getStatus()));
        assertThat(hasConfirmedForShowtime).isFalse();
    }

    @Test
    void goldDiscountAllowsBookingThatWouldOtherwiseExceedPaymentLimit() throws Exception {
        Showtime showtime = createShowtime(120_000L, 15);

        // customerId=1 là GOLD -> floor(120000 * 9 * 0.9) = 972000 <= 1000000 -> thành công
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":1,\"showtimeId\":" + showtime.getId() + ",\"quantity\":9}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(972_000))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        assertThat(showtimeRepository.findAvailableSeatsById(showtime.getId())).isEqualTo(6);
    }
}
