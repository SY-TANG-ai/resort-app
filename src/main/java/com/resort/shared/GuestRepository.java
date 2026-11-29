package com.resort.shared;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * guest 表的读写（契约 §3 归属：Member 域）。
 *
 * 由来：成员 2 在开发阶段 B 为打通 C-09 下单链路先补了最小实现（findOrCreate / findById）。
 * 现按《成员1-Member开发与测试指南》§1.1 的方法表补上 insert，member 域正式接管；
 * findOrCreate 保留给 Booking 复用同一证件号的客人，注册流程走 insert。
 *
 * 主键由应用显式分配（schema 不用 AUTO_INCREMENT），与 BookingRepository 一致。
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

    /**
     * 注册流程用：总是新建一行并分配主键，把分配的 id 回写到参数对象上。
     * 与 findOrCreate 的区别是这里不做证件号去重——注册是明确的「新建账号」动作。
     */
    public void insert(Guest guest) {
        int id = nextId();
        guest.setGuestId(id);
        jdbc.update("INSERT INTO guest (guest_id, name, identity_number, phone, email) VALUES (?, ?, ?, ?, ?)",
                id, guest.getName(), guest.getIdentityNumber(), guest.getPhone(), guest.getEmail());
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
