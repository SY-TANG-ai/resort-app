package com.resort.shared;

import java.time.LocalDate;

/**
 * 房晚占用。UNIQUE(room_id, stay_date) 是 NFR-04 防超售的落点。
 * stayDate 用 LocalDate（契约 §1.3）；字段名与 sql/schema.sql 的 booking_night 表一致。
 */
public class BookingNight {

    private int bookingId;
    private int roomId;
    private LocalDate stayDate;

    public BookingNight() {
    }

    public BookingNight(int bookingId, int roomId, LocalDate stayDate) {
        this.bookingId = bookingId;
        this.roomId = roomId;
        this.stayDate = stayDate;
    }

    public int getBookingId() {
        return bookingId;
    }

    public void setBookingId(int bookingId) {
        this.bookingId = bookingId;
    }

    public int getRoomId() {
        return roomId;
    }

    public void setRoomId(int roomId) {
        this.roomId = roomId;
    }

    public LocalDate getStayDate() {
        return stayDate;
    }

    public void setStayDate(LocalDate stayDate) {
        this.stayDate = stayDate;
    }
}
