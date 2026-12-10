package com.resort.shared;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Field encryption and exact-match indexes for repository integration. */
public final class PersonalDataCrypto {
    private static final int KEY_BYTES = 32;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BYTES = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec encryptionKey;
    private final SecretKeySpec lookupKey;

    /** Takes two independently generated 256-bit keys from deployment configuration. */
    public PersonalDataCrypto(byte[] encryptionKey, byte[] lookupKey) {
        if (encryptionKey.length != KEY_BYTES || lookupKey.length != KEY_BYTES
                || Arrays.equals(encryptionKey, lookupKey)) {
            throw new IllegalArgumentException("Two distinct 256-bit keys are required");
        }
        this.encryptionKey = new SecretKeySpec(encryptionKey, "AES");
        this.lookupKey = new SecretKeySpec(lookupKey, "HmacSHA256");
    }

    /** Context must identify the field and stable record, and match at decryption. */
    public String encrypt(String plaintext, String context) {
        if (plaintext == null) {
            return null;
        }
        byte[] nonce = new byte[NONCE_BYTES];
        RANDOM.nextBytes(nonce);
        byte[] ciphertext = crypt(Cipher.ENCRYPT_MODE, nonce, bytes(plaintext), context);
        byte[] payload = Arrays.copyOf(nonce, nonce.length + ciphertext.length);
        System.arraycopy(ciphertext, 0, payload, nonce.length, ciphertext.length);
        return Base64.getEncoder().encodeToString(payload);
    }

    public String decrypt(String encoded, String context) {
        if (encoded == null) {
            return null;
        }
        byte[] payload = Base64.getDecoder().decode(encoded);
        if (payload.length < NONCE_BYTES + TAG_BYTES) {
            throw new IllegalArgumentException("Invalid encrypted field");
        }
        byte[] nonce = Arrays.copyOf(payload, NONCE_BYTES);
        byte[] ciphertext = Arrays.copyOfRange(payload, NONCE_BYTES, payload.length);
        return new String(crypt(Cipher.DECRYPT_MODE, nonce, ciphertext, context), StandardCharsets.UTF_8);
    }

    /** Callers must use the same field scope and normalization for writes and lookups. */
    public byte[] lookupIndex(String normalizedValue, String fieldScope) {
        if (normalizedValue == null) {
            return null;
        }
        if (fieldScope.isBlank() || fieldScope.indexOf(0) >= 0) {
            throw new IllegalArgumentException("Invalid lookup field scope");
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(lookupKey);
            mac.update(bytes(fieldScope));
            mac.update((byte) 0);
            return mac.doFinal(bytes(normalizedValue));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not compute field lookup index", e);
        }
    }

    private byte[] crypt(int mode, byte[] nonce, byte[] input, String context) {
        if (Objects.requireNonNull(context).isBlank()) {
            throw new IllegalArgumentException("Field context is required");
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, encryptionKey, new GCMParameterSpec(TAG_BYTES * 8, nonce));
            cipher.updateAAD(bytes(context));
            return cipher.doFinal(input);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Field encryption or authentication failed", e);
        }
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
