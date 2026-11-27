package vn.rikkei.cinemabox.showtime.dto.response;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.LocalDateTime;

public record ShowtimeResponse(
        Long id,
        String movieTitle,
        String roomName,
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
        LocalDateTime startTime,
        Long price,
        Integer availableSeats) {
}
