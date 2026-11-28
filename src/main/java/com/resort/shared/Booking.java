package com.resort.shared;

/**
 * 订单。日期用 ISO 8601 字符串，status 取 BookingStatus 字面量。
 * 与 sql/schema.sql 对应。空壳阶段 Controller 返回 Map，本类不参与序列化；
 * P1 接 Repository / JPA 时按 DS v3.0 补注解，字段名与 api-contract.md §2 保持一致。
 */
public class Booking {

    private int bookingId;
    private String bookingNumber;
    private int guestId;
    private String roomType;
    private String checkIn;
    private String checkOut;
    private int roomCount;
    private String source;
    private String specialRequests;
    private int total;
    private String status;
    private String createdAt;   // yyyy-MM-dd'T'HH:mm:ss，15 分钟未付自动取消用

    public Booking() {
    }

    public Booking(int bookingId, String bookingNumber, int guestId, String roomType, String checkIn, String checkOut, int roomCount, String source, String specialRequests, int total, String status, String createdAt) {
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

    public String getCheckIn() {
        return checkIn;
    }

    public void setCheckIn(String checkIn) {
        this.checkIn = checkIn;
    }

    public String getCheckOut() {
        return checkOut;
    }

    public void setCheckOut(String checkOut) {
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

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(String createdAt) {
        this.createdAt = createdAt;
    }
}
