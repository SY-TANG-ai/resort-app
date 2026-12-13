package com.resort.account;

import com.resort.adapter.MailSender;
import com.resort.shared.ApiException;
import com.resort.shared.ErrorCode;
import com.resort.shared.Guest;
import com.resort.shared.GuestRepository;
import com.resort.shared.Member;
import com.resort.shared.MemberRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;
import java.util.Optional;

@Service
public class AccountService {
    record Account(int id, String email, String hash, boolean verified, Integer memberId) {}
    public record Profile(int accountId, String email, Integer memberId, boolean active, String expiryDate) {}

    private final JdbcTemplate jdbc;
    private final MemberRepository members;
    private final GuestRepository guests;
    private final MailSender mail;
    private final Clock clock;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();
    private final SecureRandom random = new SecureRandom();

    /** 同一个验证码最多输错几次。6 位数字只有 100 万种，不限次数就能被脚本暴力试出来。 */
    static final int MAX_CODE_FAILURES = 5;

    /**
     * 每个「账号 + 用途」当前验证码已经输错的次数。放在内存里而不是数据库：
     * verify / reset 失败时整个事务会回滚，写进数据库的计数也会被一起撤销。
     * 应用重启会清零，但验证码本身 30 分钟就过期，影响很小。
     */
    private final Map<String, Integer> codeFailures = new ConcurrentHashMap<>();

    public AccountService(JdbcTemplate jdbc, MemberRepository members, GuestRepository guests, MailSender mail, Clock clock) {
        this.jdbc = jdbc;
        this.members = members;
        this.guests = guests;
        this.mail = mail;
        this.clock = clock;
    }

    @Transactional
    public void register(String address, String password) {
        String email = email(address);
        String hash = passwordHash(password);
        if (members.existsByEmail(email)) throw new ApiException(ErrorCode.DUPLICATE_EMAIL);
        var existing = find("email", email, true);
        if (existing.isPresent() && existing.get().verified()) throw new ApiException(ErrorCode.DUPLICATE_EMAIL);
        if (existing.isEmpty()) {
            jdbc.update("INSERT INTO account (email, password_hash) VALUES (?, ?)", email, hash);
        } else {
            jdbc.update("UPDATE account SET password_hash = ? WHERE account_id = ?", hash, existing.get().id());
        }
        sendCode(find("email", email, true).orElseThrow(), "VERIFY");
    }

    @Transactional
    public void verify(String address, String code) {
        Account account = requireToken(address, code, "VERIFY");
        jdbc.update("UPDATE account SET verified = TRUE WHERE account_id = ?", account.id());
    }

    @Transactional
    public Profile login(String address, String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) throw invalidCredentials();
        String email = email(address);
        var existing = find("email", email, true);
        if (existing.isEmpty()) {
            Member legacy = members.findByEmail(email).orElseThrow(AccountService::invalidCredentials);
            if (!passwords.matches(password, legacy.getPasswordHash())) throw invalidCredentials();
            jdbc.update("INSERT INTO account (email,password_hash,verified,member_id) VALUES (?,?,TRUE,?)",
                    email, legacy.getPasswordHash(), legacy.getGuestId());
            return profile(find("email", email, true).orElseThrow());
        }
        Account account = existing.get();
        if (!passwords.matches(password, account.hash())) throw invalidCredentials();
        if (!account.verified()) throw new ApiException(ErrorCode.EMAIL_NOT_VERIFIED);
        return profile(account);
    }

    public Profile profile(int id) {
        return profile(find("account_id", id, false).filter(Account::verified)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_LOGGED_IN)));
    }

    @Transactional
    public void requestReset(String address) {
        String email = email(address);
        var account = find("email", email, true);
        if (account.isEmpty()) {
            members.findByEmail(email).ifPresent(member -> jdbc.update(
                    "INSERT INTO account (email,password_hash,verified,member_id) VALUES (?,?,TRUE,?)",
                    email, member.getPasswordHash(), member.getGuestId()));
            account = find("email", email, true);
        }
        account.filter(Account::verified).ifPresent(value -> sendCode(value, "RESET"));
    }

    @Transactional
    public void reset(String address, String code, String password) {
        Account account = requireToken(address, code, "RESET");
        String hash = passwordHash(password);
        jdbc.update("UPDATE account SET password_hash = ? WHERE account_id = ?", hash, account.id());
        if (account.memberId() != null) members.updatePassword(account.memberId(), hash);
    }

    @Transactional
    public int membershipId(int accountId) {
        Account account = find("account_id", accountId, true).filter(Account::verified)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_LOGGED_IN));
        if (account.memberId() != null) return account.memberId();
        // The legacy membership/payment model uses a guest_id key.
        Guest holder = new Guest(0, account.email(), null, null, account.email());
        guests.insert(holder);
        members.insert(new Member(holder.getGuestId(), account.email(), account.hash(), 0, Member.STATUS_NONE, null));
        jdbc.update("UPDATE account SET member_id = ? WHERE account_id = ?", holder.getGuestId(), accountId);
        return holder.getGuestId();
    }

    private Profile profile(Account account) {
        Member member = account.memberId() == null ? null : members.findById(account.memberId()).orElse(null);
        return new Profile(account.id(), account.email(), account.memberId(),
                member != null && member.isActiveOn(java.time.LocalDate.now(clock)),
                member == null || member.getExpiryDate() == null ? null : member.getExpiryDate().toString());
    }

    private Optional<Account> find(String field, Object value, boolean lock) {
        String column = field.equals("email") ? "email" : "account_id";
        return jdbc.query("SELECT account_id,email,password_hash,verified,member_id FROM account WHERE "
                        + column + " = ?" + (lock ? " FOR UPDATE" : ""),
                (rs, n) -> new Account(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getBoolean(4),
                        rs.getObject(5, Integer.class)), value).stream().findFirst();
    }

    private void sendCode(Account account, String purpose) {
        // 6 位数字验证码（000000–999999），方便用户输入；配合 MAX_CODE_FAILURES 防止暴力猜测
        String code = String.format("%06d", random.nextInt(1_000_000));
        codeFailures.remove(failureKey(account.id(), purpose));
        jdbc.update("DELETE FROM account_token WHERE account_id = ? AND purpose = ?", account.id(), purpose);
        jdbc.update("INSERT INTO account_token VALUES (?, ?, ?, ?)", account.id(), purpose,
                digest(code), Timestamp.from(Instant.now(clock).plusSeconds(1800)));
        boolean sent = mail.send(account.email(), purpose.equals("VERIFY") ? "Verify your Holiday Resort account"
                : "Reset your Holiday Resort password", "Your Holiday Resort verification code: " + code + "\nIt expires in 30 minutes. If you did not request it, you can ignore this email.");
        if (!sent) throw new ApiException(ErrorCode.INTERNAL_ERROR);
    }

    private Account requireToken(String address, String code, String purpose) {
        Account account = find("email", email(address), true)
                .orElseThrow(() -> new ApiException(ErrorCode.INVALID_ACCOUNT_CODE));
        String key = failureKey(account.id(), purpose);
        if (codeFailures.getOrDefault(key, 0) >= MAX_CODE_FAILURES) {
            // 输错次数用完：即使这次输对了也不接受，必须重新获取验证码
            throw new ApiException(ErrorCode.INVALID_ACCOUNT_CODE, "验证码错误次数过多，已失效。请重新获取验证码。");
        }
        int deleted = jdbc.update("DELETE FROM account_token WHERE account_id = ? AND purpose = ? "
                        + "AND token_hash = ? AND expires_at > ?", account.id(), purpose, digest(code.strip()),
                Timestamp.from(Instant.now(clock)));
        if (deleted != 1) {
            codeFailures.merge(key, 1, Integer::sum);
            throw new ApiException(ErrorCode.INVALID_ACCOUNT_CODE);
        }
        codeFailures.remove(key);
        return account;
    }

    private static String failureKey(int accountId, String purpose) {
        return accountId + "|" + purpose;
    }

    private static String digest(String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private String passwordHash(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) throw new ApiException(ErrorCode.VALIDATION_ERROR);
        return passwords.encode(password);
    }

    private static String email(String value) { return value.strip().toLowerCase(Locale.ROOT); }
    private static ApiException invalidCredentials() { return new ApiException(ErrorCode.INVALID_CREDENTIALS); }
}
