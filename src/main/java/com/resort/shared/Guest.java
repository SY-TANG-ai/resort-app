package com.resort.shared;

/**
 * 客人身份信息，对应 FR-02 的姓名 / 证件 / 电话 / 特殊要求。
 * 与 sql/schema.sql 对应。空壳阶段 Controller 返回 Map，本类不参与序列化；
 * P1 接 Repository / JPA 时按 DS v3.0 补注解，字段名与 api-contract.md §2 保持一致。
 */
public class Guest {

    private int guestId;
    private String name;
    private String identityNumber;
    private String phone;
    private String email;

    public Guest() {
    }

    public Guest(int guestId, String name, String identityNumber, String phone, String email) {
        this.guestId = guestId;
        this.name = name;
        this.identityNumber = identityNumber;
        this.phone = phone;
        this.email = email;
    }

    public int getGuestId() {
        return guestId;
    }

    public void setGuestId(int guestId) {
        this.guestId = guestId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getIdentityNumber() {
        return identityNumber;
    }

    public void setIdentityNumber(String identityNumber) {
        this.identityNumber = identityNumber;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

}
