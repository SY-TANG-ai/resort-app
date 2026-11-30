package com.resort.booking;

import com.resort.adapter.MailSender;
import com.resort.booking.ReminderService.ReminderRunResult;
import com.resort.shared.ApiException;
import com.resort.shared.ErrorCode;
import com.resort.shared.ReminderDeliveryStatus;
import com.resort.shared.ReminderRepository;
import com.resort.shared.ReminderRepository.DueBooking;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ReminderService 的单元测试（测试阶段 1 / 3，FR-04、DS-RUN-05）。
 * 固定 Clock「今天」= 2026-11-30，所以该提醒的是 2026-12-01 入住的订单。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ReminderServiceTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-30T01:00:00Z"), ZONE);   // 09:00 上海
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 30);
    private static final LocalDate TOMORROW = LocalDate.of(2026, 12, 1);

    @Mock
    private ReminderRepository repository;
    @Mock
    private MailSender mailSender;

    private ReminderService service;

    @BeforeEach
    void setUp() {
        service = new ReminderService(repository, mailSender, CLOCK);
    }

    private static DueBooking due(int id, String email) {
        return new DueBooking(id, "R2026120100" + id, "客人" + id, email, "Deluxe", TOMORROW, TOMORROW.plusDays(2), 1);
    }

    @Test
    @DisplayName("FR-04：只查询「明天入住」的订单，每单发一封，成功记 SENT")
    void sendsOneMailPerDueBookingAndRecordsSent() {
        when(repository.findDueBookings(TOMORROW)).thenReturn(List.of(due(1, "a@example.com"), due(2, "b@example.com")));
        when(mailSender.send(anyString(), anyString(), anyString())).thenReturn(true);

        ReminderRunResult result = service.sendDailyReminders(TODAY);

        assertEquals(2, result.sent());
        assertEquals(0, result.failed());
        assertEquals("2026-11-30", result.date());
        verify(repository).findDueBookings(TOMORROW);
        verify(mailSender).send(eq("a@example.com"), contains("R20261201001"), contains("2026-12-01"));
        verify(repository).insertDelivery(eq(1), eq(TODAY), eq(ReminderDeliveryStatus.SENT), any(LocalDateTime.class));
        verify(repository).insertDelivery(eq(2), eq(TODAY), eq(ReminderDeliveryStatus.SENT), any(LocalDateTime.class));
    }

    @Test
    @DisplayName("FR-04：没有明天入住的订单（非次日）→ 不发信")
    void nothingDueSendsNothing() {
        when(repository.findDueBookings(TOMORROW)).thenReturn(List.of());

        ReminderRunResult result = service.sendDailyReminders(TODAY);

        assertEquals(0, result.sent());
        verify(mailSender, never()).send(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("DS-RUN-05：已有 SENT 记录 → 跳过，重复运行不重复发信")
    void alreadySentIsSkipped() {
        when(repository.findDueBookings(TOMORROW)).thenReturn(List.of(due(1, "a@example.com")));
        when(repository.hasSent(1)).thenReturn(true);

        ReminderRunResult result = service.sendDailyReminders(TODAY);

        assertEquals(1, result.skipped());
        verify(mailSender, never()).send(anyString(), anyString(), anyString());
        verify(repository, never()).insertDelivery(anyInt(), any(), any(), any());
    }

    @ParameterizedTest(name = "已失败 {0} 次 → 本轮发信 {1} 次")
    @CsvSource({"0, 1", "1, 1", "2, 1", "3, 0", "4, 0"})
    @DisplayName("DS-RUN-05：FAILED 0/1/2 次还会再试，满 3 次后不再调用 MailSender")
    void failedAttemptsAreCappedAtThree(int previousAttempts, int expectedSends) {
        when(repository.findDueBookings(TOMORROW)).thenReturn(List.of(due(1, "a@example.com")));
        when(repository.hasSent(1)).thenReturn(false);
        when(repository.attemptCount(1)).thenReturn(previousAttempts);
        when(mailSender.send(anyString(), anyString(), anyString())).thenReturn(false);

        service.sendDailyReminders(TODAY);

        verify(mailSender, times(expectedSends)).send(anyString(), anyString(), anyString());
        verify(repository, times(expectedSends)).insertDelivery(eq(1), eq(TODAY), eq(ReminderDeliveryStatus.FAILED), any());
    }

    @Test
    @DisplayName("DS-RUN-05：发送失败记 FAILED；MailSender 抛异常也记 FAILED，同一轮其他订单照常发")
    void failuresAreRecordedAndDoNotStopTheRun() {
        when(repository.findDueBookings(TOMORROW)).thenReturn(List.of(
                due(1, "fail@example.com"), due(2, "boom@example.com"), due(3, "ok@example.com")));
        when(mailSender.send(eq("fail@example.com"), anyString(), anyString())).thenReturn(false);
        when(mailSender.send(eq("boom@example.com"), anyString(), anyString())).thenThrow(new IllegalStateException("x"));
        when(mailSender.send(eq("ok@example.com"), anyString(), anyString())).thenReturn(true);

        ReminderRunResult result = service.sendDailyReminders(TODAY);

        assertEquals(1, result.sent());
        assertEquals(2, result.failed());
        verify(repository).insertDelivery(eq(1), eq(TODAY), eq(ReminderDeliveryStatus.FAILED), any());
        verify(repository).insertDelivery(eq(2), eq(TODAY), eq(ReminderDeliveryStatus.FAILED), any());
        verify(repository).insertDelivery(eq(3), eq(TODAY), eq(ReminderDeliveryStatus.SENT), any());
    }

    @Test
    @DisplayName("C-17：演示按钮的 date 参数就是「今天」；不传时用 Clock 的今天；格式错返回 VALIDATION_ERROR")
    void manualEntryUsesSameRule() {
        when(repository.findDueBookings(any())).thenReturn(List.of());

        assertEquals("2026-12-05", ((ReminderRunResult) service.sendDailyReminders(Map.<String, Object>of("date", "2026-12-05"))).date());
        verify(repository).findDueBookings(LocalDate.of(2026, 12, 6));

        assertEquals("2026-11-30", ((ReminderRunResult) service.sendDailyReminders((Map<String, Object>) null)).date());

        ApiException e = assertThrows(ApiException.class,
                () -> service.sendDailyReminders(Map.<String, Object>of("date", "12/05/2026")));
        assertEquals(ErrorCode.VALIDATION_ERROR, e.getCode());
    }
}
