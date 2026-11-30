package com.resort.booking;

import com.resort.adapter.MailSender;
import com.resort.adapter.MailTemplates;
import com.resort.shared.ApiException;
import com.resort.shared.ErrorCode;
import com.resort.shared.ReminderDeliveryStatus;
import com.resort.shared.ReminderRepository;
import com.resort.shared.ReminderRepository.DueBooking;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Map;

/**
 * FR-04 入住前 1 天提醒（Owner：成员 3）。
 *
 * 规则：
 *  - 选「明天入住、状态 RESERVED」的订单，每张订单发一封，收件人是下单客人的邮箱，发信统一走 MailSender；
 *  - 每次尝试都记一行 reminder：成功 SENT、失败 FAILED；
 *  - 已有 SENT 的订单不再发（重复运行也不会重复发信）；
 *  - 同一订单总共最多试 {@link #MAX_ATTEMPTS} 次。
 *
 * 什么时候跑：每天 09:00 发第一轮，12:00、15:00 各补一轮（只补还没成功、且没试满 3 次的订单）。
 * 每轮每张订单只试一次，所以邮件服务暂时出问题时，重试之间至少隔 3 小时，不会一下子把 3 次用完。
 *
 * 定时入口和演示按钮（C-17）都调用同一个 {@link #sendDailyReminders(LocalDate)}，规则只写一份。
 */
@Service
public class ReminderService {

    private static final Logger log = LoggerFactory.getLogger(ReminderService.class);

    static final int MAX_ATTEMPTS = 3;

    /** 一轮提醒的结果：sent = 本轮成功几封，failed = 本轮失败几封，skipped = 已发过或已试满 3 次而跳过的订单数。 */
    public record ReminderRunResult(String date, int sent, int failed, int skipped) {
    }

    private final ReminderRepository reminderRepository;
    private final MailSender mailSender;
    private final Clock clock;

    /** 测试里关掉自动触发（application-test.yml 设为 false），改成直接调用 sendDailyReminders。 */
    @Value("${resort.scheduling.enabled:true}")
    private boolean schedulingEnabled = true;

    public ReminderService(ReminderRepository reminderRepository, MailSender mailSender, Clock clock) {
        this.reminderRepository = reminderRepository;
        this.mailSender = mailSender;
        this.clock = clock;
    }

    /** 定时入口：每天 09:00、12:00、15:00（Asia/Shanghai）。 */
    @Scheduled(cron = "0 0 9,12,15 * * *", zone = "Asia/Shanghai")
    public void runScheduledReminders() {
        if (!schedulingEnabled) {
            return;
        }
        ReminderRunResult result = sendDailyReminders(LocalDate.now(clock));
        log.info("reminder job date={} sent={} failed={} skipped={}",
                result.date(), result.sent(), result.failed(), result.skipped());
    }

    /**
     * C-17 演示按钮入口（BookingController 调用）：body 里的 date 是「今天」，不传就用当前日期。
     * 例：date=2026-11-30 会给 2026-12-01 入住的订单发提醒。
     */
    public Object sendDailyReminders(Map<String, Object> request) {
        Object raw = request == null ? null : request.get("date");
        LocalDate today;
        if (raw == null || raw.toString().isBlank()) {
            today = LocalDate.now(clock);
        } else {
            try {
                today = LocalDate.parse(raw.toString().trim());
            } catch (DateTimeParseException e) {
                throw new ApiException(ErrorCode.VALIDATION_ERROR, "date 必须是 yyyy-MM-dd 格式");
            }
        }
        return sendDailyReminders(today);
    }

    /** 真正的一轮提醒。synchronized：定时任务和演示按钮同时触发时不会给同一订单发两封。 */
    public synchronized ReminderRunResult sendDailyReminders(LocalDate today) {
        int sent = 0;
        int failed = 0;
        int skipped = 0;
        for (DueBooking booking : reminderRepository.findDueBookings(today.plusDays(1))) {
            if (reminderRepository.hasSent(booking.bookingId())
                    || reminderRepository.attemptCount(booking.bookingId()) >= MAX_ATTEMPTS) {
                skipped++;
                continue;
            }
            if (sendOne(booking, today)) {
                sent++;
            } else {
                failed++;
            }
        }
        return new ReminderRunResult(today.toString(), sent, failed, skipped);
    }

    /** 给一张订单发一次提醒并记结果。MailSender 抛异常也按失败记，不影响同一轮里的其他订单。 */
    boolean sendOne(DueBooking booking, LocalDate today) {
        MailTemplates.Mail mail = MailTemplates.reminder(booking.guestName(), booking.bookingNumber(),
                booking.roomType(), booking.checkIn(), booking.checkOut(), booking.roomCount());
        boolean accepted;
        try {
            accepted = mailSender.send(booking.guestEmail(), mail.subject(), mail.body());
        } catch (RuntimeException e) {
            log.warn("reminder mail threw for booking {}: {}", booking.bookingNumber(), e.getClass().getSimpleName());
            accepted = false;
        }
        reminderRepository.insertDelivery(booking.bookingId(), today,
                accepted ? ReminderDeliveryStatus.SENT : ReminderDeliveryStatus.FAILED, LocalDateTime.now(clock));
        return accepted;
    }
}
