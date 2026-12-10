package com.resort.shared;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.Optional;

/**
 * guest 表的读写（契约 §3 归属：Member 域）。
 *
 * 由来：成员 2 在开发阶段 B 为打通 C-09 下单链路先补了最小实现（findOrCreate / findById）。
 * 现按《成员1-Member开发与测试指南》§1.1 的方法表补上 insert，member 域正式接管；
 * findOrCreate 保留给 Booking 复用同一证件号的客人，注册流程走 insert。
 *
 * 主键由数据库 AUTO_INCREMENT 生成（schema），插入后经 getGeneratedKeys 取回并回写到对象。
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

    /**
     * 注册流程用：总是新建一行，主键由库生成后回写到参数对象，并返回该 id。
     * 与 findOrCreate 的区别是这里不做证件号去重——注册是明确的「新建账号」动作。
     */
    public int insert(Guest guest) {
        int id = insertRow(guest);
        guest.setGuestId(id);
        return id;
    }

    /** 同一证件号已存在就复用，避免每下一次单就堆一份 guest 行。 */
    public int findOrCreate(Guest guest) {
        Optional<Guest> existing = findByIdentityNumber(guest.getIdentityNumber());
        if (existing.isPresent()) {
            return existing.get().getGuestId();
        }
        int id = insertRow(guest);
        guest.setGuestId(id);
        return id;
    }

    private int insertRow(Guest guest) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO guest (name, identity_number, phone, email) VALUES (?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, guest.getName());
            ps.setString(2, guest.getIdentityNumber());
            ps.setString(3, guest.getPhone());
            ps.setString(4, guest.getEmail());
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("插入 guest 后未取回自增主键");
        }
        return key.intValue();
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
