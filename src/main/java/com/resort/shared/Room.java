package com.resort.shared;

/**
 * 房间（room 表）。Owner：成员 3。standardPrice 单位：元，整数；
 * 某一天的实际售价以 room_availability.price 为准。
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
