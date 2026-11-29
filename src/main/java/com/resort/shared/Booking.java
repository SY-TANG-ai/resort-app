package com.resort.shared;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 订单。日期用 LocalDate、下单时间用 LocalDateTime（契约 §1.3：yyyy-MM-dd / ISO 8601，时区 Asia/Shanghai）。
 * status 用 BookingStatus；状态转换只允许 DS Fig 3 的三条：RESERVED → CHECKED_IN / CANCELLED、CHECKED_IN → CHECKED_OUT（FR-18）。
 * 字段名与 sql/schema.sql 的 booking 表、api-contract.md §2 一致。
 */
public class Booking {

    private int bookingId;
    private String bookingNumber;
    private int guestId;
    private String roomType;
    private LocalDate checkIn;
    private LocalDate checkOut;
    private int roomCount;
    private String source;
    private String specialRequests;
    private int total;
    private BookingStatus status;
    private LocalDateTime createdAt;   // 下单时间，15 分钟未付自动取消用（契约 §6.3）

    public Booking() {
    }

    public Booking(int bookingId, String bookingNumber, int guestId, String roomType, LocalDate checkIn,
                   LocalDate checkOut, int roomCount, String source, String specialRequests, int total,
                   BookingStatus status, LocalDateTime createdAt) {
        this.bookingId = bookingId;
        this.bookingNumber = bookingNumber;
        this.guestId = guestId;
        this.roomType = roomType;
        this.checkIn = checkIn;
        this.checkOut = checkOut;
        this.roomCount = roomCount;
        this.source = source;
        this.specialRequests = specialRequests;
        this.total = total;
        this.status = status;
        this.createdAt = createdAt;
    }

    /**
     * DS Fig 3 允许的订单状态迁移；其余组合（含自转换）一律拒绝。
     * CHECKED_OUT / CANCELLED 是终态。
     */
    public boolean canTransitionTo(BookingStatus target) {
        if (status == null || target == null) {
            return false;
        }
        switch (status) {
            case RESERVED:
                return target == BookingStatus.CHECKED_IN || target == BookingStatus.CANCELLED;
            case CHECKED_IN:
                return target == BookingStatus.CHECKED_OUT;
            default:   // CHECKED_OUT / CANCELLED
                return false;
        }
    }

    /**
     * 按 Fig 3 迁移；非法迁移抛 IllegalArgumentException（由 ApiExceptionHandler 转成 VALIDATION_ERROR / 400），
     * 且不改变当前状态。取消路径的 BOOKING_NOT_CANCELLABLE 由 BookingService.cancelBooking 负责。
     */
    public void transitionTo(BookingStatus target) {
        if (!canTransitionTo(target)) {
            throw new IllegalArgumentException("当前状态 " + status + " 不允许转换为 " + target);
        }
        this.status = target;
    }

    /**
     * 延住需要新增占用的房晚日期 = [原 checkOut, newCheckOut)。
     * 例如原退房 12-03、延到 12-05 → 只新增 12-03、12-04 两晚（原 [checkIn, checkOut) 已占用，不重复生成）。
     * 新退房日期不晚于当前退房日期（含相等）视为无效延住，拒绝。
     */
    public List<LocalDate> extensionNights(LocalDate newCheckOut) {
        if (newCheckOut == null) {
            throw new IllegalArgumentException("新退房日期不能为空");
        }
        if (!newCheckOut.isAfter(checkOut)) {
            throw new IllegalArgumentException("新退房日期必须晚于当前退房日期 " + checkOut);
        }
        List<LocalDate> nights = new ArrayList<LocalDate>();
        for (LocalDate day = checkOut; day.isBefore(newCheckOut); day = day.plusDays(1)) {
            nights.add(day);
        }
        return nights;
    }

    public int getBookingId() {
        return bookingId;
    }

    public void setBookingId(int bookingId) {
        this.bookingId = bookingId;
    }

    public String getBookingNumber() {
        return bookingNumber;
    }

    public void setBookingNumber(String bookingNumber) {
        this.bookingNumber = bookingNumber;
    }

    public int getGuestId() {
        return guestId;
    }

    public void setGuestId(int guestId) {
        this.guestId = guestId;
    }

    public String getRoomType() {
        return roomType;
    }

    public void setRoomType(String roomType) {
        this.roomType = roomType;
    }

    public LocalDate getCheckIn() {
        return checkIn;
    }

    public void setCheckIn(LocalDate checkIn) {
        this.checkIn = checkIn;
    }

    public LocalDate getCheckOut() {
        return checkOut;
    }

    public void setCheckOut(LocalDate checkOut) {
        this.checkOut = checkOut;
    }

    public int getRoomCount() {
        return roomCount;
    }

    public void setRoomCount(int roomCount) {
        this.roomCount = roomCount;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getSpecialRequests() {
        return specialRequests;
    }

    public void setSpecialRequests(String specialRequests) {
        this.specialRequests = specialRequests;
    }

    public int getTotal() {
        return total;
    }

    public void setTotal(int total) {
        this.total = total;
    }

    public BookingStatus getStatus() {
        return status;
    }

    public void setStatus(BookingStatus status) {
        this.status = status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
