package com.resort.booking;

import com.resort.adapter.PaymentGateway;
import com.resort.shared.AmountDue;
import com.resort.web.StubFixtures;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * 空壳：方法体只取 StubFixtures 占位数据。
 * P1 按 DEV_PLAN.md §5 换成强类型签名，按 §6 的规则实现。
 */
@Service
public class BookingService {

    @Autowired
    private PaymentGateway paymentGateway;

    /** Q6 的 Payment 要按 bookingID 查应付金额；金额只存在 booking.total，这里告诉 AmountDue 怎么查。 */
    @PostConstruct
    void registerAmountLookup() {
        // TODO(P1): 改成 SELECT total FROM booking WHERE booking_id = ? AND status = 'RESERVED'
        AmountDue.useLookup(bookingId -> bookingId == 1 ? 1440.0 : null);
    }

    /** C-09 · 下单：一个事务插全部 booking_night，冲突 ROOM_UNAVAILABLE；房间按 room_id 从小到大分配（契约 §1.5） */
    public Object createBooking(Map<String, Object> request) {
        // TODO(P1)
        return StubFixtures.payload("C-09");
    }

    /** C-10 · 订单号与证件号都对上才返回，否则 BOOKING_NOT_FOUND（不提示哪一项错） */
    public Object getBooking(String bookingNumber, String identityNumber) {
        // TODO(P1)
        return StubFixtures.payload("C-10");
    }

    /** C-11 · 只能取消 RESERVED 的订单；同样核对证件号；删除 booking_night 行 */
    public Object cancel(String bookingNumber, String identityNumber) {
        // TODO(P1)
        return StubFixtures.payload("C-11");
    }

    /** C-12 · 管理端订单列表 */
    public Object listBookings(Map<String, Object> request) {
        // TODO(P1)
        return StubFixtures.payload("C-12");
    }

    /** C-13 · 只允许 Fig 3 的状态转换 */
    public Object updateStatus(Map<String, Object> request) {
        // TODO(P1)
        return StubFixtures.payload("C-13");
    }

    /** C-14 · 用 PaymentCheck.verify(...) 校验（内部调 Q6），通过后调网关并写 payment.is_processed */
    public Object confirmPayment(Map<String, Object> request) {
        // TODO(P1)
        return StubFixtures.payload("C-14");
    }

    /** C-15 · 主动查询为准；回调只触发查询，不写 processed（契约 §6.2） */
    public Object queryPayment(int paymentId) {
        return paymentGateway.query(paymentId);
    }

    /** C-16 · 退款金额不能超过已付金额，否则 REFUND_NOT_ALLOWED */
    public Object issueRefund(Map<String, Object> request) {
        // TODO(P1)
        return StubFixtures.payload("C-16");
    }
}
