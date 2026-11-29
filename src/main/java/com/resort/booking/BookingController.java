package com.resort.booking;

import com.resort.booking.BookingDtos.CancelRequest;
import com.resort.booking.BookingDtos.ConfirmPaymentRequest;
import com.resort.booking.BookingDtos.CreateBookingRequest;
import com.resort.booking.BookingDtos.ExtendStayRequest;
import com.resort.booking.BookingDtos.RefundRequest;
import com.resort.booking.BookingDtos.UpdateStatusRequest;
import com.resort.shared.ApiResponse;
import com.resort.web.SessionGuard;
import com.resort.web.StubGate;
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

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * 端点路径与方法名由 api-contract.md §4 表派生；请求字段见契约 §4.1（DTO 在 booking/BookingDtos.java）。
 * 客人不用登录：查单 / 取消要同时给订单号和证件号。C-12 / C-13 / C-16 仅管理员。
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

    /** C-09 · POST /api/bookings — 会员下单自动享受 9 折（session 里没登录就是匿名价） */
    @PostMapping("/api/bookings")
    public ApiResponse<Object> createBooking(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @Valid @RequestBody CreateBookingRequest body,
            HttpSession session) {
        StubGate.failIfRequested(fail);
        return ApiResponse.ok(bookingService.createBooking(body, SessionGuard.optionalMemberId(session)));
    }

    /** C-10 · GET /api/bookings/{no}?identityNumber= — 订单号 + 证件号同时对上才返回 */
    @GetMapping("/api/bookings/{no}")
    public ApiResponse<Object> getBooking(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @PathVariable("no") String no,
            @RequestParam("identityNumber") String identityNumber) {
        StubGate.failIfRequested(fail);
        return ApiResponse.ok(bookingService.getBooking(no, identityNumber));
    }

    /** C-11 · POST /api/bookings/{no}/cancel — body 里带 identityNumber */
    @PostMapping("/api/bookings/{no}/cancel")
    public ApiResponse<Object> cancel(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @PathVariable("no") String no,
            @Valid @RequestBody CancelRequest body) {
        StubGate.failIfRequested(fail);
        return ApiResponse.ok(bookingService.cancelBooking(no, body.identityNumber()));
    }

    /** C-12 · GET /api/admin/bookings — 仅管理员 */
    @GetMapping("/api/admin/bookings")
    public ApiResponse<Object> listBookings(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @RequestParam(name = "empty", required = false, defaultValue = "false") boolean empty,
            HttpSession session) {
        StubGate.failIfRequested(fail);
        SessionGuard.requireStaff(session);
        Object data = bookingService.listBookings(new HashMap<String, Object>());
        if (empty) {
            data = Collections.emptyList();   // S2：没有订单是正常结果，不是错误
        }
        return ApiResponse.ok(data);
    }

    /** C-13 · PATCH /api/bookings/{no}/status — 仅管理员；路径里的 {no} 必须传给 Service */
    @PatchMapping("/api/bookings/{no}/status")
    public ApiResponse<Object> updateStatus(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @PathVariable("no") String no,
            @Valid @RequestBody UpdateStatusRequest body,
            HttpSession session) {
        StubGate.failIfRequested(fail);
        SessionGuard.requireStaff(session);
        return ApiResponse.ok(bookingService.updateStatus(no, body.status()));
    }

    /** C-20 · PATCH /api/bookings/{no}/extend — 延住 */
    @PatchMapping("/api/bookings/{no}/extend")
    public ApiResponse<Object> extendStay(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @PathVariable("no") String no,
            @Valid @RequestBody ExtendStayRequest body) {
        StubGate.failIfRequested(fail);
        return ApiResponse.ok(bookingService.extendStay(no, body.newCheckOut()));
    }

    /** C-14 · POST /api/payments */
    @PostMapping("/api/payments")
    public ApiResponse<Object> confirmPayment(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @Valid @RequestBody ConfirmPaymentRequest body) {
        StubGate.failIfRequested(fail);
        return ApiResponse.ok(bookingService.confirmPayment(body));
    }

    /** C-15 · GET /api/payments/{id}/query */
    @GetMapping("/api/payments/{id}/query")
    public ApiResponse<Object> queryPayment(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @PathVariable("id") int id) {
        StubGate.failIfRequested(fail);
        return ApiResponse.ok(bookingService.queryPayment(id));
    }

    /** C-16 · POST /api/bookings/{no}/refund — 仅管理员；路径里的 {no} 必须传给 Service */
    @PostMapping("/api/bookings/{no}/refund")
    public ApiResponse<Object> issueRefund(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @PathVariable("no") String no,
            @Valid @RequestBody RefundRequest body,
            HttpSession session) {
        StubGate.failIfRequested(fail);
        SessionGuard.requireStaff(session);
        return ApiResponse.ok(bookingService.issueRefund(no, body.amount(), body.reason()));
    }

    /** C-17 · POST /api/reminders/run — 演示按钮，正式流程靠每日定时任务 */
    @PostMapping("/api/reminders/run")
    public ApiResponse<Object> runReminders(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @RequestBody(required = false) java.util.Map<String, Object> body) {
        StubGate.failIfRequested(fail);
        return ApiResponse.ok(reminderService.sendDailyReminders(body));
    }

    /**
     * C-21 · POST /api/payments/alipay/notify — 支付宝异步通知入口（契约 §6.2 第 3 条）。
     * 全站唯一**不返回 envelope** 的端点：支付宝只认纯文本 success / failure，
     * 回了 JSON 会被判为处理失败并不断重试。验签与「只触发主动查询、不写 is_processed」都在 Service 里。
     * 入参是 form-urlencoded，字段见契约 §4.1 C-21；回调地址要靠 Nginx HTTPS 暴露到公网。
     */
    @PostMapping(value = "/api/payments/alipay/notify", produces = MediaType.TEXT_PLAIN_VALUE)
    public String alipayNotify(@RequestParam Map<String, String> params) {
        return bookingService.handlePaymentNotification(params);
    }
}
