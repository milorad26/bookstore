package com.bookstore.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

@Component
public class GiftCardCodeService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final int NONCE_LENGTH = 12;
    private static final int TAG_LENGTH_BITS = 128;
    private final SecretKeySpec encryptionKey;

    public GiftCardCodeService(@Value("${gift-cards.encryption-key}") String secret) {
        try {
            byte[] key = MessageDigest.getInstance("SHA-256")
                    .digest(("virtual-bookstore-gift-card:" + secret).getBytes(StandardCharsets.UTF_8));
            encryptionKey = new SecretKeySpec(key, "AES");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required to protect gift card codes", e);
        }
    }

    public String generateCode() {
        byte[] random = new byte[16];
        SECURE_RANDOM.nextBytes(random);
        String hex = HexFormat.of().withUpperCase().formatHex(random);
        StringBuilder code = new StringBuilder("BOOK-");
        for (int index = 0; index < hex.length(); index += 4) {
            if (index > 0) {
                code.append('-');
            }
            code.append(hex, index, index + 4);
        }
        return code.toString();
    }

    public String hash(String code) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(normalize(code).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required to protect gift card codes", e);
        }
    }

    public String encrypt(String code) {
        try {
            byte[] nonce = new byte[NONCE_LENGTH];
            SECURE_RANDOM.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, encryptionKey, new GCMParameterSpec(TAG_LENGTH_BITS, nonce));
            byte[] encrypted = cipher.doFinal(code.getBytes(StandardCharsets.UTF_8));
            byte[] payload = new byte[nonce.length + encrypted.length];
            System.arraycopy(nonce, 0, payload, 0, nonce.length);
            System.arraycopy(encrypted, 0, payload, nonce.length, encrypted.length);
            return Base64.getEncoder().encodeToString(payload);
        } catch (Exception e) {
            throw new IllegalStateException("Could not protect the gift card code for delivery", e);
        }
    }

    public String decrypt(String encryptedCode) {
        try {
            byte[] payload = Base64.getDecoder().decode(encryptedCode);
            if (payload.length <= NONCE_LENGTH) {
                throw new IllegalArgumentException("Invalid encrypted gift card code");
            }
            byte[] nonce = java.util.Arrays.copyOfRange(payload, 0, NONCE_LENGTH);
            byte[] ciphertext = java.util.Arrays.copyOfRange(payload, NONCE_LENGTH, payload.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, encryptionKey, new GCMParameterSpec(TAG_LENGTH_BITS, nonce));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Could not recover the gift card code for delivery", e);
        }
    }

    private String normalize(String code) {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("Gift card code is required");
        }
        return code.trim().toUpperCase(java.util.Locale.ROOT);
    }
}
