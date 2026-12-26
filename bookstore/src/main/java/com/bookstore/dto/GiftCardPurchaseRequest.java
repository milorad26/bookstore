package com.bookstore.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record GiftCardPurchaseRequest(
        @NotNull BigDecimal amount,
        @NotBlank @Email @Size(max = 255) String recipientEmail,
        @Size(max = 100) String recipientName,
        @Size(max = 500) String message) {
}
