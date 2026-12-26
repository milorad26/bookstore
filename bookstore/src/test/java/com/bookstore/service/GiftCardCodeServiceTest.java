package com.bookstore.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GiftCardCodeServiceTest {

    private final GiftCardCodeService codeService = new GiftCardCodeService("test-secret");

    @Test
    void generateCodeShouldCreateFormattedHighEntropyCode() {
        String code = codeService.generateCode();

        assertThat(code).matches("BOOK-(?:[A-F0-9]{4}-){7}[A-F0-9]{4}");
    }

    @Test
    void hashShouldBeCaseInsensitiveAndEncryptionShouldRoundTrip() {
        String code = codeService.generateCode();

        assertThat(codeService.hash(code)).isEqualTo(codeService.hash(code.toLowerCase()));
        assertThat(codeService.decrypt(codeService.encrypt(code))).isEqualTo(code);
    }

    @Test
    void differentEncryptionInstancesWithTheSameKeyCanRecoverCode() {
        String code = codeService.generateCode();
        String encrypted = codeService.encrypt(code);

        assertThat(new GiftCardCodeService("test-secret").decrypt(encrypted)).isEqualTo(code);
        assertThatThrownBy(() -> new GiftCardCodeService("different-secret").decrypt(encrypted))
                .isInstanceOf(IllegalStateException.class);
    }
}
