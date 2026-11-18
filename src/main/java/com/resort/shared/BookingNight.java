package com.resort.shared;

/**
 * 房晚占用。UNIQUE(room_id, stay_date) 是 NFR-04 防超售的落点。
 * 与 sql/schema.sql 对应。空壳阶段 Controller 返回 Map，本类不参与序列化；
 * P1 接 Repository / JPA 时按 DS v3.0 补注解，字段名与 api-contract.md §2 保持一致。
 */
public class BookingNight {

    private int bookingId;
    private int roomId;
    private String stayDate;

    public BookingNight() {
    }

    public BookingNight(int bookingId, int roomId, String stayDate) {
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

    public String getStayDate() {
        return stayDate;
    }

    public void setStayDate(String stayDate) {
        this.stayDate = stayDate;
    }

}
