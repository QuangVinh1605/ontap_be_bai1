# Bài làm CinemaBox – Database + Backend

Họ tên: Nguyễn Quang Vinh
Mã sinh viên:B24DTCN452
Lớp: CNTT1

## Pha 1 (không dùng AI)

Tự đánh dấu phần đã xong trước mốc 1 (chỉ để GV tham khảo, không thay cho kết quả chấm):

- [x] I1  - [x ] I2  - [x ] I3  - [x ] Endpoint GET /api/showtimes/{id}
- [x ] F1  - [x ] F2  - [x ] F3  - [x ] API khách hàng (tạo, xem, danh sách, validate, lỗi)

Ghi chú (nếu có):

## Pha 2 (được dùng AI)

### Cách bạn chống bán vượt số ghế khi nhiều người đặt cùng lúc

(2–5 câu: chọn cách nào, vì sao, đã kiểm chứng bằng gì)

### Cách bạn hoàn tác khi thanh toán lỗi

### Test bạn đã viết (tên lớp, tên test, mỗi test kiểm tra điều gì)

### Nhật ký dùng AI

| # | Bạn hỏi AI điều gì | AI gợi ý gì | Bạn giữ / sửa / bỏ, vì sao |
|---|---|---|---|
| 1 | Đọc toàn bộ mã nguồn dự án và đề xuất phương án thiết kế cho `POST /api/bookings` (cấu trúc bảng/entity/lỗi, xử lý đồng thời khi `PaymentGateway` mất 80ms, danh sách file cần sửa/tạo) trước khi viết code. | Dùng mô hình Reserve ghế nguyên tử trong TX1 ngắn (`UPDATE ... WHERE available_seats >= :qty`) → gọi `PaymentGateway.charge` ngoài transaction → chốt `Booking` hoặc hoàn ghế trong TX2 ngắn; kèm `ShowtimeFlightTracker` theo dõi ghế in-flight và thêm `NotEnoughSeatsException` (`409 NOT_ENOUGH_SEATS`), handler `PaymentFailedException` (`402 PAYMENT_FAILED`). | **Giữ** toàn bộ phương án thiết kế vì vừa chống bán vượt ghế, vừa không giữ DB lock/connection qua 80ms gọi thanh toán và tránh trả `409` oan khi có request đồng thời bị lỗi thanh toán. |
| 2 | Yêu cầu triển khai code `POST /api/bookings` theo thiết kế đã chốt; lưu ý tính giảm 10% hạng `GOLD` làm tròn xuống, format `createdAt` `yyyy-MM-ddTHH:mm:ss`, đúng mã HTTP/error, không sửa `FakePaymentGateway` và `TuKiemTraTest`, rồi chạy `mvn test`. | Tạo `BookingRequest`, `BookingResponse` (`@JsonFormat`), `BookingController`, `BookingService`, `BookingTxService` (dùng `BigDecimal` + `RoundingMode.FLOOR`), `ShowtimeFlightTracker`, `NotEnoughSeatsException`; cập nhật `ShowtimeRepository`, `GlobalExceptionHandler`, `schema.sql` (`CHECK available_seats >= 0`), viết test ban đầu và chạy `mvn test` pass 12/12. | **Giữ** code triển khai (đạt yêu cầu không đụng `FakePaymentGateway`/`TuKiemTraTest`); **bổ sung thêm** yêu cầu siết chặt và mở rộng test tự động cho đầy đủ các ca nghiệp vụ và đồng thời. |
| 3 | Viết bộ test JUnit 5 trong file mới (không sửa `TuKiemTraTest`) kiểm chứng toàn diện: rollback khi thanh toán lỗi (`402 PAYMENT_FAILED`), test đồng thời `ExecutorService` + `CountDownLatch` (suất chiếu giới hạn ghế, hỗn hợp hợp lệ + lỗi thanh toán, kiểm tra bất biến & `409 NOT_ENOUGH_SEATS`), test chức năng cơ bản (201 đủ 8 trường, `GOLD`, `400`, `404`), rồi chạy `mvn test`. | Mở rộng `BookingApiTest` (7 test: đủ 8 trường JSON `201`, giảm giá `GOLD` làm tròn xuống, validation `400`, `404`, `409`, rollback `402`) và `BookingConcurrencyTest` (4 test đa luồng, gồm ca 10 ghế / 20 request hỗn hợp kiểm tra `available_seats >= 0`, bất biến ghế, `paymentRef`, `error` JSON `NOT_ENOUGH_SEATS`/`PAYMENT_FAILED`); chạy `mvn test` đạt 13/13 pass. | **Giữ** toàn bộ 2 file test mới vì bao phủ đầy đủ các quy tắc 1–6 và bất biến đồng thời, chạy `mvn test` xanh 100% (13/13) mà không sửa `TuKiemTraTest`. |
