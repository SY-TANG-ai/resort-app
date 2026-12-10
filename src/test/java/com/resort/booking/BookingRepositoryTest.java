package com.resort.booking;

import com.resort.admin.RoomRepository;
import com.resort.shared.Booking;
import com.resort.shared.BookingNight;
import com.resort.shared.BookingRepository;
import com.resort.shared.BookingStatus;
import com.resort.shared.Guest;
import com.resort.shared.GuestRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Date;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 测试阶段 2：Booking / BookingNight Repository 的组件测试（@JdbcTest）。
 * 覆盖 DS-DATA-04 / DS-DATA-06、NFR-04 与 FR-06 / FR-13。
 *
 * 为什么整个类取消测试事务（NOT_SUPPORTED）：
 *   阶段 2 第 5 条要求用两个线程真实抢同一房晚（NFR-04）。测试事务未提交的行对其他线程不可见，
 *   冲突根本不会发生；所以这里让每个语句自提交，并在 @BeforeEach 里显式清空 9 张表来保证互不干扰。
 *   需要「一整个事务一起成败」的断言用 inNewTransaction 包起来，等价于生产代码的 @Transactional 边界。
 *
 * 数据不依赖 seed（application-test.yml 只跑 schema 不灌 seed），每个用例自建最小数据。
 */
@JdbcTest
@ActiveProfiles("test")
@Import({BookingRepository.class, RoomRepository.class, GuestRepository.class, com.resort.shared.BookingNumberProtection.class})
@Sql(scripts = "classpath:db/schema.sql")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class BookingRepositoryTest {

    private static final LocalDate N1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate N2 = LocalDate.of(2026, 12, 2);
    private static final LocalDate N3 = LocalDate.of(2026, 12, 3);
    private static final LocalDateTime CREATED_AT = LocalDateTime.of(2026, 12, 1, 10, 0);

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private GuestRepository guestRepository;

    @Autowired
    private PlatformTransactionManager txManager;

    @Autowired
    private JdbcTemplate jdbc;

    /** 每个用例从空库开始，避免上一用例的残留数据影响房晚冲突。 */
    @BeforeEach
    void cleanDatabase() {
        for (String table : List.of("reminder", "refund", "payment", "booking_night", "booking",
                "member", "guest", "room_availability", "room")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    // ------------------------------------------------------------------ 用例

    @Test
    @DisplayName("FR-02 / DS-DATA-04：创建订单在同一事务里写 booking 与 booking_night，两表一致")
    void createBookingWritesBookingAndNightsTogether() {
        givenRoom(1, "Deluxe", 800);
        givenAvailability(1, N1, 800);
        givenAvailability(1, N2, 800);
        int guestId = givenGuest("ID-A");

        Booking booking = booking("R20261201001", guestId, N1, N3);

        inNewTransaction(() -> {
            bookingRepository.insertBooking(booking);
            bookingRepository.insertNights(List.of(new BookingNight(booking.getBookingId(), 1, N1), new BookingNight(booking.getBookingId(), 1, N2)));
            return null;
        });
        int bookingId = booking.getBookingId();

        assertTrue(bookingRepository.findByNumber("R20261201001").isPresent(), "booking 行必须写入");
        assertEquals(List.of(N1, N2), stayDatesOf(bookingId), "两晚房晚必须与入住区间一致");
        assertEquals(List.of(1), bookingRepository.findDistinctRoomIds(bookingId), "订单占用的房间可反查");
        assertTrue(jdbc.queryForObject("SELECT booking_number_encrypted FROM booking WHERE booking_id = ?",
                String.class, booking.getBookingId()).length() > "R20261201001".length());
        assertTrue(guestRepository.findByIdentityNumber("ID-A").isPresent(), "下单时同期写入的 guest 必须存在");
    }

    @Test
    @DisplayName("NFR-04 / DS-DATA-04：唯一房晚冲突时整单回滚，不留「有订单、缺房晚」的半成品")
    void duplicateNightRollsBackWholeBooking() {
        givenRoom(1, "Deluxe", 800);
        givenAvailability(1, N1, 800);
        givenAvailability(1, N2, 800);
        int guestA = givenGuest("ID-A");
        int guestB = givenGuest("ID-B");

        Booking first = booking("R-FIRST", guestA, N1, N3);
        inNewTransaction(() -> {
            bookingRepository.insertBooking(first);
            bookingRepository.insertNights(List.of(new BookingNight(first.getBookingId(), 1, N1), new BookingNight(first.getBookingId(), 1, N2)));
            return null;
        });
        int firstId = first.getBookingId();

        Booking second = booking("R-SECOND", guestB, N1, N3);
        assertThrows(DuplicateKeyException.class, () -> inNewTransaction(() -> {
            bookingRepository.insertBooking(second);
            bookingRepository.insertNights(List.of(new BookingNight(second.getBookingId(), 1, N1)));
            return null;
        }), "同一房晚第二次占用必须由唯一键拒绝");

        assertTrue(bookingRepository.findByNumber("R-SECOND").isEmpty(), "冲突订单必须整单回滚，booking 行不能留下");
        assertEquals(0, nightsOf(second.getBookingId()), "冲突订单不能留下任何房晚");
        assertEquals(2, nightsOf(firstId), "先到的订单不受影响");
    }

    @Test
    @DisplayName("FR-13 / DS-DATA-06：取消订单删除房晚并释放房间，同一房晚可再次被订")
    void cancellingReleasesNights() {
        givenRoom(1, "Deluxe", 800);
        givenAvailability(1, N1, 800);
        int guestId = givenGuest("ID-A");

        Booking booking = booking("R-CANCEL", guestId, N1, N2);
        inNewTransaction(() -> {
            bookingRepository.insertBooking(booking);
            bookingRepository.insertNights(List.of(new BookingNight(booking.getBookingId(), 1, N1)));
            return null;
        });
        int bookingId = booking.getBookingId();
        assertFalse(roomRepository.isRoomAvailableForNight(1, N1), "占用期间该房该晚不可订");

        inNewTransaction(() -> {
            bookingRepository.updateStatus(bookingId, BookingStatus.CANCELLED);
            bookingRepository.deleteNights(bookingId);
            return null;
        });

        assertEquals(0, nightsOf(bookingId), "取消必须释放房晚");
        assertEquals(BookingStatus.CANCELLED, bookingRepository.findByNumber("R-CANCEL").orElseThrow().getStatus());
        assertTrue(roomRepository.isRoomAvailableForNight(1, N1), "释放后该房该晚重新可订");

        Booking reopened = booking("R-REOPEN", guestId, N1, N2);
        inNewTransaction(() -> {
            bookingRepository.insertBooking(reopened);
            bookingRepository.insertNights(List.of(new BookingNight(reopened.getBookingId(), 1, N1)));
            return null;
        });
        assertEquals(1, countNightsFor(1, N1), "释放后的房晚可以被新订单占用");
    }

    @Test
    @DisplayName("FR-06 / DS-COMP-07：延住撞上已占用房晚时失败，check_out 保持原值且不新增房晚")
    void extendConflictKeepsCheckOutUnchanged() {
        givenRoom(1, "Deluxe", 800);
        givenAvailability(1, N1, 800);
        givenAvailability(1, N2, 800);
        int guestA = givenGuest("ID-A");
        int guestB = givenGuest("ID-B");

        Booking staying = booking("R-STAY", guestA, N1, N2);   // [12-01, 12-02)
        inNewTransaction(() -> {
            bookingRepository.insertBooking(staying);
            bookingRepository.insertNights(List.of(new BookingNight(staying.getBookingId(), 1, N1)));
            return null;
        });
        int stayingId = staying.getBookingId();

        // 另一单已占住 12-02，延住到 12-03 需要新增 12-02，必然冲突
        Booking blocker = booking("R-BLOCK", guestB, N2, N3);
        inNewTransaction(() -> {
            bookingRepository.insertBooking(blocker);
            bookingRepository.insertNights(List.of(new BookingNight(blocker.getBookingId(), 1, N2)));
            return null;
        });

        assertThrows(DuplicateKeyException.class, () -> inNewTransaction(() -> {
            bookingRepository.insertNights(List.of(new BookingNight(stayingId, 1, N2)));
            bookingRepository.updateCheckOut(stayingId, N3);
            return null;
        }), "延住期间房晚被占，必须失败");

        assertEquals(N2, bookingRepository.findByNumber("R-STAY").orElseThrow().getCheckOut(),
                "延住失败后 check_out 必须保持原值");
        assertEquals(List.of(N1), stayDatesOf(stayingId), "延住失败不能新增房晚");
    }

    @Test
    @DisplayName("NFR-04：两个线程同时抢同一房晚，唯一键只让一单成功，另一单整单回滚")
    void concurrentSameNightOnlyOneBookingWins() throws Exception {
        givenRoom(1, "Deluxe", 800);
        givenAvailability(1, N1, 800);
        int guestA = givenGuest("ID-A");
        int guestB = givenGuest("ID-B");

        // 两单用不同订单号，主键在各自事务里自增；冲突面只留在 booking_night(room_id, stay_date)，
        // 这样失败的成因只能是 NFR-04，而不会是订单号或主键重复。
        List<Booking> racers = List.of(
                booking("R-RACE-A", guestA, N1, N2),
                booking("R-RACE-B", guestB, N1, N2));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch startGate = new CountDownLatch(1);   // 同步起跑栅栏，不用 Thread.sleep 猜时序
        CountDownLatch done = new CountDownLatch(2);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger failures = new AtomicInteger();
        List<String> failureTypes = new ArrayList<>();

        for (Booking racer : racers) {
            pool.submit(() -> {
                try {
                    startGate.await();
                    inNewTransaction(() -> {
                        bookingRepository.insertBooking(racer);
                        bookingRepository.insertNights(List.of(new BookingNight(racer.getBookingId(), 1, N1)));
                        return null;
                    });
                    successes.incrementAndGet();
                } catch (Exception e) {
                    failures.incrementAndGet();
                    failureTypes.add(e.getClass().getSimpleName());
                } finally {
                    done.countDown();
                }
            });
        }

        startGate.countDown();
        assertTrue(done.await(15, TimeUnit.SECONDS), "并发用例超时");
        pool.shutdownNow();

        assertEquals(1, successes.get(), "同一房晚只允许一单成功，实际失败类型=" + failureTypes);
        assertEquals(1, failures.get(), "另一单必须失败并整单回滚，实际失败类型=" + failureTypes);
        assertEquals(1, countNightsFor(1, N1), "同一房晚只能有一行，绝不能超售");
        assertEquals(1, countBookings(), "失败的那单不能留下 booking 行（整单回滚）");
    }

    // ------------------------------------------------------------------ 工具

    /** 与生产 @Transactional 等价的独立事务：要么整体提交，要么整体回滚。 */
    private <T> T inNewTransaction(Supplier<T> body) {
        TransactionTemplate template = new TransactionTemplate(txManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template.execute(status -> body.get());
    }

    private Booking booking(String number, int guestId, LocalDate checkIn, LocalDate checkOut) {
        return new Booking(0, number, guestId, "Deluxe", checkIn, checkOut, 1, "WEB", "",
                800, BookingStatus.RESERVED, CREATED_AT);
    }

    private void givenRoom(int roomId, String roomType, int price) {
        jdbc.update("INSERT INTO room (room_id, room_number, room_type, capacity, standard_price) VALUES (?, ?, ?, ?, ?)",
                roomId, "R-" + roomId, roomType, 2, price);
    }

    private void givenAvailability(int roomId, LocalDate stayDate, int price) {
        jdbc.update("INSERT INTO room_availability (room_id, stay_date, status, price) VALUES (?, ?, 'AVAILABLE', ?)",
                roomId, Date.valueOf(stayDate), price);
    }

    private int givenGuest(String identityNumber) {
        return guestRepository.findOrCreate(
                new Guest(0, "测试客 " + identityNumber, identityNumber, "13900000000", identityNumber + "@example.com"));
    }

    private List<LocalDate> stayDatesOf(int bookingId) {
        return jdbc.query("SELECT stay_date FROM booking_night WHERE booking_id = ? ORDER BY stay_date",
                (rs, rowNum) -> rs.getDate("stay_date").toLocalDate(), bookingId);
    }

    private int nightsOf(int bookingId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM booking_night WHERE booking_id = ?", Integer.class, bookingId);
        return count == null ? 0 : count;
    }

    private int countNightsFor(int roomId, LocalDate stayDate) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM booking_night WHERE room_id = ? AND stay_date = ?",
                Integer.class, roomId, Date.valueOf(stayDate));
        return count == null ? 0 : count;
    }

    private int countBookings() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM booking", Integer.class);
        return count == null ? 0 : count;
    }
}
