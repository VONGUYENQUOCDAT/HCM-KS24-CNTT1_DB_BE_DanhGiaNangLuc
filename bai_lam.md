# Bài làm CinemaBox – Database + Backend

Họ tên: Võ Nguyễn Quốc Đạt
Mã sinh viên: N24DTCN105
Lớp: KS24-CNTT1

## Pha 1 (không dùng AI)

Tự đánh dấu phần đã xong trước mốc 1 (chỉ để GV tham khảo, không thay cho kết quả chấm):

- [x] I1  - [x] I2  - [x] I3  - [x] Endpoint GET /api/movies/{id}/showtimes
- [x] F1  - [x] F2  - [x] F3  - [x] API khách hàng (tạo, xem, danh sách, validate, lỗi)

Ghi chú (nếu có):

## Pha 2 (được dùng AI)

### Cách bạn chống bán vượt số ghế khi nhiều người đặt cùng lúc

Sử dụng khóa bi quan ở mức dòng (`@Lock(LockModeType.PESSIMISTIC_WRITE)` tương ứng `SELECT ... FOR UPDATE`) trong `ShowtimeRepository.findByIdForUpdate` bên trong phương thức `@Transactional` của `BookingService.create`. Cách này đảm bảo các yêu cầu đặt cùng một suất chiếu phải xử lý tuần tự trên đúng bản ghi suất chiếu đó, không bán vượt số ghế và không chặn lẫn nhau giữa các suất chiếu khác nhau. Đồng thời bổ sung ràng buộc `CHECK (available_seats >= 0)` trong `schema.sql` làm lớp bảo vệ cuối ở mức cơ sở dữ liệu. Đã kiểm chứng bằng hai test đồng thời trong `BookingTest` (nhiều luồng đặt cùng suất và đồng thời lẫn thanh toán lỗi).

### Cách bạn hoàn tác khi thanh toán lỗi

Toàn bộ thao tác đọc/khóa suất chiếu, trừ `available_seats`, gọi `PaymentGateway.charge(...)` và lưu `Booking` nằm trong cùng một `@Transactional`. Khi `FakePaymentGateway` từ chối giao dịch (vượt 1.000.000 đồng) và ném `PaymentFailedException` (là `RuntimeException`), Spring tự động rollback toàn bộ transaction nên số ghế `available_seats` được giữ nguyên và không có bản ghi `bookings` nào được lưu; `GlobalExceptionHandler` bắt `PaymentFailedException` và trả về `402 PAYMENT_FAILED`.

### Test bạn đã viết (tên lớp, tên test, mỗi test kiểm tra điều gì)

Lớp `vn.rikkei.cinemabox.BookingTest`:
- `datVeHopLe_khachGoldGiam5PhanTramVaTruGhe`: Kiểm tra đặt vé hợp lệ cho khách `GOLD` được giảm 5%, trả về `201`, có `paymentRef` và trừ đúng số ghế.
- `thanhToanBiTuChoi_hoanTacDuLieu`: Kiểm tra khi tổng tiền vượt hạn mức 1.000.000 đồng, API trả về `402 PAYMENT_FAILED`, số ghế còn trống không đổi và không có vé `CONFIRMED` mới.
- `huyVeConfirmed_traLaiGheVaChanHuyLai`: Kiểm tra `POST /api/bookings/{id}/cancel` chuyển trạng thái sang `CANCELLED`, cộng trả lại ghế; huỷ lần hai trả `409 INVALID_STATE`; vé không tồn tại trả `404 NOT_FOUND`.
- `datVeDongThoi_khongBanVuotSoGhe`: Gửi 10 request đồng thời vào suất còn 5 ghế, kiểm tra đúng 5 request trả `201`, 5 request trả `409`, ghế còn lại bằng 0 và tổng ghế khớp tổng vé `CONFIRMED`.
- `datVeDongThoiLanThanhToanLoi_duLieuVaMaTraVeDung`: Gửi đồng thời request hợp lệ lẫn request bị từ chối thanh toán vào cùng suất chiếu, kiểm tra mã trả về đúng (`201`/`402`/`409`) và dữ liệu cuối cùng khớp tuyệt đối.

### Nhật ký dùng AI

| # | Bạn hỏi AI điều gì | AI gợi ý gì | Bạn giữ / sửa / bỏ, vì sao |
|---|---|---|---|
| 1 | Cách chống bán vượt ghế khi nhiều luồng gọi `POST /api/bookings` cùng lúc trên H2 | Dùng `@Lock(LockModeType.PESSIMISTIC_WRITE)` trên `ShowtimeRepository.findByIdForUpdate` kết hợp `CHECK (available_seats >= 0)` trong `schema.sql` | **Giữ**, vì đơn giản, tránh được xung đột retry của optimistic lock khi nhiều luồng cùng đặt; đã kiểm chứng bằng test `datVeDongThoi_khongBanVuotSoGhe` chạy xanh với `.\gradlew.bat test`. |
| 2 | Cách đảm bảo hoàn tác dữ liệu khi `FakePaymentGateway` ném `PaymentFailedException` | Đặt toàn bộ luồng đặt vé trong `@Transactional` và thêm handler trả `402 PAYMENT_FAILED` trong `GlobalExceptionHandler` | **Giữ**, vì `PaymentFailedException` là `RuntimeException` nên Spring tự rollback khi lỗi; đã kiểm chứng bằng test `thanhToanBiTuChoi_hoanTacDuLieu` và `datVeDongThoiLanThanhToanLoi_duLieuVaMaTraVeDung`. |
| 3 | Cách viết API huỷ vé `POST /api/bookings/{id}/cancel` an toàn khi gọi trùng | Khóa dòng `Booking` và `Showtime` bằng `findByIdForUpdate`, kiểm tra trạng thái `CONFIRMED` trước khi đổi sang `CANCELLED` và cộng trả ghế | **Giữ**, vì ngăn được trường hợp huỷ cùng một vé hai lần làm cộng dư ghế; đã kiểm chứng bằng test `huyVeConfirmed_traLaiGheVaChanHuyLai`. |