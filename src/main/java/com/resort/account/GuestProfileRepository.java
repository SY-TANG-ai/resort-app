package com.resort.account;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resort.shared.FieldPatterns;
import com.resort.shared.PersonalDataCrypto;
import com.resort.shared.PersonalDataCryptoKeys;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public class GuestProfileRepository {
    private static final String KEY_VERSION = "v1";

    public record Details(@NotBlank @Size(max = 80) String name,
                          @NotBlank @Size(max = 40)
                          @Pattern(regexp = FieldPatterns.IDENTITY_NUMBER,
                                  message = "证件号格式不正确：只能是 4-40 位字母、数字或连字符")
                          String identityNumber,
                          @NotBlank @Size(max = 30)
                          @Pattern(regexp = FieldPatterns.PHONE,
                                  message = "手机号格式不正确：应为 11 位中国大陆手机号")
                          String phone,
                          @NotBlank @Email @Size(max = 120) String email) {}
    public record Profile(String id, Details details) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final PersonalDataCrypto crypto;

    public GuestProfileRepository(JdbcTemplate jdbc, ObjectMapper mapper, Environment environment) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.crypto = PersonalDataCryptoKeys.load(environment);
    }

    public List<Profile> list(int accountId) {
        return jdbc.query("""
                SELECT profile_id, encrypted_details, key_version
                FROM account_guest_profile WHERE account_id = ? ORDER BY created_at DESC, profile_id
                """, (row, index) -> {
            String id = row.getString("profile_id");
            if (!KEY_VERSION.equals(row.getString("key_version"))) {
                throw new IllegalStateException("Unsupported guest profile key version");
            }
            return new Profile(id, decode(crypto.decrypt(row.getString("encrypted_details"), context(accountId, id))));
        }, accountId);
    }

    public Profile create(int accountId, Details input) {
        String id = UUID.randomUUID().toString();
        Details details = new Details(input.name().strip(), input.identityNumber().strip(),
                input.phone().strip(), input.email().strip());
        jdbc.update("INSERT INTO account_guest_profile (profile_id, account_id, encrypted_details, key_version) VALUES (?, ?, ?, ?)",
                id, accountId, crypto.encrypt(encode(details), context(accountId, id)), KEY_VERSION);
        return new Profile(id, details);
    }

    private String encode(Details details) {
        try {
            return mapper.writeValueAsString(details);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not encode guest profile");
        }
    }

    private Details decode(String text) {
        try {
            return mapper.readValue(text, Details.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not decode guest profile");
        }
    }

    private static String context(int accountId, String id) {
        return "account.guest-profile:" + accountId + ":" + id;
    }
}
