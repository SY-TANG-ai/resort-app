package com.resort.booking;

import com.resort.shared.FieldPatterns;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;
import jakarta.validation.Valid;

/**
 * Booking 端点的请求体，逐条对应 api-contract.md §4.1。
 * 校验在 HTTP 边界（@Valid）完成，Service 只接收已通过校验的输入。
 * 金额用 Double：契约 §4.1 说明订房/会员费的 amount 与 Q6 的 double 对应，单位「元」。
 */
public final class BookingDtos {

    private BookingDtos() {
    }

    /**
     * C-09 下单（契约 §4.1：specialRequests 以外全部必填）。
     * @Size 上限对齐数据库列宽（schema.sql：guest 80/40/30/120、booking.special_requests 500）：
     * 超长文本在 HTTP 边界就返回 400 VALIDATION_ERROR，而不是落到数据库报 500（TC-ADD-02）。
     */
    public record CreateBookingRequest(
            @NotBlank @Size(max = 80) String name,
            @NotBlank @Size(max = 40)
            @Pattern(regexp = FieldPatterns.IDENTITY_NUMBER,
                    message = "证件号格式不正确：只能是 4-40 位字母、数字或连字符")
            String identityNumber,
            @NotBlank @Size(max = 30)
            @Pattern(regexp = FieldPatterns.PHONE,
                    message = "手机号格式不正确：应为 11 位中国大陆手机号")
            String phone,
            @NotBlank @Size(max = 120) String email,
            @Size(max = 40) String roomType,
            @NotNull LocalDate checkIn,
            @NotNull LocalDate checkOut,
            @Min(value = 1, message = "房间数至少为 1") Integer roomCount,
            @Size(max = 500) String specialRequests,
            @Size(max = 100) List<@NotNull @Valid RoomSelection> selections,
            @Min(0) Integer expectedTotal) {
        public CreateBookingRequest(String name, String identityNumber, String phone, String email,
                                    String roomType, LocalDate checkIn, LocalDate checkOut, int roomCount,
                                    String specialRequests) {
            this(name, identityNumber, phone, email, roomType, checkIn, checkOut, roomCount, specialRequests, null, null);
        }
    }

    public record RoomSelection(@NotBlank @Size(max = 40) String roomType,
                                @Min(1) @jakarta.validation.constraints.Max(1000) int roomCount) {}

    public record QuoteRequest(@NotNull LocalDate checkIn, @NotNull LocalDate checkOut,
                               @NotNull @Size(min = 1, max = 100) List<@NotNull @Valid RoomSelection> selections) {
    }

    /** C-11 取消：body 只带证件号。 */

    public record CancelRequest(@NotBlank String identityNumber) {
    }

    /** C-13 改状态：status 取 BookingStatus 字面量，非法字面量由 Service 转成业务错误。 */
    public record UpdateStatusRequest(@NotBlank String status) {
    }

    /** C-14 付款：方法名用契约的字面量 method（只能是 Alipay）。 */
    public record ConfirmPaymentRequest(
            @NotBlank String bookingNo,
            @NotBlank String method,
            @NotNull Double amount) {
    }

    /** 延住：只提交新的退房日期，新增房晚由 Booking.extensionNights 推出来。 */
    public record ExtendStayRequest(@NotNull LocalDate newCheckOut) {
    }

    /** C-16 全额退款。amount 仅兼容旧客户端。 */
    public record RefundRequest(
            Integer amount,
            @NotBlank String reason) {
    }
}
