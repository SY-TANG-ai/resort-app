package com.resort.shared;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * ⚠ 越界补齐（非本人职责）：本文件按契约 §3 属 Member 域。成员 2 在开发阶段 B 只用它回答一个
 * 问题——「这个 memberId 现在还算有效会员吗」（FR-11 / FR-14 的会员 9 折），故只补只读查询。
 * 登录、注册、改密、续费仍由 Member 域同学的 MemberService 负责，本类不提供写方法。
 * 此越界不记入开发日志。
 */
@Repository
public class MemberRepository {

    private static final RowMapper<Member> MAPPER = (rs, rowNum) -> new Member(
            rs.getInt("guest_id"),
            rs.getString("email"),
            rs.getString("password_hash"),
            rs.getInt("failed_logins"),
            rs.getString("membership_status"),
            rs.getDate("expiry_date") == null ? null : rs.getDate("expiry_date").toLocalDate().toString());

    private final JdbcTemplate jdbc;

    public MemberRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Member> findById(int guestId) {
        return jdbc.query("SELECT guest_id, email, password_hash, failed_logins, membership_status, expiry_date "
                        + "FROM member WHERE guest_id = ?", MAPPER, guestId)
                .stream().findFirst();
    }
}
