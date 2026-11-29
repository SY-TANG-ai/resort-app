package com.resort.shared;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * ⚠ 越界补齐（非本人职责）：本文件按契约 §3 属 Member 域。成员 2 在开发阶段 B 为打通
 * BookingService.createBooking 的下单链路（C-09 要写 guest 行再拿 guest_id），只补齐最小可用实现。
 * 正式实现由 Member 域同学按《成员1-Member开发与测试指南》替换/扩展（如按会员注册流程写 guest）。
 * 此越界不记入开发日志（约定见成员 2 指南 §1）。
 */
@Repository
public class GuestRepository {

    private static final RowMapper<Guest> MAPPER = (rs, rowNum) -> new Guest(
            rs.getInt("guest_id"),
            rs.getString("name"),
            rs.getString("identity_number"),
            rs.getString("phone"),
            rs.getString("email"));

    private final JdbcTemplate jdbc;

    public GuestRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** schema 不用 AUTO_INCREMENT，主键由应用显式分配（与 BookingRepository 一致）。 */
    public int nextId() {
        Integer max = jdbc.queryForObject("SELECT COALESCE(MAX(guest_id), 0) FROM guest", Integer.class);
        return (max == null ? 0 : max) + 1;
    }

    /** 同一证件号已存在就复用，避免每下一次单就堆一份 guest 行。 */
    public int findOrCreate(Guest guest) {
        Optional<Guest> existing = findByIdentityNumber(guest.getIdentityNumber());
        if (existing.isPresent()) {
            return existing.get().getGuestId();
        }
        int id = nextId();
        guest.setGuestId(id);
        jdbc.update("INSERT INTO guest (guest_id, name, identity_number, phone, email) VALUES (?, ?, ?, ?, ?)",
                id, guest.getName(), guest.getIdentityNumber(), guest.getPhone(), guest.getEmail());
        return id;
    }

    public Optional<Guest> findByIdentityNumber(String identityNumber) {
        if (identityNumber == null) {
            return Optional.empty();
        }
        return jdbc.query("SELECT guest_id, name, identity_number, phone, email FROM guest WHERE identity_number = ?",
                MAPPER, identityNumber).stream().findFirst();
    }

    public Optional<Guest> findById(int guestId) {
        return jdbc.query("SELECT guest_id, name, identity_number, phone, email FROM guest WHERE guest_id = ?",
                MAPPER, guestId).stream().findFirst();
    }
}
