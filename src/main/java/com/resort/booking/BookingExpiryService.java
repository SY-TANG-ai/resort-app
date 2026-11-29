package com.resort.booking;

import com.resort.adapter.PaymentGateway;
import com.resort.shared.Booking;
import com.resort.shared.BookingRepository;
import com.resort.shared.BookingStatus;
import com.resort.shared.PaymentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 15 分钟未支付自动取消（契约 §6.3 第二个 job、DS-RUN-03/04）。
 * 每分钟跑一次：找 RESERVED + created_at 早于 now-15min + 没有任何已处理付款的订单，
 * **取消前先主动查询一次支付**，查到已付就不取消（防「14 分 59 秒付款、回调晚到」被误取消），
 * 仍未付才取消并删除 booking_night 释放房晚。
 *
 * 时区用注入的 Clock（Asia/Shanghai）；测试用固定 Clock 直接调 expireUnpaidBookings(now) 测边界。
 */
@Service
public class BookingExpiryService {

    private static final Logger log = LoggerFactory.getLogger(BookingExpiryService.class);

    /** 未付款保留时长，固定 15 分钟。 */
    static final Duration UNPAID_TIMEOUT = Duration.ofMinutes(15);

    private final BookingRepository bookingRepository;
    private final PaymentRepository paymentRepository;
    private final PaymentGateway paymentGateway;
    private final Clock clock;

    /** 测试/联调可关掉自动触发（application-test.yml 里设为 false），避免等真实 15 分钟。 */
    @Value("${resort.scheduling.enabled:true}")
    private boolean schedulingEnabled = true;

    public BookingExpiryService(BookingRepository bookingRepository,
                                PaymentRepository paymentRepository,
                                PaymentGateway paymentGateway,
                                Clock clock) {
        this.bookingRepository = bookingRepository;
        this.paymentRepository = paymentRepository;
        this.paymentGateway = paymentGateway;
        this.clock = clock;
    }

    /** 定时入口：每分钟的整秒跑一次。 */
    @Scheduled(cron = "0 * * * * *", zone = "Asia/Shanghai")
    @Transactional
    public void runScheduledExpiry() {
        if (!schedulingEnabled) {
            return;
        }
        int cancelled = expireUnpaidBookings(LocalDateTime.now(clock));
        if (cancelled > 0) {
            log.info("expiry job cancelled {} unpaid booking(s)", cancelled);
        }
    }

    /**
     * 真正的过期处理，返回取消的订单数。
     * 测试直接调它并传入固定 now，构造 14:59 / 15:00 边界，不依赖真实等待。
     */
    @Transactional
    public int expireUnpaidBookings(LocalDateTime now) {
        List<Booking> candidates = bookingRepository.findExpiredUnpaid(now.minus(UNPAID_TIMEOUT));
        int cancelled = 0;
        for (Booking booking : candidates) {
            if (!confirmStillUnpaid(booking)) {
                continue;   // 主动查询发现已付，放行，不取消
            }
            bookingRepository.updateStatus(booking.getBookingId(), BookingStatus.CANCELLED);
            bookingRepository.deleteNights(booking.getBookingId());
            cancelled++;
        }
        return cancelled;
    }

    /** 取消前的保险：先按 pending payment 主动查一次网关，再以数据库为准判断是否仍未付。 */
    private boolean confirmStillUnpaid(Booking booking) {
        paymentRepository.findByBookingIdAndProcessed(booking.getBookingId(), false)
                .ifPresent(pending -> paymentGateway.query(pending.paymentId()));
        return !paymentRepository.hasProcessedPayment(booking.getBookingId());
    }
}
