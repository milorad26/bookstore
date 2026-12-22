package com.bookstore.dto;

import java.util.List;

public record AiBookSearchResult(BookDTO book, List<String> matchedCriteria) {
}
