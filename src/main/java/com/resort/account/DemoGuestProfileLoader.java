package com.resort.account;

import com.resort.account.GuestProfileRepository.Details;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("demo")
class DemoGuestProfileLoader implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final GuestProfileRepository profiles;

    DemoGuestProfileLoader(JdbcTemplate jdbc, GuestProfileRepository profiles) {
        this.jdbc = jdbc;
        this.profiles = profiles;
    }

    private record GuestLink(int accountId, Details details) {}

    @Override
    @Transactional
    public void run(ApplicationArguments arguments) {
        var guests = jdbc.query("""
                SELECT DISTINCT ab.account_id, g.name, g.identity_number, g.phone, g.email
                FROM account_booking ab
                JOIN booking b ON b.booking_id = ab.booking_id
                JOIN guest g ON g.guest_id = b.guest_id
                """, (rs, row) -> new GuestLink(rs.getInt("account_id"), new Details(rs.getString("name"),
                rs.getString("identity_number"), rs.getString("phone"), rs.getString("email"))));
        for (GuestLink guest : guests) {
            boolean saved = profiles.list(guest.accountId()).stream()
                    .anyMatch(profile -> profile.details().identityNumber().equals(guest.details().identityNumber()));
            if (!saved) {
                profiles.create(guest.accountId(), guest.details());
            }
        }
    }
}
