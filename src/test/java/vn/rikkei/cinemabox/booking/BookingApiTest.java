package vn.rikkei.cinemabox.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Test cho API đặt vé. Không đánh dấu @Transactional: các test đồng thời cần dữ liệu
 * được commit thật để nhiều luồng cùng nhìn thấy. Dữ liệu tạo trong test được dọn ở @AfterEach.
 */
@SpringBootTest
@AutoConfigureMockMvc
class BookingApiTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private final List<Long> showtimeIds = new ArrayList<>();

    @AfterEach
    void donDep() {
        for (Long id : showtimeIds) {
            jdbc.update("DELETE FROM bookings WHERE showtime_id = ?", id);
            jdbc.update("DELETE FROM showtimes WHERE id = ?", id);
        }
        showtimeIds.clear();
    }

    // ---------- 4.3.1 API đặt vé ----------

    @Test
    void datVeThanhCongTruGheVaCoPaymentRef() throws Exception {
        long showtimeId = taoSuatChieu(10, 100000L);

        mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content(body(2L, showtimeId, 2)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.customerId").value(2))
                .andExpect(jsonPath("$.showtimeId").value(showtimeId))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.totalAmount").value(200000))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.paymentRef").isNotEmpty())
                .andExpect(jsonPath("$.createdAt").exists());

        assertThat(gheConLai(showtimeId)).isEqualTo(8);
        assertThat(soVeConfirmed(showtimeId)).isEqualTo(1);
        assertThat(veKhongCoPaymentRef(showtimeId)).isZero();
    }

    @Test
    void khachGoldDuocGiam10PhanTramLamTronXuong() throws Exception {
        long showtimeId = taoSuatChieu(10, 75000L);

        // Khách 1 là GOLD: 75.000 × 3 × 90% = 202.500
        mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content(body(1L, showtimeId, 3)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(202500));

        // Làm tròn xuống: 75.000 × 1 × 90% = 67.500
        mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content(body(1L, showtimeId, 1)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(67500));
    }

    @Test
    void thieuTruongHoacQuantitySaiTra400() throws Exception {
        long showtimeId = taoSuatChieu(10, 100000L);

        mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":2,\"showtimeId\":" + showtimeId + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[?(@.field=='quantity')]").exists());

        mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content(body(2L, showtimeId, 0)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content(body(2L, showtimeId, 11)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));

        assertThat(gheConLai(showtimeId)).isEqualTo(10);
    }

    @Test
    void khachHoacSuatChieuKhongTonTaiTra404() throws Exception {
        long showtimeId = taoSuatChieu(10, 100000L);

        mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content(body(999999L, showtimeId, 1)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));

        mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content(body(2L, 999999L, 1)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void khongDuGheTra409VaKhongDoiDuLieu() throws Exception {
        long showtimeId = taoSuatChieu(3, 100000L);

        mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content(body(2L, showtimeId, 4)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("NOT_ENOUGH_SEATS"));

        assertThat(gheConLai(showtimeId)).isEqualTo(3);
        assertThat(soVeConfirmed(showtimeId)).isZero();
    }

    /** Yêu cầu tối thiểu: thanh toán bị từ chối thì dữ liệu được hoàn tác. */
    @Test
    void thanhToanBiTuChoiThiHoanTacDuLieu() throws Exception {
        long showtimeId = taoSuatChieu(10, 120000L);
        int gheTruoc = gheConLai(showtimeId);
        int veTruoc = soVeConfirmed(showtimeId);

        // 120.000 × 9 = 1.080.000 > hạn mức 1.000.000 -> cổng từ chối
        mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content(body(2L, showtimeId, 9)))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.status").value(402))
                .andExpect(jsonPath("$.error").value("PAYMENT_FAILED"));

        assertThat(gheConLai(showtimeId)).isEqualTo(gheTruoc);
        assertThat(soVeConfirmed(showtimeId)).isEqualTo(veTruoc);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM bookings WHERE showtime_id = ?", Integer.class, showtimeId)).isEqualTo(0);
    }

    // ---------- 4.3.4 a) huỷ vé ----------

    @Test
    void huyVeConfirmedTraLaiGhe() throws Exception {
        long showtimeId = taoSuatChieu(10, 100000L);

        MvcResult created = mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content(body(2L, showtimeId, 3)))
                .andExpect(status().isCreated())
                .andReturn();
        long bookingId = docId(created);

        assertThat(gheConLai(showtimeId)).isEqualTo(7);

        mvc.perform(post("/api/bookings/" + bookingId + "/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(bookingId))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.paymentRef").isNotEmpty());

        assertThat(gheConLai(showtimeId)).isEqualTo(10);
    }

    @Test
    void huyVeKhongPhaiConfirmedTra409() throws Exception {
        long showtimeId = taoSuatChieu(10, 100000L);
        MvcResult created = mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content(body(2L, showtimeId, 1)))
                .andExpect(status().isCreated())
                .andReturn();
        long bookingId = docId(created);

        mvc.perform(post("/api/bookings/" + bookingId + "/cancel")).andExpect(status().isOk());

        // Huỷ lần hai: vé đã CANCELLED -> 409 INVALID_STATE, ghế không bị trả thêm
        mvc.perform(post("/api/bookings/" + bookingId + "/cancel"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("INVALID_STATE"));

        assertThat(gheConLai(showtimeId)).isEqualTo(10);
    }

    @Test
    void huyVeKhongTonTaiTra404() throws Exception {
        mvc.perform(post("/api/bookings/999999/cancel"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    // ---------- 4.3.2 / 4.3.4 c,d) đồng thời ----------

    @Test
    void datVeDongThoiKhongVuotGhe() throws Exception {
        int soGhe = 5;
        int soLuongRequest = 20;
        long showtimeId = taoSuatChieu(soGhe, 100000L);

        List<Integer> statusCodes = chayDongThoi(soLuongRequest, i -> body(2L, showtimeId, 1));

        assertThat(statusCodes.stream().filter(c -> c == 201).count()).isEqualTo(soGhe);
        assertThat(statusCodes.stream().filter(c -> c == 409).count()).isEqualTo(soLuongRequest - soGhe);

        assertThat(gheConLai(showtimeId)).isZero();
        assertThat(soVeConfirmed(showtimeId)).isEqualTo(soGhe);
        assertThat(veKhongCoPaymentRef(showtimeId)).isZero();
        assertThat(gheConLai(showtimeId)).isGreaterThanOrEqualTo(0);
    }

    @Test
    void datVeDongThoiLanThanhToanThatBaiVanDungDuLieu() throws Exception {
        int soGhe = 6;
        int soRequest = 18;
        long showtimeId = taoSuatChieu(soGhe, 120000L);

        // Chẵn: đặt 1 vé (120.000, thành công). Lẻ: đặt 9 vé (1.080.000, cổng từ chối).
        List<Integer> statusCodes = chayDongThoi(soRequest, i -> body(2L, showtimeId, i % 2 == 0 ? 1 : 9));

        long thanhCong = statusCodes.stream().filter(c -> c == 201).count();
        long thatBai = statusCodes.stream().filter(c -> c == 402).count();
        long hetGhe = statusCodes.stream().filter(c -> c == 409).count();

        assertThat(thanhCong + thatBai + hetGhe).isEqualTo(soRequest);
        assertThat(veKhongCoPaymentRef(showtimeId)).isZero();

        // Bất biến: ghế ban đầu = ghế còn lại + tổng vé CONFIRMED
        Integer gheDaBan = jdbc.queryForObject(
                "SELECT COALESCE(SUM(quantity),0) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED'",
                Integer.class, showtimeId);
        assertThat(gheConLai(showtimeId)).isGreaterThanOrEqualTo(0);
        assertThat(gheConLai(showtimeId) + gheDaBan).isEqualTo(soGhe);
        assertThat(soVeConfirmed(showtimeId)).isEqualTo(thanhCong);
    }

    // ---------- tiện ích ----------

    private long taoSuatChieu(int availableSeats, long price) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO showtimes (movie_id, room_id, start_time, price, available_seats) "
                            + "VALUES (1, 1, ?, ?, ?)",
                    new String[]{"id"});
            ps.setTimestamp(1, Timestamp.valueOf("2027-01-01 10:00:00"));
            ps.setLong(2, price);
            ps.setInt(3, availableSeats);
            return ps;
        }, keyHolder);
        long id = keyHolder.getKey().longValue();
        showtimeIds.add(id);
        return id;
    }

    private String body(Long customerId, Long showtimeId, int quantity) {
        return "{\"customerId\":" + customerId
                + ",\"showtimeId\":" + showtimeId
                + ",\"quantity\":" + quantity + "}";
    }

    private int gheConLai(long showtimeId) {
        return jdbc.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = ?", Integer.class, showtimeId);
    }

    private int soVeConfirmed(long showtimeId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED'",
                Integer.class, showtimeId);
    }

    private int veKhongCoPaymentRef(long showtimeId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED' "
                        + "AND (payment_ref IS NULL OR payment_ref = '')",
                Integer.class, showtimeId);
    }

    private long docId(MvcResult result) throws Exception {
        String json = result.getResponse().getContentAsString();
        int idx = json.indexOf("\"id\":") + 5;
        int end = idx;
        while (end < json.length() && Character.isDigit(json.charAt(end))) {
            end++;
        }
        return Long.parseLong(json.substring(idx, end));
    }

    /** Chạy song song n request bằng bộ thread riêng; trả về mã HTTP của từng request. */
    private List<Integer> chayDongThoi(int soRequest, java.util.function.IntFunction<String> bodyFactory)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(soRequest, 16));
        CountDownLatch xuatPhat = new CountDownLatch(1);
        try {
            List<Callable<Integer>> viec = new ArrayList<>();
            for (int i = 0; i < soRequest; i++) {
                String payload = bodyFactory.apply(i);
                viec.add(() -> {
                    xuatPhat.await();
                    return mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                                    .content(payload))
                            .andReturn().getResponse().getStatus();
                });
            }
            List<Future<Integer>> futures = new ArrayList<>();
            for (Callable<Integer> c : viec) {
                futures.add(pool.submit(c));
            }
            xuatPhat.countDown();
            List<Integer> statusCodes = new ArrayList<>();
            for (Future<Integer> f : futures) {
                statusCodes.add(f.get(60, TimeUnit.SECONDS));
            }
            return statusCodes;
        } finally {
            pool.shutdownNow();
        }
    }
}
