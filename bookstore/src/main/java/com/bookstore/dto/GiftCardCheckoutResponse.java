package com.bookstore.dto;

public record GiftCardCheckoutResponse(
        Long purchaseId,
        String sessionUrl) {
}
