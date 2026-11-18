package com.resort.booking;

import com.resort.shared.ApiResponse;
import com.resort.web.StubGate;
import com.resort.booking.ReminderService;
import org.springframework.beans.factory.annotation.Autowired;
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
 * 端点路径与方法名由 api-contract.md §4 表派生，一条注解 = 表里一行。
 * 类上故意不写 @RequestMapping，方便对照契约肉眼核对。
 */
@RestController
public class BookingController {

    @Autowired
    private BookingService bookingService;

    @Autowired
    private ReminderService reminderService;

    /** C-09 · POST /api/bookings */
    @PostMapping("/api/bookings")
    public ApiResponse<Object> createBooking(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @RequestBody(required = false) Map<String, Object> body) {
        StubGate.failIfRequested(fail);
        Map<String, Object> request = body;
        Object data = bookingService.createBooking(request);
        return ApiResponse.ok(data);
    }

    /** C-10 · GET /api/bookings/{no} */
    @GetMapping("/api/bookings/{no}")
    public ApiResponse<Object> getBooking(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @PathVariable("no") String no) {
        StubGate.failIfRequested(fail);
        Map<String, Object> request = new HashMap<String, Object>();
        Object data = bookingService.getBooking(request);
        return ApiResponse.ok(data);
    }

    /** C-11 · POST /api/bookings/{no}/cancel */
    @PostMapping("/api/bookings/{no}/cancel")
    public ApiResponse<Object> cancel(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @PathVariable("no") String no,
            @RequestBody(required = false) Map<String, Object> body) {
        StubGate.failIfRequested(fail);
        Map<String, Object> request = body;
        Object data = bookingService.cancel(request);
        return ApiResponse.ok(data);
    }

    /** C-12 · GET /api/admin/bookings */
    @GetMapping("/api/admin/bookings")
    public ApiResponse<Object> listBookings(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @RequestParam(name = "empty", required = false, defaultValue = "false") boolean empty) {
        StubGate.failIfRequested(fail);
        Map<String, Object> request = new HashMap<String, Object>();
        Object data = bookingService.listBookings(request);
        if (empty) {
            data = Collections.emptyList();   // S2：查不到房是正常结果，不是错误
        }
        return ApiResponse.ok(data);
    }

    /** C-13 · PATCH /api/bookings/{no}/status */
    @PatchMapping("/api/bookings/{no}/status")
    public ApiResponse<Object> updateStatus(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @PathVariable("no") String no,
            @RequestBody(required = false) Map<String, Object> body) {
        StubGate.failIfRequested(fail);
        Map<String, Object> request = body;
        Object data = bookingService.updateStatus(request);
        return ApiResponse.ok(data);
    }

    /** C-14 · POST /api/payments */
    @PostMapping("/api/payments")
    public ApiResponse<Object> confirmPayment(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @RequestBody(required = false) Map<String, Object> body) {
        StubGate.failIfRequested(fail);
        Map<String, Object> request = body;
        Object data = bookingService.confirmPayment(request);
        return ApiResponse.ok(data);
    }

    /** C-15 · GET /api/payments/{id}/query */
    @GetMapping("/api/payments/{id}/query")
    public ApiResponse<Object> queryPayment(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @PathVariable("id") int id) {
        StubGate.failIfRequested(fail);
        Map<String, Object> request = new HashMap<String, Object>();
        Object data = bookingService.queryPayment(request);
        return ApiResponse.ok(data);
    }

    /** C-16 · POST /api/bookings/{no}/refund */
    @PostMapping("/api/bookings/{no}/refund")
    public ApiResponse<Object> issueRefund(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @PathVariable("no") String no,
            @RequestBody(required = false) Map<String, Object> body) {
        StubGate.failIfRequested(fail);
        Map<String, Object> request = body;
        Object data = bookingService.issueRefund(request);
        return ApiResponse.ok(data);
    }

    /** C-17 · POST /api/reminders/run */
    @PostMapping("/api/reminders/run")
    public ApiResponse<Object> runReminders(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @RequestBody(required = false) Map<String, Object> body) {
        StubGate.failIfRequested(fail);
        Map<String, Object> request = body;
        Object data = reminderService.sendDailyReminders(request);
        return ApiResponse.ok(data);
    }

}
