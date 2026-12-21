package com.bookstore.dto;

import java.math.BigDecimal;
import java.util.List;

public record AiBookSearchCriteria(
        List<String> keywords,
        String category,
        BigDecimal minPrice,
        BigDecimal maxPrice) {
}
