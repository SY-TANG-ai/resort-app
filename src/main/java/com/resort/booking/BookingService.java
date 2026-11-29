package com.resort.booking;

import com.resort.adapter.PaymentGateway;
import com.resort.adapter.PmsInterface;
import com.resort.admin.RoomRepository;
import com.resort.booking.BookingDtos.ConfirmPaymentRequest;
import com.resort.booking.BookingDtos.CreateBookingRequest;
import com.resort.shared.AmountDue;
import com.resort.shared.ApiException;
import com.resort.shared.Booking;
import com.resort.shared.BookingNight;
import com.resort.shared.BookingRepository;
import com.resort.shared.BookingStatus;
import com.resort.shared.ErrorCode;
import com.resort.shared.Guest;
import com.resort.shared.GuestRepository;
import com.resort.shared.Member;
import com.resort.shared.MemberRepository;
import com.resort.shared.PaymentCheck;
import com.resort.shared.PaymentRepository;
import com.resort.shared.PaymentRepository.PaymentRecord;
import com.resort.shared.PriceCalculator;
import jakarta.annotation.PostConstruct;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Customer 域的订单全流程（开发阶段 B）。实现口径全部来自 api-contract.md：
 *  - 下单事务与房间分配 §1.5 第 2/7 条、订单号第 8 条；
 *  - 防超售 §1.5 第 4 条 + §6.2：唯一键冲突由 DB 裁决，整单回滚转 ROOM_UNAVAILABLE；
 *  - 查单 / 取消要订单号 + 证件号同时对（C-10 / C-11）；
 *  - 付款唯一写入点 §1.5 第 3 条 / §6.2：只有 confirmPayment 通过 PaymentCheck.verify 后才 mark processed。
 */
@Service
public class BookingService {

    /** 计价唯一入口在 shared（成员 1），本类不自己乘 0.9（契约 §1.5 第 2 条）。 */
    private final PriceCalculator priceCalculator = new PriceCalculator();

    private final BookingRepository bookingRepository;
    private final GuestRepository guestRepository;
    private final MemberRepository memberRepository;
    private final RoomRepository roomRepository;
    private final PaymentRepository paymentRepository;
    private final PaymentGateway paymentGateway;
    private final PmsInterface pmsInterface;

    public BookingService(BookingRepository bookingRepository,
                          GuestRepository guestRepository,
                          MemberRepository memberRepository,
                          RoomRepository roomRepository,
                          PaymentRepository paymentRepository,
                          PaymentGateway paymentGateway,
                          PmsInterface pmsInterface) {
        this.bookingRepository = bookingRepository;
        this.guestRepository = guestRepository;
        this.memberRepository = memberRepository;
        this.roomRepository = roomRepository;
        this.paymentRepository = paymentRepository;
        this.paymentGateway = paymentGateway;
        this.pmsInterface = pmsInterface;
    }

    /** Q6 的 Payment 按 bookingID 查应付金额；金额只存 booking.total（契约 §1.5 第 3 条）。 */
    @PostConstruct
    void registerAmountLookup() {
        bindAmountLookup();
    }

    /**
     * AmountDue 是全局静态登记表，多个 Spring 上下文（dev / test profile 各一个 DataSource）共存时
     * 会被后启动的上下文覆盖。付款前重新绑定成本上下文的 Repository，保证查的是自己的库。
     */
    private void bindAmountLookup() {
        AmountDue.useLookup(bookingId -> bookingRepository.findById(bookingId)
                .map(booking -> (double) booking.getTotal())
                .orElse(null));
    }

    // ------------------------------------------------------------------ C-09 下单

    /** C-09：一个事务写 guest → 分配房间 → 写 booking → 插全部 booking_night；唯一冲突整单回滚。 */
    @Transactional
    public Object createBooking(CreateBookingRequest request, Integer optionalMemberId) {
        LocalDate checkIn = request.checkIn();
        LocalDate checkOut = request.checkOut();
        if (checkIn == null || checkOut == null || !checkOut.isAfter(checkIn)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "退房日期必须晚于入住日期");
        }
        if (request.roomCount() < 1) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "房间数至少为 1");
        }

        Guest guest = new Guest(0, request.name(), request.identityNumber(), request.phone(), request.email());
        int guestId = guestRepository.findOrCreate(guest);

        boolean activeMember = isActiveMember(optionalMemberId);

        // 逐晚价格（契约 §1.5 第 2 条：逐晚相加，不是单价 × 晚数）
        List<Integer> nightlyPrices = roomRepository.findNightlyPrices(request.roomType(), checkIn, checkOut);
        List<Integer> roomIds = roomRepository.findAvailableRoomIds(request.roomType(), checkIn, checkOut);
        if (nightlyPrices.isEmpty() || roomIds.size() < request.roomCount()) {
            throw new ApiException(ErrorCode.ROOM_UNAVAILABLE,
                    "该房型在所选日期没有足够的可订房间，请换日期或房型");
        }
        int total = priceCalculator.orderTotal(nightlyPrices, request.roomCount(), activeMember);

        // 按 room_id 从小到大取 room_count 间（契约 §1.5 第 7 条）
        List<Integer> assignedRoomIds = roomIds.subList(0, request.roomCount());

        LocalDateTime now = LocalDateTime.now();
        int bookingId = bookingRepository.nextId();
        String bookingNumber = generateBookingNumber(now.toLocalDate());
        Booking booking = new Booking(bookingId, bookingNumber, guestId, request.roomType(), checkIn, checkOut,
                request.roomCount(), "WEB", request.specialRequests(), total, BookingStatus.RESERVED, now);
        bookingRepository.insertBooking(booking);

        List<BookingNight> nights = new ArrayList<>();
        for (int roomId : assignedRoomIds) {
            for (LocalDate night : nightsOf(checkIn, checkOut)) {
                nights.add(new BookingNight(bookingId, roomId, night));
            }
        }
        try {
            bookingRepository.insertNights(nights);
        } catch (DuplicateKeyException e) {
            // NFR-04：并发下唯一键决定胜者；本事务整体回滚，不留「有订单、缺房晚」的半成品
            throw new ApiException(ErrorCode.ROOM_UNAVAILABLE, "所选日期的房间刚刚被订走，请重新选择");
        }

        // NFR-06：下单后同步 PMS（best-effort，失败不影响下单结果）
        try {
            pmsInterface.record("BOOKING", Map.of("bookingNo", bookingNumber, "action", "CREATED"));
        } catch (RuntimeException ignored) {
            // PMS 是可选外部系统，Stub 阶段也不会抛；这里只保证它不会拖垮下单主流程
        }

        return row("bookingNo", bookingNumber, "status", BookingStatus.RESERVED.name(), "total", total);
    }

    // ------------------------------------------------------------------ C-10 查单

    /** C-10：订单号与证件号必须同时对上，否则一律 BOOKING_NOT_FOUND（不提示哪一项错）。 */
    public Object getBooking(String bookingNumber, String identityNumber) {
        Booking booking = bookingRepository.findByNumberAndIdentity(bookingNumber, identityNumber)
                .orElseThrow(() -> new ApiException(ErrorCode.BOOKING_NOT_FOUND));
        return row("bookingNo", booking.getBookingNumber(),
                "roomType", booking.getRoomType(),
                "status", booking.getStatus().name(),
                "total", booking.getTotal(),
                "checkIn", booking.getCheckIn().toString(),
                "checkOut", booking.getCheckOut().toString());
    }

    // ------------------------------------------------------------------ C-11 取消

    /** C-11：只有 RESERVED 可取消；状态更新与删除 nights 同事务。 */
    @Transactional
    public Object cancelBooking(String bookingNumber, String identityNumber) {
        Booking booking = bookingRepository.findByNumberAndIdentity(bookingNumber, identityNumber)
                .orElseThrow(() -> new ApiException(ErrorCode.BOOKING_NOT_FOUND));
        if (booking.getStatus() != BookingStatus.RESERVED) {
            throw new ApiException(ErrorCode.BOOKING_NOT_CANCELLABLE,
                    "当前状态 " + booking.getStatus() + " 不允许取消");
        }
        bookingRepository.updateStatus(booking.getBookingId(), BookingStatus.CANCELLED);
        bookingRepository.deleteNights(booking.getBookingId());
        return row("bookingNo", bookingNumber, "status", BookingStatus.CANCELLED.name());
    }

    // ------------------------------------------------------------------ C-12 列表

    /** C-12：返回 FR-17 的全量字段（订单号、客人、状态、总额）。 */
    public Object listBookings(Map<String, Object> filter) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Booking booking : bookingRepository.list()) {
            String guestName = guestRepository.findById(booking.getGuestId()).map(Guest::getName).orElse("");
            rows.add(row("bookingNo", booking.getBookingNumber(),
                    "guest", guestName,
                    "status", booking.getStatus().name(),
                    "total", booking.getTotal()));
        }
        return rows;
    }

    // ------------------------------------------------------------------ C-13 改状态

    /** C-13：调用 Booking 状态机；路径里的订单号必须被真正使用（防 v2 空壳丢 path 的问题）。 */
    @Transactional
    public Object updateStatus(String bookingNumber, String status) {
        Booking booking = bookingRepository.findByNumber(bookingNumber)
                .orElseThrow(() -> new ApiException(ErrorCode.BOOKING_NOT_FOUND));
        BookingStatus target = parseStatus(status);
        try {
            booking.transitionTo(target);   // 只允许 DS Fig 3 的迁移，非法抛 IllegalArgumentException → 400
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, e.getMessage());
        }
        bookingRepository.updateStatus(booking.getBookingId(), target);
        if (target == BookingStatus.CANCELLED) {
            bookingRepository.deleteNights(booking.getBookingId());
        }
        return row("bookingNo", bookingNumber, "status", target.name());
    }

    // ------------------------------------------------------------------ 延住（FR-06）

    /** FR-06：为同一批房间申请 [原 checkOut, newCheckOut) 的新房晚；任一冲突整次延住失败且不改 checkout。 */
    @Transactional
    public Object extendStay(String bookingNumber, LocalDate newCheckOut) {
        Booking booking = bookingRepository.findByNumber(bookingNumber)
                .orElseThrow(() -> new ApiException(ErrorCode.BOOKING_NOT_FOUND));
        List<LocalDate> extraNights;
        try {
            extraNights = booking.extensionNights(newCheckOut);
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, e.getMessage());
        }

        List<Integer> roomIds = bookingRepository.findDistinctRoomIds(booking.getBookingId());
        if (roomIds.isEmpty()) {
            throw new ApiException(ErrorCode.BOOKING_NOT_FOUND, "订单没有已分配房间，无法延住");
        }

        List<BookingNight> nights = new ArrayList<>();
        for (int roomId : roomIds) {
            for (LocalDate night : extraNights) {
                if (!roomRepository.isRoomAvailableForNight(roomId, night)) {
                    throw new ApiException(ErrorCode.ROOM_UNAVAILABLE,
                            "延住期间的房间已被占用，延住未生效，退房日期保持 " + booking.getCheckOut());
                }
                nights.add(new BookingNight(booking.getBookingId(), roomId, night));
            }
        }
        try {
            bookingRepository.insertNights(nights);
        } catch (DuplicateKeyException e) {
            throw new ApiException(ErrorCode.ROOM_UNAVAILABLE,
                    "延住期间的房间刚刚被订走，延住未生效，退房日期保持 " + booking.getCheckOut());
        }
        bookingRepository.updateCheckOut(booking.getBookingId(), newCheckOut);
        booking.setCheckOut(newCheckOut);
        return row("bookingNo", bookingNumber, "status", booking.getStatus().name(), "checkOut", newCheckOut.toString());
    }

    // ------------------------------------------------------------------ C-14 付款

    /**
     * C-14：先按 PaymentCheck.verify 做金额与方式校验（内部调 Q6 的 processPayment），
     * 通过后才插 pending、调网关、主动查询，最后写 is_processed（契约 §6.2：唯一写入点）。
     */
    @Transactional
    public Object confirmPayment(ConfirmPaymentRequest request) {
        bindAmountLookup();     // 见 bindAmountLookup()：全局静态登记表在双上下文下会被覆盖
        Booking booking = bookingRepository.findByNumber(request.bookingNo())
                .orElseThrow(() -> new ApiException(ErrorCode.BOOKING_NOT_FOUND));
        int amount = (int) Math.round(request.amount());
        int paymentId = paymentRepository.nextPaymentId();

        PaymentCheck.verify(paymentId, booking.getBookingId(), request.amount(), request.method());

        paymentRepository.insertPendingBookingPayment(paymentId, booking.getBookingId(), amount, request.method());
        paymentGateway.pay(Map.of("paymentId", paymentId, "bookingNo", booking.getBookingNumber(),
                "amount", request.amount(), "method", request.method()));
        paymentGateway.query(paymentId);          // 主动查询为准（dev 没有回调）
        paymentRepository.markProcessed(paymentId);
        return row("paymentId", paymentId, "processed", true, "amount", amount);
    }

    // ------------------------------------------------------------------ C-15 查询

    /** C-15：只读；主动查询网关后以本地记录返回 processed（PAYMENT_NOT_FOUND 见契约 §1.2）。 */
    public Object queryPayment(int paymentId) {
        PaymentRecord record = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new ApiException(ErrorCode.PAYMENT_NOT_FOUND));
        paymentGateway.query(paymentId);
        return row("paymentId", record.paymentId(), "processed", record.processed(), "amount", record.amount());
    }

    // ------------------------------------------------------------------ C-21 支付宝异步通知

    /**
     * 支付宝异步通知（契约 §6.2 第 3 条、指南 §1.2）：先验签，验签不过直接失败；
     * 通过后也只触发一次主动查询，**绝不写 is_processed** —— 它的唯一写入点始终是 confirmPayment。
     * 返回 Alipay 要求的纯文本：success = 已收下、别再重试；failure = 没处理成、请重试。
     */
    public String handlePaymentNotification(Map<String, String> params) {
        if (!paymentGateway.verifyNotification(params)) {
            return "failure";
        }
        Integer paymentId = parsePaymentId(params.get("out_trade_no"));
        if (paymentId == null) {
            return "failure";
        }
        try {
            queryPayment(paymentId);
        } catch (ApiException e) {
            return "failure";     // 例如 PAYMENT_NOT_FOUND：让支付宝重试，不能假装收下
        }
        return "success";
    }

    // ------------------------------------------------------------------ C-16 退款

    /** C-16：已付额减累计退款额必须够，否则 REFUND_NOT_ALLOWED；网关成功后写 Refund。 */
    @Transactional
    public Object issueRefund(String bookingNumber, Integer amount, String reason) {
        Booking booking = bookingRepository.findByNumber(bookingNumber)
                .orElseThrow(() -> new ApiException(ErrorCode.BOOKING_NOT_FOUND));
        PaymentRecord paid = paymentRepository.findByBookingIdAndProcessed(booking.getBookingId(), true)
                .orElseThrow(() -> new ApiException(ErrorCode.REFUND_NOT_ALLOWED, "该订单没有已完成的付款，不能退款"));
        int refundable = paid.amount() - paymentRepository.totalRefunded(paid.paymentId());
        if (amount == null || amount <= 0 || amount > refundable) {
            throw new ApiException(ErrorCode.REFUND_NOT_ALLOWED,
                    "退款金额必须大于 0 且不超过可退金额 " + refundable + " 元");
        }
        paymentGateway.pay(Map.of("action", "refund", "paymentId", paid.paymentId(), "amount", amount));
        int refundId = paymentRepository.nextRefundId();
        paymentRepository.insertRefund(refundId, paid.paymentId(), amount, reason, LocalDate.now());
        return row("refundId", refundId, "amount", amount, "reason", reason);
    }

    // ------------------------------------------------------------------ 内部工具

    /** 会员资格有效（membership_status=ACTIVE 且未过期）时才打 9 折（FR-11 / FR-14）。 */
    private boolean isActiveMember(Integer memberId) {
        if (memberId == null) {
            return false;
        }
        return memberRepository.findById(memberId)
                .map(member -> isActive(member))
                .orElse(false);
    }

    private boolean isActive(Member member) {
        if (!"ACTIVE".equals(member.getMembershipStatus())) {
            return false;
        }
        String expiry = member.getExpiryDate();
        return expiry == null || !LocalDate.parse(expiry).isBefore(LocalDate.now());
    }

    /** out_trade_no 里放的是本站 payment_id（契约 §4.1 C-21）；解析不出就当验签后仍不可用。 */
    private static Integer parsePaymentId(String outTradeNo) {
        if (outTradeNo == null || outTradeNo.isBlank()) {
            return null;
        }
        try {
            return Integer.valueOf(outTradeNo.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private BookingStatus parseStatus(String status) {
        try {
            return BookingStatus.valueOf(status);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "未知订单状态：" + status);
        }
    }

    /** 订单号 = R + 下单日期 yyyyMMdd + 当天 3 位序号；重复就重新生成（契约 §1.5 第 8 条）。 */
    private String generateBookingNumber(LocalDate day) {
        String prefix = "R" + day.format(DateTimeFormatter.BASIC_ISO_DATE);
        int sequence = bookingRepository.countByNumberPrefix(prefix) + 1;
        String candidate;
        do {
            candidate = prefix + String.format("%03d", sequence++);
        } while (bookingRepository.existsByNumber(candidate));
        return candidate;
    }

    /** [checkIn, checkOut) 的每一晚；退房当天不占房晚。 */
    private static List<LocalDate> nightsOf(LocalDate checkIn, LocalDate checkOut) {
        List<LocalDate> nights = new ArrayList<>();
        for (LocalDate day = checkIn; day.isBefore(checkOut); day = day.plusDays(1)) {
            nights.add(day);
        }
        return nights;
    }

    /** 用 key/value 交替拼有序 Map，保证 JSON key 顺序与契约样例一致。 */
    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put((String) kv[i], kv[i + 1]);
        }
        return map;
    }
}
