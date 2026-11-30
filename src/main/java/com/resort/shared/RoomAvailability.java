package com.resort.shared;

import java.time.LocalDate;

/**
 * 某间房某一天的房态和价格（room_availability 表，每房每天一行）。Owner：成员 3。
 * status 只有 AVAILABLE / BLOCKED，由管理员设置（FR-16）；「被订走」不记在这里，只看 booking_night。
 * price 单位：元，整数；这一天的价格覆盖 room.standard_price。
 */
public class RoomAvailability {

    private final int roomId;
    private final LocalDate stayDate;
    private final RoomAvailabilityStatus status;
    private final int price;

    public RoomAvailability(int roomId, LocalDate stayDate, RoomAvailabilityStatus status, int price) {
        this.roomId = roomId;
        this.stayDate = stayDate;
        this.status = status;
        this.price = price;
    }

    public int getRoomId() {
        return roomId;
    }

    public LocalDate getStayDate() {
        return stayDate;
    }

    public RoomAvailabilityStatus getStatus() {
        return status;
    }

    public int getPrice() {
        return price;
    }

    public boolean isSellable() {
        return status == RoomAvailabilityStatus.AVAILABLE;
    }
}
