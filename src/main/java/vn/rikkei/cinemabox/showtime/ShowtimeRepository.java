package vn.rikkei.cinemabox.showtime;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ShowtimeRepository extends JpaRepository<Showtime, Long> {

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Showtime s SET s.availableSeats = s.availableSeats - :quantity "
            + "WHERE s.id = :showtimeId AND s.availableSeats >= :quantity")
    int reserveSeats(@Param("showtimeId") Long showtimeId, @Param("quantity") int quantity);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Showtime s SET s.availableSeats = s.availableSeats + :quantity "
            + "WHERE s.id = :showtimeId")
    int releaseSeats(@Param("showtimeId") Long showtimeId, @Param("quantity") int quantity);

    @Query("SELECT s.availableSeats FROM Showtime s WHERE s.id = :showtimeId")
    Integer findAvailableSeatsById(@Param("showtimeId") Long showtimeId);
}
