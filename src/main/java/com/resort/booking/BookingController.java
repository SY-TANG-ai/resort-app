package com.resort.booking;

import com.resort.booking.BookingDtos.ConfirmPaymentRequest;
import com.resort.booking.BookingDtos.CreateBookingRequest;
import com.resort.booking.BookingDtos.ExtendStayRequest;
import com.resort.booking.BookingDtos.RefundRequest;
import com.resort.booking.BookingDtos.UpdateStatusRequest;
import com.resort.shared.ApiResponse;
import com.resort.web.SessionGuard;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/**
 * 端点路径与方法名由 api-contract.md §4 表派生；请求字段见契约 §4.1（DTO 在 booking/BookingDtos.java）。
 * 客人端订单按登录账号授权。C-12 / C-13 / C-16 仅管理员。
 * 参数只要出现在 URL 或路径里，就必须原样传给 Service（v2 空壳曾漏传 path 的 {no}）。
 */
@RestController
public class BookingController {

    private final BookingService bookingService;
    private final ReminderService reminderService;

    public BookingController(BookingService bookingService, ReminderService reminderService) {
        this.bookingService = bookingService;
        this.reminderService = reminderService;
    }

    /** C-09 · POST /api/bookings — 已登录账号下单，会员自动享受 9 折 */
    @PostMapping("/api/bookings")
    public ApiResponse<Object> createBooking(
            @Valid @RequestBody CreateBookingRequest body,
            HttpSession session) {
        return ApiResponse.ok(bookingService.createBooking(body, SessionGuard.optionalMemberId(session), SessionGuard.requireAccount(session)));
    }

    @PostMapping("/api/bookings/quote")
    public ApiResponse<Object> quote(@Valid @RequestBody BookingDtos.QuoteRequest request, HttpSession session) {
        return ApiResponse.ok(bookingService.quote(request, SessionGuard.optionalMemberId(session)));
    }

    @GetMapping("/api/bookings")
    public ApiResponse<Object> myBookings(HttpSession session) {
        return ApiResponse.ok(bookingService.accountBookings(SessionGuard.requireAccount(session)));
    }

    @GetMapping("/api/bookings/{no}")
    public ApiResponse<Object> getBooking(@PathVariable("no") String no, HttpSession session) {
        return ApiResponse.ok(bookingService.accountBooking(no, SessionGuard.requireAccount(session)));
    }

    @PostMapping("/api/bookings/{no}/cancel")
    public ApiResponse<Object> cancel(@PathVariable("no") String no, HttpSession session) {
        return ApiResponse.ok(bookingService.cancelAccountBooking(no, SessionGuard.requireAccount(session)));
    }

    /** C-12 · GET /api/admin/bookings — 仅管理员 */
    @GetMapping("/api/admin/bookings")
    public ApiResponse<Object> listBookings(HttpSession session) {
        SessionGuard.requireStaff(session);
        return ApiResponse.ok(bookingService.listBookings(new HashMap<String, Object>()));
    }

    /** C-13 · PATCH /api/bookings/{no}/status — 仅管理员；路径里的 {no} 必须传给 Service */
    @PatchMapping("/api/bookings/{no}/status")
    public ApiResponse<Object> updateStatus(
            @PathVariable("no") String no,
            @Valid @RequestBody UpdateStatusRequest body,
            HttpSession session) {
        SessionGuard.requireStaff(session);
        return ApiResponse.ok(bookingService.updateStatus(no, body.status()));
    }

    /** C-20 · PATCH /api/bookings/{no}/extend — 仅管理员（延住属 Staff 流程，DS-UI-02） */
    @PatchMapping("/api/bookings/{no}/extend")
    public ApiResponse<Object> extendStay(
            @PathVariable("no") String no,
            @Valid @RequestBody ExtendStayRequest body,
            HttpSession session) {
        SessionGuard.requireStaff(session);
        return ApiResponse.ok(bookingService.extendStay(no, body.newCheckOut()));
    }

    /** C-14 · POST /api/payments */
    @PostMapping("/api/payments")
    public ApiResponse<Object> confirmPayment(@Valid @RequestBody ConfirmPaymentRequest body, HttpSession session) {
        return ApiResponse.ok(bookingService.payAccountBooking(body, SessionGuard.requireAccount(session)));
    }

    /** C-15 · GET /api/payments/{id}/query */
    @GetMapping("/api/payments/{id}/query")
    public ApiResponse<Object> queryPayment(@PathVariable("id") int id, HttpSession session) {
        return ApiResponse.ok(bookingService.accountPayment(id, SessionGuard.requireAccount(session)));
    }

    /** C-16 · POST /api/bookings/{no}/refund — 仅管理员；路径里的 {no} 必须传给 Service */
    @PostMapping("/api/bookings/{no}/refund")
    public ApiResponse<Object> issueRefund(
            @PathVariable("no") String no,
            @Valid @RequestBody RefundRequest body,
            HttpSession session) {
        SessionGuard.requireStaff(session);
        return ApiResponse.ok(bookingService.issueRefund(no, body.amount(), body.reason()));
    }

    /** C-17 · POST /api/reminders/run — 演示按钮，正式流程靠每日定时任务 */
    @PostMapping("/api/reminders/run")
    public ApiResponse<Object> runReminders(@RequestBody(required = false) java.util.Map<String, Object> body) {
        return ApiResponse.ok(reminderService.sendDailyReminders(body));
    }

    /**
     * C-21 · POST /api/payments/alipay/notify — 支付宝异步通知入口（契约 §6.2 第 3 条）。
     * 全站唯一**不返回 envelope** 的端点：支付宝只认纯文本 success / failure，
     * 回了 JSON 会被判为处理失败并不断重试。方案 B 的「验签 → 主动查询 → 确认已付才写 is_processed」
     * 都在 Service 里（{@link com.resort.booking.BookingService#handlePaymentNotification}）。
     * 入参是 form-urlencoded，字段见契约 §4.1 C-21；回调地址要靠 Nginx HTTPS 暴露到公网。
     */
    @PostMapping(value = "/api/payments/alipay/notify", produces = MediaType.TEXT_PLAIN_VALUE)
    public String alipayNotify(@RequestParam Map<String, String> params) {
        return bookingService.handlePaymentNotification(params);
    }
}
