package com.bookstore.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record GiftCardCodeRequest(@NotBlank @Size(max = 80) String code) {
}
