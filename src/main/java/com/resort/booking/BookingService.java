package com.resort.booking;

import com.resort.adapter.PaymentGateway;
import com.resort.web.StubFixtures;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * 空壳：方法签名按 DS v3.0 §4.2 齐备，方法体只取 StubFixtures 占位数据。
 * P1 把 Map 入参换成强类型 DTO，按 api-contract.md §1.5 / §6 的口径填实现。
 */
@Service
public class BookingService {

    @Autowired
    private PaymentGateway paymentGateway;

    /** C-09 · POST /api/bookings → BookingService.createBooking */
    public Object createBooking(Map<String, Object> request) {
        // TODO(P1): 替换占位数据；失败路径抛 ApiException(ErrorCode.XXX)
        return StubFixtures.payload("C-09");
    }

    /** C-10 · GET /api/bookings/{no} → BookingService.getBooking */
    public Object getBooking(Map<String, Object> request) {
        // TODO(P1): 替换占位数据；失败路径抛 ApiException(ErrorCode.XXX)
        return StubFixtures.payload("C-10");
    }

    /** C-11 · POST /api/bookings/{no}/cancel → BookingService.cancelBooking */
    public Object cancel(Map<String, Object> request) {
        // TODO(P1): 替换占位数据；失败路径抛 ApiException(ErrorCode.XXX)
        return StubFixtures.payload("C-11");
    }

    /** C-12 · GET /api/admin/bookings → BookingService.listBookings */
    public Object listBookings(Map<String, Object> request) {
        // TODO(P1): 替换占位数据；失败路径抛 ApiException(ErrorCode.XXX)
        return StubFixtures.payload("C-12");
    }

    /** C-13 · PATCH /api/bookings/{no}/status → BookingService.updateStatus */
    public Object updateStatus(Map<String, Object> request) {
        // TODO(P1): 替换占位数据；失败路径抛 ApiException(ErrorCode.XXX)
        return StubFixtures.payload("C-13");
    }

    /** C-14 · POST /api/payments → BookingService.confirmPayment` → `Payment.processPayment() */
    public Object confirmPayment(Map<String, Object> request) {
        // TODO(P1): 替换占位数据；失败路径抛 ApiException(ErrorCode.XXX)
        return StubFixtures.payload("C-14");
    }

    /** C-15 · GET /api/payments/{id}/query → PaymentGateway.query */
    public Object queryPayment(Map<String, Object> request) {
        // P1: 主动查询为准；回调只触发查询，不写 processed（契约 §6.2）
        return paymentGateway.query(1);
    }

    /** C-16 · POST /api/bookings/{no}/refund → BookingService.issueRefund */
    public Object issueRefund(Map<String, Object> request) {
        // TODO(P1): 替换占位数据；失败路径抛 ApiException(ErrorCode.XXX)
        return StubFixtures.payload("C-16");
    }

}
