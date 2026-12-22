package com.bookstore.dto;

import java.util.List;

public record AiBookSearchResponse(
        List<AiBookSearchResult> exactMatches,
        List<AiBookSearchResult> alternatives) {
}
