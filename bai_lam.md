# Bài làm CinemaBox – Database + Backend

Họ tên: Nguyễn Quang Vinh
Mã sinh viên:B24DTCN452
Lớp: CNTT1

## Pha 1 (không dùng AI)

Tự đánh dấu phần đã xong trước mốc 1 (chỉ để GV tham khảo, không thay cho kết quả chấm):

- [x] I1  - [x ] I2  - [x ] I3  - [x ] Endpoint GET /api/showtimes/{id}
- [x] F1  - [x ] F2  - [x ] F3  - [x ] API khách hàng (tạo, xem, danh sách, validate, lỗi)

Ghi chú (nếu có):

## Pha 2 (được dùng AI)

### Cách bạn chống bán vượt số ghế khi nhiều người đặt cùng lúc

Chọn phương pháp **cập nhật nguyên tử có điều kiện (conditional atomic update)** tại CSDL (`ShowtimeRepository.reserveSeats`: `UPDATE Showtime s SET s.availableSeats = s.availableSeats - :quantity WHERE s.id = :showtimeId AND s.availableSeats >= :quantity`) trong một transaction ngắn (`BookingTxService.tryReserveSeats`), kết hợp với bộ điều phối in-flight trong bộ nhớ (`ShowtimeFlightTracker`) và tách `PaymentGateway.charge` (~80ms) ra hoàn toàn ngoài DB transaction. Cách này vừa đảm bảo không bao giờ trừ âm hoặc bán vượt số ghế trống, vừa không giữ row lock CSDL hay chiếm connection HikariCP suốt 80ms gọi cổng thanh toán gây nghẽn hoặc quá `LOCK_TIMEOUT`. Đồng thời, `ShowtimeFlightTracker` theo dõi số ghế đang chờ thanh toán (`chargingSeats`) để các request hợp lệ đến cùng lúc không bị từ chối `409 NOT_ENOUGH_SEATS` oan trong lúc request khác tạm giữ ghế rồi bị lỗi thanh toán. Ràng buộc `CONSTRAINT chk_showtimes_available_seats CHECK (available_seats >= 0)` trong `schema.sql` tạo thêm lớp bảo vệ trực tiếp ở tầng CSDL. Giải pháp đã được kiểm chứng bằng `BookingConcurrencyTest` dùng `ExecutorService` + `CountDownLatch` (tới 60 luồng đồng thời, hỗn hợp cả request thành công lẫn lỗi thanh toán) và giữ nguyên bất biến `số ghế ban đầu = available_seats + tổng quantity CONFIRMED`.

### Cách bạn hoàn tác khi thanh toán lỗi

Do bước gọi `PaymentGateway.charge(customerId, totalAmount)` nằm hoàn toàn ngoài DB transaction sau khi đã giữ ghế ở bước `tryReserveSeats`, nếu cổng thanh toán ném `PaymentFailedException` (khi `totalAmount > 1.000.000`) hoặc phát sinh lỗi trước khi lưu đơn, khối `finally` trong `BookingService.create` kiểm tra `confirmed == false` và gọi `BookingTxService.releaseSeats(showtimeId, quantity)` để thực hiện giao dịch bù hoàn trả ghế (`UPDATE Showtime s SET s.availableSeats = s.availableSeats + :quantity WHERE s.id = :showtimeId`). Sau khi DB hoàn ghế xong, `ShowtimeFlightTracker.ShowtimeState.finishCharge(quantity)` mới giảm `chargingSeats`, tăng version và gọi `signalAll()` đánh thức các luồng đang chờ. Bản ghi `Booking` trạng thái `"CONFIRMED"` chỉ được tạo trong `BookingTxService.confirmBooking` khi `charge()` thành công, nên khi thanh toán lỗi không có bản ghi `CONFIRMED` nào tồn tại trong DB, `available_seats` giữ nguyên và `GlobalExceptionHandler` trả về HTTP `402` với mã `"PAYMENT_FAILED"`.

### Test bạn đã viết (tên lớp, tên test, mỗi test kiểm tra điều gì)

- **`BookingApiTest`** (7 test kiểm tra chức năng, validate, tính tiền và hoàn tác qua `MockMvc`):
  - `validationFailedWhenFieldsMissingOrQuantityOutOfRange`: kiểm tra thiếu trường (`customerId`, `showtimeId`, `quantity`) hoặc `quantity` ngoài `[1, 10]` (`0`, `-1`, `11`) trả HTTP `400` với `error = "VALIDATION_FAILED"`.
  - `notFoundWhenCustomerOrShowtimeMissing`: kiểm tra `customerId` hoặc `showtimeId` không tồn tại trả HTTP `404` với `error = "NOT_FOUND"`, không đổi `available_seats`.
  - `conflictNotEnoughSeatsLeavesDatabaseUnchanged`: kiểm tra đặt vượt số ghế trống trả HTTP `409` với `error = "NOT_ENOUGH_SEATS"`, dữ liệu ghế và `bookings` không đổi.
  - `standardCustomerSuccessReturns201AllEightFieldsAndDecrementsSeats`: kiểm tra đặt vé hợp lệ trả HTTP `201`, đủ 8 trường JSON đúng định dạng (`paymentRef` dạng `PAY-...`, `createdAt` dạng `yyyy-MM-ddTHH:mm:ss`), lưu `Booking` `CONFIRMED` và trừ đúng `available_seats`.
  - `goldCustomerReceives10PercentDiscountFlooredToDong`: kiểm tra khách hạng `GOLD` giảm 10% làm tròn xuống tới đồng (cả số lẻ `floor(10001 * 0.9) = 9000` và số chẵn `120000 * 2 * 0.9 = 216000`).
  - `paymentFailedReturns402AndRestoresSeatsWithNoConfirmedBooking`: kiểm tra tổng tiền > `1.000.000` trả HTTP `402` với `error = "PAYMENT_FAILED"`, hoàn nguyên `available_seats` và không có vé `CONFIRMED` nào được lưu.
  - `goldDiscountAllowsBookingThatWouldOtherwiseExceedPaymentLimit`: kiểm tra khách `GOLD` đặt 9 vé giá `120.000` (`972.000 <= 1.000.000`) vẫn thanh toán thành công (`201`).
- **`BookingConcurrencyTest`** (4 test đồng thời đa luồng qua HTTP thật bằng `TestRestTemplate` + `ExecutorService` + `CountDownLatch`):
  - `concurrent10SeatsMixed20RequestsPreserveInvariantAndReturnExactErrors`: suất chiếu `10` ghế với `20` request đồng thời (`15` hợp lệ `qty=1` + `5` lỗi thanh toán `qty=6`) kiểm tra `available_seats >= 0`, bất biến `10 = remaining + sold`, `paymentRef` khác rỗng, hết ghế trả `409 NOT_ENOUGH_SEATS`, lỗi thanh toán trả `402 PAYMENT_FAILED`.
  - `concurrentMixedValidAndFailingPaymentsPreserveSeatInvariant`: suất chiếu `12` ghế với `30` luồng đồng thời (`15` hợp lệ `qty=2` + `15` lỗi thanh toán `qty=9`) kiểm tra bán đúng `6` vé (`12` ghế), `available_seats == 0`, không bán vượt ghế.
  - `validRequestsAreNotRejectedWith409WhenSeatsAreOnlyHeldByFailingRequests`: suất chiếu `20` ghế với `10` luồng lỗi thanh toán (`qty=9`) và `5` luồng hợp lệ (`qty=2`) chạy song song, xác nhận cả `5` request hợp lệ đều đặt thành công `201` (không bị `409` oan) và `10` request lỗi nhận `402 PAYMENT_FAILED`.
  - `highConcurrencySameShowtimeDoesNotTimeoutOrOversell`: `60` luồng đặt đồng thời (`qty=1`) vào suất chiếu `50` ghế, xác nhận đúng `50` vé `201`, `10` request `409 NOT_ENOUGH_SEATS`, `available_seats == 0`, không nghẽn lock timeout.

*(Toàn bộ 13 test gồm 2 test trong `TuKiemTraTest`, 7 test trong `BookingApiTest` và 4 test trong `BookingConcurrencyTest` đều pass khi chạy `mvn test`.)*


### Nhật ký dùng AI

| # | Bạn hỏi AI điều gì | AI gợi ý gì | Bạn giữ / sửa / bỏ, vì sao |
|---|---|---|---|
| 1 | Đọc toàn bộ mã nguồn dự án và đề xuất phương án thiết kế cho `POST /api/bookings` (cấu trúc bảng/entity/lỗi, xử lý đồng thời khi `PaymentGateway` mất 80ms, danh sách file cần sửa/tạo) trước khi viết code. | Dùng mô hình Reserve ghế nguyên tử trong TX1 ngắn (`UPDATE ... WHERE available_seats >= :qty`) → gọi `PaymentGateway.charge` ngoài transaction → chốt `Booking` hoặc hoàn ghế trong TX2 ngắn; kèm `ShowtimeFlightTracker` theo dõi ghế in-flight và thêm `NotEnoughSeatsException` (`409 NOT_ENOUGH_SEATS`), handler `PaymentFailedException` (`402 PAYMENT_FAILED`). | **Giữ** toàn bộ phương án thiết kế vì vừa chống bán vượt ghế, vừa không giữ DB lock/connection qua 80ms gọi thanh toán và tránh trả `409` oan khi có request đồng thời bị lỗi thanh toán. |
| 2 | Yêu cầu triển khai code `POST /api/bookings` theo thiết kế đã chốt; lưu ý tính giảm 10% hạng `GOLD` làm tròn xuống, format `createdAt` `yyyy-MM-ddTHH:mm:ss`, đúng mã HTTP/error, không sửa `FakePaymentGateway` và `TuKiemTraTest`, rồi chạy `mvn test`. | Tạo `BookingRequest`, `BookingResponse` (`@JsonFormat`), `BookingController`, `BookingService`, `BookingTxService` (dùng `BigDecimal` + `RoundingMode.FLOOR`), `ShowtimeFlightTracker`, `NotEnoughSeatsException`; cập nhật `ShowtimeRepository`, `GlobalExceptionHandler`, `schema.sql` (`CHECK available_seats >= 0`), viết test ban đầu và chạy `mvn test` pass 12/12. | **Giữ** code triển khai (đạt yêu cầu không đụng `FakePaymentGateway`/`TuKiemTraTest`); **bổ sung thêm** yêu cầu siết chặt và mở rộng test tự động cho đầy đủ các ca nghiệp vụ và đồng thời. |
| 3 | Viết bộ test JUnit 5 trong file mới (không sửa `TuKiemTraTest`) kiểm chứng toàn diện: rollback khi thanh toán lỗi (`402 PAYMENT_FAILED`), test đồng thời `ExecutorService` + `CountDownLatch` (suất chiếu giới hạn ghế, hỗn hợp hợp lệ + lỗi thanh toán, kiểm tra bất biến & `409 NOT_ENOUGH_SEATS`), test chức năng cơ bản (201 đủ 8 trường, `GOLD`, `400`, `404`), rồi chạy `mvn test`. | Mở rộng `BookingApiTest` (7 test: đủ 8 trường JSON `201`, giảm giá `GOLD` làm tròn xuống, validation `400`, `404`, `409`, rollback `402`) và `BookingConcurrencyTest` (4 test đa luồng, gồm ca 10 ghế / 20 request hỗn hợp kiểm tra `available_seats >= 0`, bất biến ghế, `paymentRef`, `error` JSON `NOT_ENOUGH_SEATS`/`PAYMENT_FAILED`); chạy `mvn test` đạt 13/13 pass. | **Giữ** toàn bộ 2 file test mới vì bao phủ đầy đủ các quy tắc 1–6 và bất biến đồng thời, chạy `mvn test` xanh 100% (13/13) mà không sửa `TuKiemTraTest`. |
