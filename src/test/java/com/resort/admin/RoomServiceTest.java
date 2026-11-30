package com.resort.admin;

import com.resort.adapter.MailSender;
import com.resort.adapter.PmsInterface;
import com.resort.admin.RoomDtos.RoomOfferView;
import com.resort.admin.RoomDtos.UpdateRoomResult;
import com.resort.admin.RoomRepository.Conflict;
import com.resort.admin.RoomRepository.RoomOffer;
import com.resort.shared.ApiException;
import com.resort.shared.ErrorCode;
import com.resort.shared.Member;
import com.resort.shared.MemberRepository;
import com.resort.shared.Room;
import com.resort.shared.RoomAvailabilityStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * RoomService 的单元测试（测试阶段 1 / 3）：Repository、MailSender、PMS 全部用 Mockito，时间用固定 Clock，
 * 不启动 Spring，错误能直接定位到一条规则。
 */
@ExtendWith(MockitoExtension.class)
class RoomServiceTest {

    /** 固定「今天」= 2026-11-29（Asia/Shanghai）。 */
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-29T02:00:00Z"), ZONE);
    private static final LocalDate D1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate D3 = LocalDate.of(2026, 12, 3);

    @Mock
    private RoomRepository roomRepository;
    @Mock
    private MemberRepository memberRepository;
    @Mock
    private MailSender mailSender;
    @Mock
    private PmsInterface pmsInterface;

    private RoomService service;

    @BeforeEach
    void setUp() {
        service = new RoomService(roomRepository, memberRepository, mailSender, pmsInterface, CLOCK);
    }

    private static Member member(int id, LocalDate expiry) {
        return new Member(id, "m" + id + "@example.com", "$2a$10$hash", 0, Member.STATUS_ACTIVE, expiry);
    }

    private static Conflict conflict(String bookingNo, String email) {
        return new Conflict(bookingNo, "客人" + bookingNo, email, D1, D3);
    }

    // ------------------------------------------------------------------ 搜房

    @Test
    @DisplayName("FR-01：间数不够的房型不出现，价格逐晚相加")
    void searchKeepsOnlyRoomTypesWithEnoughRoomsAndAddsUpNightlyPrices() {
        when(roomRepository.searchOffers(D1, D3)).thenReturn(List.of(
                new RoomOffer("Deluxe", 1, List.of(800, 1000)),
                new RoomOffer("Suite", 3, List.of(1200, 1200))));

        List<RoomOfferView> offers = service.searchRooms(D1, D3, 2, null);

        assertEquals(1, offers.size(), "Deluxe 只剩 1 间，订 2 间时不展示");
        RoomOfferView suite = offers.get(0);
        assertEquals("Suite", suite.roomType());
        assertEquals(2400, suite.price());
        assertEquals(2160, suite.memberPrice());
        assertEquals(3, suite.available());
        assertEquals(2, suite.nights());
    }

    @Test
    @DisplayName("FR-11：没登录时 appliedPrice = 原价，memberPrice 仍是 90% 的金额（并排展示）")
    void anonymousGuestPaysStandardPrice() {
        when(roomRepository.searchOffers(D1, D3)).thenReturn(List.of(new RoomOffer("Deluxe", 2, List.of(805, 805))));

        RoomOfferView offer = service.searchRooms(D1, D3, 1, null).get(0);

        assertEquals(1610, offer.price());
        assertEquals(1449, offer.memberPrice(), "折扣在总价上只打一次：1610 × 0.9 = 1449，而不是 725 + 725");
        assertEquals(1610, offer.appliedPrice());
        verifyNoInteractions(memberRepository);
    }

    @Test
    @DisplayName("FR-11：会员资格今天有效 → appliedPrice = 会员价")
    void activeMemberGetsMemberPrice() {
        when(roomRepository.searchOffers(D1, D3)).thenReturn(List.of(new RoomOffer("Deluxe", 2, List.of(800, 800))));
        when(memberRepository.findById(7)).thenReturn(Optional.of(member(7, LocalDate.of(2027, 1, 1))));

        assertEquals(1440, service.searchRooms(D1, D3, 1, 7).get(0).appliedPrice());
    }

    @Test
    @DisplayName("FR-14：会员已过期（到期日是昨天）→ 按原价")
    void expiredMemberPaysStandardPrice() {
        when(roomRepository.searchOffers(D1, D3)).thenReturn(List.of(new RoomOffer("Deluxe", 2, List.of(800, 800))));
        when(memberRepository.findById(7)).thenReturn(Optional.of(member(7, LocalDate.of(2026, 11, 28))));

        assertEquals(1600, service.searchRooms(D1, D3, 1, 7).get(0).appliedPrice());
    }

    @Test
    @DisplayName("FR-01：没有可订房型时返回空列表（S2），不是错误")
    void noOfferIsEmptyList() {
        when(roomRepository.searchOffers(D1, D3)).thenReturn(List.of());
        assertTrue(service.searchRooms(D1, D3, 1, null).isEmpty());
    }

    @Test
    @DisplayName("FR-01：退房不晚于入住、房间数 0、超过 60 晚都返回 VALIDATION_ERROR")
    void searchRejectsInvalidInput() {
        assertEquals(ErrorCode.VALIDATION_ERROR,
                assertThrows(ApiException.class, () -> service.searchRooms(D3, D1, 1, null)).getCode());
        assertEquals(ErrorCode.VALIDATION_ERROR,
                assertThrows(ApiException.class, () -> service.searchRooms(D1, D1, 1, null)).getCode());
        assertEquals(ErrorCode.VALIDATION_ERROR,
                assertThrows(ApiException.class, () -> service.searchRooms(D1, D3, 0, null)).getCode());
        assertEquals(ErrorCode.VALIDATION_ERROR,
                assertThrows(ApiException.class, () -> service.searchRooms(D1, D1.plusDays(61), 1, null)).getCode());
        verifyNoInteractions(roomRepository);
    }

    // ------------------------------------------------------------------ 改房态

    private void givenRoom(int roomId) {
        when(roomRepository.findRoom(roomId)).thenReturn(Optional.of(new Room(roomId, "D-10" + roomId, "Deluxe", 2, 800)));
    }

    @Test
    @DisplayName("FR-16：没有冲突时直接写库，不发通知，推送 PMS")
    void noConflictWritesImmediately() {
        givenRoom(1);
        when(roomRepository.findConflicts(1, D1)).thenReturn(List.of());

        UpdateRoomResult result = service.updateRoom(1, D1, RoomAvailabilityStatus.BLOCKED, 800, false);

        assertTrue(result.applied());
        assertTrue(result.affectedBookings().isEmpty());
        verify(roomRepository, times(1)).upsertAvailability(1, D1, RoomAvailabilityStatus.BLOCKED, 800);
        verifyNoInteractions(mailSender);
        verify(pmsInterface).pushRoomChange(1, D1, "BLOCKED", 800);
    }

    @Test
    @DisplayName("FR-19：第一次 confirmed=false 只返回受影响编号，不写库、不发信、不推 PMS")
    void firstCallReturnsConflictsOnly() {
        givenRoom(1);
        when(roomRepository.findConflicts(1, D1)).thenReturn(List.of(
                conflict("R20261201001", "a@example.com"), conflict("R20261201002", "b@example.com")));

        UpdateRoomResult result = service.updateRoom(1, D1, RoomAvailabilityStatus.BLOCKED, 800, false);

        assertFalse(result.applied());
        assertEquals(List.of("R20261201001", "R20261201002"), result.affectedBookings());
        verify(roomRepository, never()).upsertAvailability(anyInt(), any(), any(), anyInt());
        verifyNoInteractions(mailSender, pmsInterface);
    }

    @Test
    @DisplayName("FR-19 / FR-07：confirmed=true 才写库（只写一次），每位受影响客人各收到一封通知")
    void confirmedCallWritesOnceAndNotifiesEachGuest() {
        givenRoom(1);
        when(roomRepository.findConflicts(1, D1)).thenReturn(List.of(
                conflict("R20261201001", "a@example.com"), conflict("R20261201002", "b@example.com")));
        when(mailSender.send(anyString(), anyString(), anyString())).thenReturn(true);

        UpdateRoomResult result = service.updateRoom(1, D1, RoomAvailabilityStatus.BLOCKED, 800, true);

        assertTrue(result.applied());
        assertEquals(2, result.notified());
        assertEquals(0, result.notifyFailed());
        verify(roomRepository, times(1)).upsertAvailability(1, D1, RoomAvailabilityStatus.BLOCKED, 800);
        verify(mailSender, times(1)).send(eq("a@example.com"), contains("R20261201001"), anyString());
        verify(mailSender, times(1)).send(eq("b@example.com"), contains("R20261201002"), anyString());
        verify(pmsInterface).pushRoomChange(1, D1, "BLOCKED", 800);
    }

    @Test
    @DisplayName("FR-07：某封通知发送失败时记入 notifyFailed，房态仍然生效")
    void notificationFailureIsCountedButChangeStays() {
        givenRoom(1);
        when(roomRepository.findConflicts(1, D1)).thenReturn(List.of(
                conflict("R1", "ok@example.com"), conflict("R2", "fail@example.com")));
        when(mailSender.send(eq("ok@example.com"), anyString(), anyString())).thenReturn(true);
        when(mailSender.send(eq("fail@example.com"), anyString(), anyString())).thenReturn(false);

        UpdateRoomResult result = service.updateRoom(1, D1, RoomAvailabilityStatus.BLOCKED, 800, true);

        assertTrue(result.applied());
        assertEquals(1, result.notified());
        assertEquals(1, result.notifyFailed());
    }

    @Test
    @DisplayName("FR-16：改成 AVAILABLE / 只改价格不检查冲突，也不通知客人")
    void makingRoomAvailableNeverConflicts() {
        givenRoom(1);

        UpdateRoomResult result = service.updateRoom(1, D1, RoomAvailabilityStatus.AVAILABLE, 999, false);

        assertTrue(result.applied());
        verify(roomRepository, never()).findConflicts(anyInt(), any());
        verify(roomRepository).upsertAvailability(1, D1, RoomAvailabilityStatus.AVAILABLE, 999);
        verifyNoInteractions(mailSender);
    }

    @Test
    @DisplayName("NFR-06：PMS 推送失败不影响房态更新")
    void pmsFailureDoesNotBreakUpdate() {
        givenRoom(1);
        doThrow(new IllegalStateException("PMS down")).when(pmsInterface)
                .pushRoomChange(anyInt(), any(), anyString(), anyInt());

        UpdateRoomResult result = service.updateRoom(1, D1, RoomAvailabilityStatus.AVAILABLE, 800, false);

        assertTrue(result.applied());
        verify(roomRepository).upsertAvailability(1, D1, RoomAvailabilityStatus.AVAILABLE, 800);
    }

    @Test
    @DisplayName("FR-16：房间不存在、改今天以前的日期都拒绝，且不写库")
    void unknownRoomOrPastDateIsRejected() {
        when(roomRepository.findRoom(99)).thenReturn(Optional.empty());
        assertEquals(ErrorCode.VALIDATION_ERROR, assertThrows(ApiException.class,
                () -> service.updateRoom(99, D1, RoomAvailabilityStatus.BLOCKED, 800, true)).getCode());

        givenRoom(1);
        assertEquals(ErrorCode.VALIDATION_ERROR, assertThrows(ApiException.class,
                () -> service.updateRoom(1, LocalDate.of(2026, 11, 28), RoomAvailabilityStatus.BLOCKED, 800, true)).getCode());
        verify(roomRepository, never()).upsertAvailability(anyInt(), any(), any(), anyInt());
    }

    @Test
    @DisplayName("FR-16：今天的房态可以改（边界）")
    void todayCanBeUpdated() {
        givenRoom(1);
        assertTrue(service.updateRoom(1, LocalDate.of(2026, 11, 29), RoomAvailabilityStatus.AVAILABLE, 800, false).applied());
    }

    @Test
    @DisplayName("管理页房态表：最多 31 天，结束早于开始拒绝")
    void roomGridRejectsBadRange() {
        assertThrows(ApiException.class, () -> service.listRoomDays(D3, D1));
        assertThrows(ApiException.class, () -> service.listRoomDays(D1, D1.plusDays(31)));
    }
}
