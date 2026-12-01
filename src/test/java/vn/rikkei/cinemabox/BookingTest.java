package vn.rikkei.cinemabox;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.rikkei.cinemabox.booking.Booking;
import vn.rikkei.cinemabox.booking.BookingRepository;
import vn.rikkei.cinemabox.movie.Movie;
import vn.rikkei.cinemabox.movie.MovieRepository;
import vn.rikkei.cinemabox.showtime.Room;
import vn.rikkei.cinemabox.showtime.RoomRepository;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

@SpringBootTest
@AutoConfigureMockMvc
class BookingTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ShowtimeRepository showtimeRepository;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private RoomRepository roomRepository;

    private Showtime taoSuatChieuThu(long price, int availableSeats) {
        Movie movie = movieRepository.findById(1L).orElseThrow();
        Room room = roomRepository.findById(1L).orElseThrow();
        Showtime s = new Showtime();
        s.setMovie(movie);
        s.setRoom(room);
        s.setStartTime(LocalDateTime.of(2026, 12, 20, 19, 0));
        s.setPrice(price);
        s.setAvailableSeats(availableSeats);
        return showtimeRepository.save(s);
    }

    @Test
    void datVeHopLe_khachGoldGiam5PhanTramVaTruGhe() throws Exception {
        Showtime showtime = taoSuatChieuThu(100_000L, 10);

        String body = """
                { "customerId": 1, "showtimeId": %d, "quantity": 2 }
                """.formatted(showtime.getId());

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.customerId").value(1))
                .andExpect(jsonPath("$.showtimeId").value(showtime.getId()))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.totalAmount").value(190000))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.paymentRef").isNotEmpty());

        Showtime updated = showtimeRepository.findById(showtime.getId()).orElseThrow();
        assertEquals(8, updated.getAvailableSeats());
    }

    @Test
    void thanhToanBiTuChoi_hoanTacDuLieu() throws Exception {
        Showtime showtime = taoSuatChieuThu(250_000L, 10);

        // Khách 2 (STANDARD), 5 vé * 250.000 = 1.250.000 > hạn mức 1.000.000
        String body = """
                { "customerId": 2, "showtimeId": %d, "quantity": 5 }
                """.formatted(showtime.getId());

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.status").value(402))
                .andExpect(jsonPath("$.error").value("PAYMENT_FAILED"));

        Showtime after = showtimeRepository.findById(showtime.getId()).orElseThrow();
        assertEquals(10, after.getAvailableSeats());

        long confirmedCount = bookingRepository.findAll().stream()
                .filter(b -> b.getShowtime().getId().equals(showtime.getId()) && "CONFIRMED".equals(b.getStatus()))
                .count();
        assertEquals(0, confirmedCount);
    }

    @Test
    void huyVeConfirmed_traLaiGheVaChanHuyLai() throws Exception {
        Showtime showtime = taoSuatChieuThu(100_000L, 10);

        String body = """
                { "customerId": 2, "showtimeId": %d, "quantity": 3 }
                """.formatted(showtime.getId());

        MvcResult createRes = mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode json = objectMapper.readTree(createRes.getResponse().getContentAsString());
        long bookingId = json.get("id").asLong();

        assertEquals(7, showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats());

        // Huỷ vé lần 1 -> 200 CANCELLED và trả lại 3 ghế
        mvc.perform(post("/api/bookings/" + bookingId + "/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(bookingId))
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertEquals(10, showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats());

        // Huỷ lại lần 2 -> 409 INVALID_STATE
        mvc.perform(post("/api/bookings/" + bookingId + "/cancel"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("INVALID_STATE"));

        // Vé không tồn tại -> 404 NOT_FOUND
        mvc.perform(post("/api/bookings/999999/cancel"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void datVeDongThoi_khongBanVuotSoGhe() throws Exception {
        int initialSeats = 5;
        int totalRequests = 10;
        Showtime showtime = taoSuatChieuThu(100_000L, initialSeats);

        ExecutorService pool = Executors.newFixedThreadPool(totalRequests);
        CountDownLatch ready = new CountDownLatch(totalRequests);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();

        String body = """
                { "customerId": 2, "showtimeId": %d, "quantity": 1 }
                """.formatted(showtime.getId());

        for (int i = 0; i < totalRequests; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                MvcResult res = mvc.perform(post("/api/bookings")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andReturn();
                return res.getResponse().getStatus();
            }));
        }

        ready.await();
        start.countDown();

        int okCount = 0;
        int conflictCount = 0;
        for (Future<Integer> f : futures) {
            int status = f.get();
            if (status == 201) {
                okCount++;
            } else if (status == 409) {
                conflictCount++;
            } else {
                fail("Mã trạng thái không mong đợi: " + status);
            }
        }
        pool.shutdown();

        assertEquals(initialSeats, okCount);
        assertEquals(totalRequests - initialSeats, conflictCount);

        Showtime after = showtimeRepository.findById(showtime.getId()).orElseThrow();
        assertEquals(0, after.getAvailableSeats());

        List<Booking> confirmed = bookingRepository.findAll().stream()
                .filter(b -> b.getShowtime().getId().equals(showtime.getId()) && "CONFIRMED".equals(b.getStatus()))
                .toList();
        int totalBooked = confirmed.stream().mapToInt(Booking::getQuantity).sum();
        assertEquals(initialSeats, totalBooked + after.getAvailableSeats());
        assertTrue(confirmed.stream().allMatch(b -> b.getPaymentRef() != null && !b.getPaymentRef().isBlank()));
    }

    @Test
    void datVeDongThoiLanThanhToanLoi_duLieuVaMaTraVeDung() throws Exception {
        int initialSeats = 4;
        Showtime showtime = taoSuatChieuThu(300_000L, initialSeats);

        int validRequests = 6; // mỗi request 1 vé = 300.000 (hợp lệ)
        int failPaymentRequests = 3; // mỗi request 4 vé = 1.200.000 (vượt hạn mức -> 402 hoặc 409 nếu không đủ ghế)
        int totalRequests = validRequests + failPaymentRequests;

        ExecutorService pool = Executors.newFixedThreadPool(totalRequests);
        CountDownLatch ready = new CountDownLatch(totalRequests);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();

        String validBody = """
                { "customerId": 2, "showtimeId": %d, "quantity": 1 }
                """.formatted(showtime.getId());
        String failBody = """
                { "customerId": 2, "showtimeId": %d, "quantity": 4 }
                """.formatted(showtime.getId());

        for (int i = 0; i < totalRequests; i++) {
            String reqBody = (i < failPaymentRequests) ? failBody : validBody;
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                MvcResult res = mvc.perform(post("/api/bookings")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(reqBody))
                        .andReturn();
                return res.getResponse().getStatus();
            }));
        }

        ready.await();
        start.countDown();

        int okCount = 0;
        for (Future<Integer> f : futures) {
            int status = f.get();
            if (status == 201) {
                okCount++;
            } else {
                assertTrue(status == 402 || status == 409, "Mã trạng thái không mong đợi: " + status);
            }
        }
        pool.shutdown();

        assertEquals(initialSeats, okCount);

        Showtime after = showtimeRepository.findById(showtime.getId()).orElseThrow();
        assertEquals(0, after.getAvailableSeats());

        List<Booking> confirmed = bookingRepository.findAll().stream()
                .filter(b -> b.getShowtime().getId().equals(showtime.getId()) && "CONFIRMED".equals(b.getStatus()))
                .toList();
        int totalBooked = confirmed.stream().mapToInt(Booking::getQuantity).sum();
        assertEquals(initialSeats, totalBooked + after.getAvailableSeats());
        assertTrue(confirmed.stream().allMatch(b -> b.getPaymentRef() != null && !b.getPaymentRef().isBlank()));
    }
}
