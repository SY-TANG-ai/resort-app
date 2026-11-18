package com.resort.shared;

/**
 * 房间。standardPrice 单位：元。
 * 与 sql/schema.sql 对应。空壳阶段 Controller 返回 Map，本类不参与序列化；
 * P1 接 Repository / JPA 时按 DS v3.0 补注解，字段名与 api-contract.md §2 保持一致。
 */
public class Room {

    private int roomId;
    private String roomNumber;
    private String roomType;
    private int capacity;
    private int standardPrice;

    public Room() {
    }

    public Room(int roomId, String roomNumber, String roomType, int capacity, int standardPrice) {
        this.roomId = roomId;
        this.roomNumber = roomNumber;
        this.roomType = roomType;
        this.capacity = capacity;
        this.standardPrice = standardPrice;
    }

    public int getRoomId() {
        return roomId;
    }

    public void setRoomId(int roomId) {
        this.roomId = roomId;
    }

    public String getRoomNumber() {
        return roomNumber;
    }

    public void setRoomNumber(String roomNumber) {
        this.roomNumber = roomNumber;
    }

    public String getRoomType() {
        return roomType;
    }

    public void setRoomType(String roomType) {
        this.roomType = roomType;
    }

    public int getCapacity() {
        return capacity;
    }

    public void setCapacity(int capacity) {
        this.capacity = capacity;
    }

    public int getStandardPrice() {
        return standardPrice;
    }

    public void setStandardPrice(int standardPrice) {
        this.standardPrice = standardPrice;
    }

}
