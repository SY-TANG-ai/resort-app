package com.resort.booking;

import com.resort.adapter.PaymentGateway;
import com.resort.adapter.PmsInterface;
import com.resort.admin.RoomRepository;
import com.resort.booking.BookingDtos.ConfirmPaymentRequest;
import com.resort.booking.BookingDtos.CreateBookingRequest;
import com.resort.booking.BookingDtos.RoomSelection;
import com.resort.shared.BookingRepository.RoomLine;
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
import java.util.Optional;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Customer 域的订单全流程（开发阶段 B）。实现口径全部来自 api-contract.md：
 *  - 下单事务与房间分配 §1.5 第 2/7 条、订单号第 8 条；
 *  - 防超售 §1.5 第 4 条 + §6.2：唯一键冲突由 DB 裁决，整单回滚转 ROOM_UNAVAILABLE；
 *  - 查单 / 取消要订单号 + 证件号同时对（C-10 / C-11）；
 *  - 付款写入点 §1.5 第 3 条 / §6.2：confirmPayment 通过 PaymentCheck.verify 后写；
 *    支付宝回调（C-21）验签 + 主动查询确认已付后写。两处都以「网关确认已付」为准。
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
        return createBooking(request, optionalMemberId, null);
    }

    @Transactional
    public Object createBooking(CreateBookingRequest request, Integer optionalMemberId, Integer accountId) {
        LocalDate checkIn = request.checkIn();
        LocalDate checkOut = request.checkOut();
        List<RoomSelection> selections = request.selections();
        if (selections == null && request.roomType() != null && request.roomCount() != null) {
            selections = List.of(new RoomSelection(request.roomType(), request.roomCount()));
        } else if (selections != null && (request.roomType() != null || request.roomCount() != null)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "请使用一种房型选择格式");
        }
        if (accountId != null) requireBookableDate(checkIn);
        RoomAllocation allocation = allocateRooms(checkIn, checkOut, selections, optionalMemberId);
        int total = allocation.quote().total();
        if (request.expectedTotal() != null && request.expectedTotal() != total) {
            throw new ApiException(ErrorCode.QUOTE_CHANGED);
        }

        Guest guest = new Guest(0, request.name(), request.identityNumber(), request.phone(), request.email());
        int guestId = accountId == null ? guestRepository.findOrCreate(guest) : guestRepository.insert(guest);
        String roomType = selections.size() == 1 ? selections.get(0).roomType() : "Mixed";

        LocalDateTime now = LocalDateTime.now();
        String bookingNumber = generateBookingNumber(now.toLocalDate());
        Booking booking = new Booking(0, bookingNumber, guestId, roomType, checkIn, checkOut,
                allocation.roomIds().size(), "WEB", request.specialRequests(), total, BookingStatus.RESERVED, now);
        bookingRepository.insertBooking(booking);   // AUTO_INCREMENT：主键由库生成后回写到对象
        int bookingId = booking.getBookingId();
        if (accountId != null) bookingRepository.assignAccount(bookingId, accountId);
        bookingRepository.insertRoomLines(bookingId, allocation.quote().roomLines());

        List<BookingNight> nights = new ArrayList<>();
        for (int roomId : allocation.roomIds()) {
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

        return row("bookingNo", bookingNumber, "status", BookingStatus.RESERVED.name(), "total", total,
                "roomLines", allocation.quote().roomLines());
    }

    public record BookingQuote(List<RoomLine> roomLines, int total, boolean memberRate) {}
    private record RoomAllocation(BookingQuote quote, List<Integer> roomIds) {}

    public BookingQuote quote(BookingDtos.QuoteRequest request, Integer optionalMemberId) {
        requireBookableDate(request.checkIn());
        return allocateRooms(request.checkIn(), request.checkOut(), request.selections(), optionalMemberId).quote();
    }

    private static void requireBookableDate(LocalDate checkIn) {
        if (checkIn == null || checkIn.isBefore(LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")))) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "入住日期不能早于今天");
        }
    }

    private RoomAllocation allocateRooms(LocalDate checkIn, LocalDate checkOut, List<RoomSelection> selections,
                                         Integer optionalMemberId) {
        if (checkIn == null || checkOut == null || !checkOut.isAfter(checkIn)
                || java.time.temporal.ChronoUnit.DAYS.between(checkIn, checkOut) > 60
                || selections == null || selections.isEmpty() || selections.size() > 100) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "请选择房型和 1 至 60 晚的入住日期");
        }
        boolean memberRate = isActiveMember(optionalMemberId);
        List<RoomLine> lines = new ArrayList<>();
        List<Integer> assigned = new ArrayList<>();
        var types = new java.util.HashSet<String>();
        int standardTotal = 0;
        int total = 0;
        for (RoomSelection selection : selections) {
            String type = selection.roomType();
            int count = selection.roomCount();
            if (type == null || type.isBlank() || count < 1 || count > 1000 || !types.add(type)) {
                throw new ApiException(ErrorCode.VALIDATION_ERROR, "房型必须唯一，每个房型至少选择一间");
            }
            List<Integer> available = roomRepository.findAvailableRoomIds(type, checkIn, checkOut);
            List<Integer> prices = roomRepository.findNightlyPrices(type, checkIn, checkOut);
            if (prices.isEmpty() || available.size() < count) {
                throw new ApiException(ErrorCode.ROOM_UNAVAILABLE, "所选房型库存不足");
            }
            for (int roomId : available.subList(0, count)) {
                if (assigned.contains(roomId)) throw new ApiException(ErrorCode.VALIDATION_ERROR, "房型必须唯一");
                assigned.add(roomId);
            }
            try {
                standardTotal = Math.addExact(standardTotal, priceCalculator.orderTotal(prices, count, false));
            } catch (ArithmeticException e) {
                throw new ApiException(ErrorCode.VALIDATION_ERROR, "订单金额超出允许范围");
            }
            int newTotal = priceCalculator.quote(standardTotal, memberRate);
            lines.add(new RoomLine(type, count, newTotal - total));
            total = newTotal;
        }
        return new RoomAllocation(new BookingQuote(lines, total, memberRate), assigned);
    }

    // ------------------------------------------------------------------ C-10 查单

    /** C-10：订单号与证件号必须同时对上，否则一律 BOOKING_NOT_FOUND（不提示哪一项错）。 */
    public Object getBooking(String bookingNumber, String identityNumber) {
        Booking booking = bookingRepository.findByNumberAndIdentity(bookingNumber, identityNumber)
                .orElseThrow(() -> new ApiException(ErrorCode.BOOKING_NOT_FOUND));
        return bookingDetail(booking);
    }

    public List<Map<String, Object>> accountBookings(int accountId) {
        return bookingRepository.findByAccount(accountId).stream().map(this::accountDetail).toList();
    }

    public Object accountBooking(String no, int accountId) {
        return accountDetail(requireOwner(no, accountId));
    }

    private Map<String, Object> accountDetail(Booking booking) {
        var detail = bookingDetail(booking);
        boolean paid = paymentRepository.hasProcessedPayment(booking.getBookingId());
        long seconds = Math.max(0, java.time.Duration.between(LocalDateTime.now(),
                booking.getCreatedAt().plusMinutes(15)).toSeconds());
        List<RoomLine> lines = bookingRepository.findRoomLines(booking.getBookingId());
        if (lines.isEmpty()) lines = List.of(new RoomLine(booking.getRoomType(), booking.getRoomCount(), booking.getTotal()));
        detail.put("roomLines", lines);
        detail.put("paid", paid);
        detail.put("secondsRemaining", !paid && booking.getStatus() == BookingStatus.RESERVED ? seconds : 0);
        return detail;
    }

    private Booking requireOwner(String no, int accountId) {
        return bookingRepository.findByNumber(no)
                .filter(booking -> bookingRepository.isOwnedBy(booking.getBookingId(), accountId))
                .orElseThrow(() -> new ApiException(ErrorCode.BOOKING_NOT_FOUND));
    }

    @Transactional
    public Object cancelAccountBooking(String no, int accountId) {
        Booking booking = bookingRepository.findByNumberForUpdate(no)
                .filter(row -> bookingRepository.isOwnedBy(row.getBookingId(), accountId))
                .orElseThrow(() -> new ApiException(ErrorCode.BOOKING_NOT_FOUND));
        return cancelBooking(booking);
    }

    @Transactional
    public Object payAccountBooking(ConfirmPaymentRequest request, int accountId) {
        Booking booking = bookingRepository.findByNumberForUpdate(request.bookingNo())
                .filter(row -> bookingRepository.isOwnedBy(row.getBookingId(), accountId))
                .orElseThrow(() -> new ApiException(ErrorCode.BOOKING_NOT_FOUND));
        if (booking.getStatus() != BookingStatus.RESERVED
                || !booking.getCreatedAt().plusMinutes(15).isAfter(LocalDateTime.now())
                || paymentRepository.hasProcessedPayment(booking.getBookingId())) {
            throw new ApiException(ErrorCode.PAYMENT_NOT_ALLOWED);
        }
        return confirmPayment(request);
    }

    public Object accountPayment(int paymentId, int accountId) {
        PaymentRecord record = paymentRepository.findById(paymentId)
                .filter(payment -> payment.bookingId() != null && bookingRepository.isOwnedBy(payment.bookingId(), accountId))
                .orElseThrow(() -> new ApiException(ErrorCode.PAYMENT_NOT_FOUND));
        return queryPayment(record.paymentId());
    }

    private static Map<String, Object> bookingDetail(Booking booking) {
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
        return cancelBooking(booking);
    }

    private Object cancelBooking(Booking booking) {
        if (booking.getStatus() != BookingStatus.RESERVED) {
            throw new ApiException(ErrorCode.BOOKING_NOT_CANCELLABLE,
                    "当前状态 " + booking.getStatus() + " 不允许取消");
        }
        bookingRepository.updateStatus(booking.getBookingId(), BookingStatus.CANCELLED);
        bookingRepository.deleteNights(booking.getBookingId());
        return row("bookingNo", booking.getBookingNumber(), "status", BookingStatus.CANCELLED.name());
    }

    // ------------------------------------------------------------------ C-12 列表

    /**
     * C-12：返回 FR-17 的全量字段——订单号、客人姓名与证件号、入住/退房日期、房型、房间数、
     * 来源、特殊要求，外加状态与总额。客人信息缺失时姓名/证件号给空串（不留 null）。
     */
    public Object listBookings(Map<String, Object> filter) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Booking booking : bookingRepository.list()) {
            Guest guest = guestRepository.findById(booking.getGuestId()).orElse(null);
            rows.add(row("bookingNo", booking.getBookingNumber(),
                    "guest", guest == null ? "" : guest.getName(),
                    "identityNumber", guest == null ? "" : guest.getIdentityNumber(),
                    "checkIn", booking.getCheckIn().toString(),
                    "checkOut", booking.getCheckOut().toString(),
                    "roomType", booking.getRoomType(),
                    "roomCount", booking.getRoomCount(),
                    "source", booking.getSource(),
                    "specialRequests", booking.getSpecialRequests(),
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
     * 通过后才插 pending、调网关、主动查询，最后写 is_processed（契约 §6.2：付款写入点）。
     */
    @Transactional
    public Object confirmPayment(ConfirmPaymentRequest request) {
        bindAmountLookup();     // 见 bindAmountLookup()：全局静态登记表在双上下文下会被覆盖
        Booking booking = bookingRepository.findByNumber(request.bookingNo())
                .orElseThrow(() -> new ApiException(ErrorCode.BOOKING_NOT_FOUND));
        int amount = (int) Math.round(request.amount());

        // 先校验再落库，金额/方式不对时不留 pending 行：paymentID 只是 Payment 的身份，校验不用它，
        // 真正的自增主键在插入后由数据库分配。
        PaymentCheck.verify(0, booking.getBookingId(), request.amount(), request.method());

        // 已有未支付记录时先查一次：用户付款后再次调用本端点，就是「确认到账」的时机。
        // 不先查而直接再出码，会让订单永远停在未支付（沙箱/生产没有公网回调时尤其明显）。
        Optional<Integer> pendingPaymentId = paymentRepository
                .findByBookingIdAndProcessed(booking.getBookingId(), false)
                .map(PaymentRecord::paymentId);
        if (pendingPaymentId.isPresent() && gatewayConfirmsPaid(pendingPaymentId.get(), amount)) {
            paymentRepository.markProcessed(pendingPaymentId.get());
            return row("paymentId", pendingPaymentId.get(), "processed", true, "amount", amount);
        }

        int paymentId = pendingPaymentId
                .orElseGet(() -> paymentRepository.insertPendingBookingPayment(booking.getBookingId(), amount, request.method()));
        Object initiation = paymentGateway.pay(Map.of("paymentId", paymentId, "bookingNo", booking.getBookingNumber(),
                "amount", request.amount(), "method", request.method()));
        // page.pay 给 paymentUrl，precreate 给 qrCode：两者都是「待付款入口」，交给前端展示
        String payUrl = null;
        if (initiation instanceof Map<?, ?> gateway) {
            Object candidate = gateway.get("paymentUrl");
            if (!(candidate instanceof String)) {
                candidate = gateway.get("qrCode");
            }
            if (candidate instanceof String text && !text.isBlank()) {
                payUrl = text;
            }
        }
        if (payUrl != null) {
            return row("paymentId", paymentId, "processed", false, "amount", amount, "paymentUrl", payUrl);
        }
        boolean paid = gatewayConfirmedPaid(paymentGateway.query(paymentId), amount);
        if (paid) paymentRepository.markProcessed(paymentId);
        return row("paymentId", paymentId, "processed", paid, "amount", amount);
    }

    /** 网关查询确认已付；查不到/超时一律当未付，不让查询异常把支付请求打成 500。 */
    private boolean gatewayConfirmsPaid(int paymentId, int expectedAmount) {
        try {
            return gatewayConfirmedPaid(paymentGateway.query(paymentId), expectedAmount);
        } catch (RuntimeException e) {
            return false;
        }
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
     * 支付宝异步通知（契约 §6.2 第 3 条、§1.5 第 3 条，方案 B）：
     * 验签 → 只触发一次主动查询 → **查询确认已付（processed=true）才写 is_processed**。
     * 于是 is_processed 有两个合法写入点：主动付款 {@link #confirmPayment} 与本回调，
     * 二者都以「网关确认已付」为准；重复回调时查询仍为已付，markProcessed 幂等无副作用。
     * 返回 Alipay 要求的纯文本：success = 已收下、别再重试；failure = 没处理成、请重试。
     */
    public String handlePaymentNotification(Map<String, String> params) {
        if (!paymentGateway.verifyNotification(params)) {
            return "failure";
        }
        Integer paymentId = parsePaymentId(params.get("out_trade_no"));
        PaymentRecord record = paymentId == null ? null : paymentRepository.findById(paymentId).orElse(null);
        if (record == null) {
            return "failure";     // 本站没有这笔 paymentId：让支付宝重试，不能假装收下
        }
        Object queried;
        try {
            queried = paymentGateway.query(paymentId);
        } catch (RuntimeException e) {
            return "failure";     // 网关查不到 / 超时：让支付宝重试，不能假装收下
        }
        if (!gatewayConfirmedPaid(queried, record.amount())) {
            return "failure";     // 网关未确认已付：不写状态，让支付宝重试
        }
        if (!record.processed()) {     // 幂等：已 processed 的不重复写
            paymentRepository.markProcessed(paymentId);
        }
        return "success";
    }

    // ------------------------------------------------------------------ C-16 退款

    /** C-16：锁定订单，按实际已付金额一次性退款。 */
    @Transactional
    public Object issueRefund(String bookingNumber, Integer requestedAmount, String reason) {
        Booking booking = bookingRepository.findByNumberForUpdate(bookingNumber)
                .orElseThrow(() -> new ApiException(ErrorCode.BOOKING_NOT_FOUND));
        PaymentRecord paid = paymentRepository.findByBookingIdAndProcessed(booking.getBookingId(), true)
                .orElseThrow(() -> new ApiException(ErrorCode.REFUND_NOT_ALLOWED, "该订单没有已完成的付款，不能退款"));
        int amount = paid.amount();
        if (amount <= 0 || (requestedAmount != null && requestedAmount != amount)
                || paymentRepository.totalRefunded(paid.paymentId()) != 0) {
            throw new ApiException(ErrorCode.REFUND_NOT_ALLOWED, "仅支持未发生退款的订单一次性全额退款");
        }
        paymentGateway.refund(paid.paymentId(), amount);
        int refundId = paymentRepository.insertRefund(paid.paymentId(), amount, reason, LocalDate.now());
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
        LocalDate expiry = member.getExpiryDate();
        return expiry == null || !expiry.isBefore(LocalDate.now());
    }

    /** out_trade_no 里放的是本站 payment_id（契约 §4.1 C-21）；解析不出就当验签后仍不可用。 */
    /** 回调里的 out_trade_no → paymentId；格式见 {@link com.resort.shared.OutTradeNo}。 */
    private static Integer parsePaymentId(String outTradeNo) {
        return com.resort.shared.OutTradeNo.parse(outTradeNo);
    }

    /** 网关主动查询的返回里 processed=true 表示已付；Stub 与支付宝 adapter 返回同形状的 Map。 */
    /**
     * 网关确认已付，**并且金额与本站应付一致**。
     *
     * out_trade_no 由 paymentId 派生，而 paymentId 可能被复用（业务事务回滚会释放自增号）。
     * 2026-12-14 实测：100 元会员费交易占用 c2-21 后，1960 元订房又拿到同一个号，
     * 只判 processed 就会把订房误标成已付。网关返回 total_amount 时一并比对。
     */
    private static boolean gatewayConfirmedPaid(Object queryResult, int expectedAmount) {
        if (!(queryResult instanceof Map<?, ?> result) || !Boolean.TRUE.equals(result.get("processed"))) {
            return false;
        }
        Object gatewayAmount = result.get("amount");
        if (gatewayAmount == null) {
            return true;   // Stub 等实现不带金额，保持原有行为
        }
        try {
            return Math.abs(Double.parseDouble(String.valueOf(gatewayAmount)) - expectedAmount) < 0.01;
        } catch (NumberFormatException e) {
            return false;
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
        return prefix + String.format(java.util.Locale.ROOT, "%03d", bookingRepository.nextSequence(day));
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
