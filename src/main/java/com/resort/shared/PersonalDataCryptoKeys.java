package com.resort.shared;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import java.security.SecureRandom;
import java.util.Base64;

public final class PersonalDataCryptoKeys {
    private static final byte[] LOCAL_ENCRYPTION_KEY = localKey();
    private static final byte[] LOCAL_LOOKUP_KEY = localKey();

    private PersonalDataCryptoKeys() {}

    public static PersonalDataCrypto load(Environment environment) {
        String encryptionKey = environment.getProperty("BOOKING_NUMBER_ENCRYPTION_KEY");
        String lookupKey = environment.getProperty("BOOKING_NUMBER_LOOKUP_KEY");
        if (encryptionKey == null && lookupKey == null && !environment.acceptsProfiles(Profiles.of("cloud"))) {
            return new PersonalDataCrypto(LOCAL_ENCRYPTION_KEY, LOCAL_LOOKUP_KEY);
        }
        if (encryptionKey == null || lookupKey == null) {
            throw new IllegalStateException("Both personal data keys must be configured");
        }
        return new PersonalDataCrypto(Base64.getDecoder().decode(encryptionKey), Base64.getDecoder().decode(lookupKey));
    }

    private static byte[] localKey() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }
}
