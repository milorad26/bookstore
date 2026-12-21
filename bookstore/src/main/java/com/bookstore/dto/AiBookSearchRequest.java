package com.bookstore.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AiBookSearchRequest(
        @NotBlank
        @Size(max = 500)
        String query) {
}
