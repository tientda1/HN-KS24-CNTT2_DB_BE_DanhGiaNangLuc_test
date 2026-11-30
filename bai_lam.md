# Bài làm CinemaBox – Database + Backend

Họ tên:
Mã sinh viên:
Lớp:

## Pha 1 (không dùng AI)

Tự đánh dấu phần đã xong trước mốc 1 (chỉ để GV tham khảo, không thay cho kết quả chấm):

- [x] I1  - [x] I2  - [x] I3  - [x] Endpoint GET /api/showtimes/{id}
- [x] F1  - [x] F2  - [x] F3  - [x] API khách hàng (tạo, xem, danh sách, validate, lỗi)

Ghi chú (nếu có):

## Pha 2 (được dùng AI)

### Cách bạn chống bán vượt số ghế khi nhiều người đặt cùng lúc

Tôi chọn **khoá bi quan ở tầng dòng** (`SELECT ... FOR UPDATE`) trên suất chiếu: `BookingService.create`
mở transaction, gọi `ShowtimeRepository.findByIdForUpdate(id)` với `@Lock(PESSIMISTIC_WRITE)` trước khi
đọc `available_seats`. Khoá được giữ tới khi transaction commit nên mọi request cùng một suất chiếu buộc
phải xếp hàng: không request nào chen được vào giữa bước "kiểm tra đủ ghế" và bước "trừ ghế", do đó không
thể cùng lúc thấy ghế còn trống rồi cùng trừ. Tôi chọn khoá bi quan thay vì `@Version` (optimistic) vì
bước thanh toán mất ~80 ms trong cùng transaction — optimistic sẽ khiến nhiều request đua nhau thất bại
và phải retry, còn khoá bi quan cho kết quả đúng mà code đơn giản, dễ giải thích.

Kiểm chứng: test `datVeDongThoiKhongVuotGhe` bắn 20 request song song vào suất có 5 ghế, khẳng định đúng
5 request trả 201 và 15 request trả 409, `available_seats = 0`, không vé CONFIRMED nào thiếu `payment_ref`.
Tôi đã thử **bỏ khoá** rồi chạy lại chính test đó: cả 20 request đều 201 (bán vượt ghế) — chứng tỏ chính
`FOR UPDATE` là thứ giữ dữ liệu đúng, không phải may mắn. Ngoài ra `schema.sql` có thêm
`CHECK (available_seats >= 0)` làm chốt chặn cuối ở tầng CSDL (đã kiểm chứng: UPDATE xuống -1 bị chặn).

### Cách bạn hoàn tác khi thanh toán lỗi

Toàn bộ việc đặt vé nằm trong một `@Transactional`. Sau khi khoá suất chiếu và kiểm tra đủ ghế, tôi trừ
`available_seats` **trước** rồi mới gọi `PaymentGateway.charge(...)`. Nếu cổng từ chối, nó ném
`PaymentFailedException`; exception này thoát khỏi method service nên Spring rollback transaction, và mọi
thay đổi trong transaction (phần trừ ghế, vé nếu đã chèn) bị huỷ — dữ liệu trở về đúng như trước, không
cần code bù trừ thủ công. `GlobalExceptionHandler` bắt `PaymentFailedException` và trả 402 `PAYMENT_FAILED`
đúng định dạng `ApiError`. Kiểm chứng bằng `thanhToanBiTuChoiThiHoanTacDuLieu`: đặt 9 vé × 120.000 =
1.080.000 > hạn mức 1.000.000, nhận 402 và `available_seats` cùng số vé CONFIRMED giữ nguyên.

### Test bạn đã viết (tên lớp, tên test, mỗi test kiểm tra điều gì)

Lớp `vn.rikkei.cinemabox.booking.BookingApiTest` (11 test):

| Test | Kiểm tra |
|---|---|
| `datVeThanhCongTruGheVaCoPaymentRef` | 201, totalAmount = giá × số vé, trừ đúng số ghế, vé có `payment_ref` |
| `khachGoldDuocGiam10PhanTramLamTronXuong` | Khách GOLD giảm 10%, làm tròn xuống (202.500 và 67.500) |
| `thieuTruongHoacQuantitySaiTra400` | Thiếu `quantity`, quantity 0 và 11 → 400 VALIDATION_FAILED, ghế không đổi |
| `khachHoacSuatChieuKhongTonTaiTra404` | customerId / showtimeId không tồn tại → 404 NOT_FOUND |
| `khongDuGheTra409VaKhongDoiDuLieu` | Đặt 4 vé khi còn 3 ghế → 409 NOT_ENOUGH_SEATS, dữ liệu không đổi |
| `thanhToanBiTuChoiThiHoanTacDuLieu` | **Thanh toán bị từ chối → 402, ghế và vé CONFIRMED hoàn nguyên** |
| `huyVeConfirmedTraLaiGhe` | Huỷ vé CONFIRMED → 200, status CANCELLED, ghế được trả lại |
| `huyVeKhongPhaiConfirmedTra409` | Huỷ vé đã CANCELLED → 409 INVALID_STATE, không trả ghế hai lần |
| `huyVeKhongTonTaiTra404` | Huỷ vé không tồn tại → 404 NOT_FOUND |
| `datVeDongThoiKhongVuotGhe` | 20 request song song / 5 ghế: đúng 5 vé, không âm ghế, không vé thiếu payment_ref |
| `datVeDongThoiLanThanhToanThatBaiVanDungDuLieu` | Song song lẫn request bị từ chối: bất biến ghế ban đầu = ghế còn lại + tổng vé CONFIRMED |

### Nhật ký dùng AI

| # | Bạn hỏi AI điều gì | AI gợi ý gì | Bạn giữ / sửa / bỏ, vì sao |
|---|---|---|---|
| 1 | Cách chống bán vượt ghế khi nhiều người đặt cùng lúc | Gợi ý khoá bi quan `SELECT ... FOR UPDATE` trên dòng suất chiếu, hoặc optimistic `@Version` | **Giữ khoá bi quan**; **bỏ optimistic** vì thanh toán 80 ms trong transaction sẽ làm nhiều request fail phải retry. Kiểm chứng: bỏ khoá thì test đồng thời bán 20/5 ghế, có khoá thì đúng 5. |
| 2 | Nên trừ ghế trước hay sau khi gọi PaymentGateway | Gợi ý trừ ghế trước rồi gọi cổng, dựa vào rollback để hoàn tác | **Giữ**; viết test `thanhToanBiTuChoiThiHoanTacDuLieu` để chứng minh rollback thật sự trả ghế, không tin suông. |
| 3 | Cách trả 402 đúng định dạng lỗi chung | Gợi ý thêm handler cho `PaymentFailedException` dùng `HttpStatus.PAYMENT_REQUIRED` | **Giữ**, nhưng sửa message/error code theo đúng bảng mã của đề (`PAYMENT_FAILED`), không dùng tên mặc định của Spring. |
| 4 | Cách test đa luồng với MockMvc | Gợi ý dùng `ExecutorService` + `CountDownLatch`, bỏ `@Transactional` trên lớp test để dữ liệu commit thật | **Giữ**; bổ sung `@AfterEach` tự dọn showtime đã tạo để không ảnh hưởng test khác và dữ liệu mẫu. |
