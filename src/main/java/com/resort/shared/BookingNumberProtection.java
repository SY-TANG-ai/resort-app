package com.resort.shared;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;

@Component
public class BookingNumberProtection {
    public static final String KEY_VERSION = "v1";
    private static final String SCOPE = "booking.number";

    private final PersonalDataCrypto crypto;

    public BookingNumberProtection(Environment environment) {
        crypto = PersonalDataCryptoKeys.load(environment);
    }

    public byte[] lookup(String number) {
        // Booking numbers are exact and case-sensitive; preserve imported values.
        return crypto.lookupIndex(number, SCOPE);
    }

    public String encrypt(int id, String number) {
        return crypto.encrypt(number, context(id));
    }

    public String read(ResultSet row, int id) throws SQLException {
        if (!KEY_VERSION.equals(row.getString("pii_key_version"))) {
            throw new IllegalStateException("Missing or unsupported booking number key version for booking ID " + id);
        }
        return crypto.decrypt(row.getString("booking_number_encrypted"), context(id));
    }

    private static String context(int id) { return SCOPE + ":" + id; }

}
