package com.resort.admin;

import com.resort.shared.RoomAvailabilityStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.util.List;

/**
 * Admin 端点的请求体和返回值，逐条对应 api-contract.md §4.1（Owner：成员 3）。
 * 校验在 HTTP 边界（@Valid）完成，RoomService 只接收已通过校验的输入。金额一律整数元。
 */
public final class RoomDtos {

    private RoomDtos() {
    }

    /** C-08 改房态 / 价格：date、status、price 必填；confirmed 不传等于 false（第一次只检查冲突）。 */
    public record UpdateRoomRequest(
            @NotNull LocalDate date,
            @NotNull RoomAvailabilityStatus status,
            @Min(1) @Max(100000) Integer price,
            Boolean confirmed) {

        public boolean isConfirmed() {
            return Boolean.TRUE.equals(confirmed);
        }
    }

    public record UpdateRateRequest(@NotNull LocalDate date, @NotBlank String roomType,
                                    @NotNull @Min(1) @Max(100000) Integer price) {}

    /** C-19 管理员登录。 */
    public record StaffLoginRequest(@NotBlank String username, @NotBlank String password) {
    }

    /**
     * C-07 搜房结果的一行。price / memberPrice 是「一间房住满整个住宿期」的价格（逐晚相加），
     * memberPrice 恒为 90% 的金额（契约 §1.3：memberPrice 恒为金额）；appliedPrice 是当前访客实际适用的价格。
     */
    public record RoomOfferView(String roomType, int price, int memberPrice, int appliedPrice,
                                int available, int nights, int standardTotal, int memberTotal) {
    }

    /** C-08 返回：受影响订单号、这次是否已写库，以及确认后通知了几位客人。 */
    public record UpdateRoomResult(List<String> affectedBookings, boolean applied,
                                   int notified, int notifyFailed) {
    }

    /** C-22 管理页房态表的一格：某房某天。bookingNo 为空表示没人订。 */
    public record RoomDayView(int roomId, String roomNumber, String roomType, LocalDate date,
                              String status, Integer price, String bookingNo, String guestName,
                              LocalDate checkIn, LocalDate checkOut, String bookingStatus) {
    }
}
