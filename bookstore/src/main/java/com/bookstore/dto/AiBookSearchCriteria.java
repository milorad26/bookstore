package com.bookstore.dto;

import java.math.BigDecimal;
import java.util.List;

public record AiBookSearchCriteria(
        List<String> keywords,
        String title,
        String author,
        String category,
        BigDecimal minPrice,
        BigDecimal maxPrice,
        Boolean minPriceInclusive,
        Boolean maxPriceInclusive,
        Boolean inStockOnly) {

    public boolean minPriceIsInclusive() {
        return !Boolean.FALSE.equals(minPriceInclusive);
    }

    public boolean maxPriceIsInclusive() {
        return !Boolean.FALSE.equals(maxPriceInclusive);
    }
}
