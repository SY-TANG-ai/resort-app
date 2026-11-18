package com.resort.shared;

/**
 * 每房每天一行房态。status 取 RoomAvailabilityStatus 字面量。
 * 与 sql/schema.sql 对应。空壳阶段 Controller 返回 Map，本类不参与序列化；
 * P1 接 Repository / JPA 时按 DS v3.0 补注解，字段名与 api-contract.md §2 保持一致。
 */
public class RoomAvailability {

    private int roomId;
    private String stayDate;
    private String status;
    private int price;

    public RoomAvailability() {
    }

    public RoomAvailability(int roomId, String stayDate, String status, int price) {
        this.roomId = roomId;
        this.stayDate = stayDate;
        this.status = status;
        this.price = price;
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

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public int getPrice() {
        return price;
    }

    public void setPrice(int price) {
        this.price = price;
    }

}
