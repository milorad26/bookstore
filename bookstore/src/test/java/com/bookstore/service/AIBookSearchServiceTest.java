package com.bookstore.service;

import com.bookstore.dto.AiBookSearchCriteria;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class AIBookSearchServiceTest {

    private static final String GEMINI_RESPONSE = """
            {
              "candidates": [{
                "content": {
                  "parts": [{
                    "text": "{\\"keywords\\":[\\"mystery\\"],\\"title\\":null,\\"author\\":null,\\"category\\":\\"Mystery\\",\\"minPrice\\":null,\\"maxPrice\\":null,\\"minPriceInclusive\\":true,\\"maxPriceInclusive\\":true,\\"inStockOnly\\":null}"
                  }]
                }
              }]
            }
            """;

    @Test
    void extractCriteria_shouldTranslateSerbianLatinAndEnforcePriceAndStockConstraints() {
        RestClient.Builder restClientBuilder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restClientBuilder).build();
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/test-model:generateContent"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        "Requests may be in Serbian written in Latin script")))
                .andRespond(withSuccess(GEMINI_RESPONSE, org.springframework.http.MediaType.APPLICATION_JSON));
        AIBookSearchService service = new AIBookSearchService(
                restClientBuilder, new ObjectMapper(), "test-key", "test-model");

        AiBookSearchCriteria criteria = service.extractCriteria("misterija do 20 dolara na stanju");

        assertThat(criteria.keywords()).containsExactly("mystery");
        assertThat(criteria.category()).isEqualTo("Mystery");
        assertThat(criteria.maxPrice()).isEqualByComparingTo(new BigDecimal("20"));
        assertThat(criteria.maxPriceIsInclusive()).isTrue();
        assertThat(criteria.inStockOnly()).isTrue();
        server.verify();
    }

    @Test
    void extractCriteria_shouldTranslateSerbianSpecificTitleToEnglishCatalogTitle() {
        RestClient.Builder restClientBuilder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restClientBuilder).build();
        String response = """
                {
                  "candidates": [{
                    "content": {
                      "parts": [{
                        "text": "{\\"keywords\\":[],\\"title\\":\\"Game of Thrones\\",\\"category\\":null,\\"minPrice\\":null,\\"maxPrice\\":null,\\"minPriceInclusive\\":true,\\"maxPriceInclusive\\":true,\\"inStockOnly\\":null}"
                      }]
                    }
                  }]
                }
                """;
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/test-model:generateContent"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        "translate Serbian title names to their English catalog titles")))
                .andRespond(withSuccess(response, org.springframework.http.MediaType.APPLICATION_JSON));
        AIBookSearchService service = new AIBookSearchService(
                restClientBuilder, new ObjectMapper(), "test-key", "test-model");

        AiBookSearchCriteria criteria = service.extractCriteria("igra prestola");

        assertThat(criteria.title()).isEqualTo("Game of Thrones");
        assertThat(criteria.keywords()).isEmpty();
        server.verify();
    }

    @Test
    void extractCriteria_shouldSeparateSerbianAuthorFromTranslatedTopic() {
        RestClient.Builder restClientBuilder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restClientBuilder).build();
        String response = """
                {
                  "candidates": [{
                    "content": {
                      "parts": [{
                        "text": "{\\"keywords\\":[\\"business\\"],\\"title\\":null,\\"author\\":\\"Paolo Coelho\\",\\"category\\":\\"Business\\",\\"minPrice\\":null,\\"maxPrice\\":null,\\"minPriceInclusive\\":true,\\"maxPriceInclusive\\":true,\\"inStockOnly\\":null}"
                      }]
                    }
                  }]
                }
                """;
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/test-model:generateContent"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        "exclude the author's name from 'keywords'")))
                .andRespond(withSuccess(response, org.springframework.http.MediaType.APPLICATION_JSON));
        AIBookSearchService service = new AIBookSearchService(
                restClientBuilder, new ObjectMapper(), "test-key", "test-model");

        AiBookSearchCriteria criteria = service.extractCriteria("biznis paulo koeljo");

        assertThat(criteria.keywords()).containsExactly("business");
        assertThat(criteria.author()).isEqualTo("Paolo Coelho");
        assertThat(criteria.category()).isEqualTo("Business");
        server.verify();
    }

    @Test
    void extractCriteria_shouldKeepEnglishSearchAndEnforceExclusiveBudget() {
        RestClient.Builder restClientBuilder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restClientBuilder).build();
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/test-model:generateContent"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("mystery under $20")))
                .andRespond(withSuccess(GEMINI_RESPONSE, org.springframework.http.MediaType.APPLICATION_JSON));
        AIBookSearchService service = new AIBookSearchService(
                restClientBuilder, new ObjectMapper(), "test-key", "test-model");

        AiBookSearchCriteria criteria = service.extractCriteria("mystery under $20");

        assertThat(criteria.keywords()).containsExactly("mystery");
        assertThat(criteria.maxPrice()).isEqualByComparingTo(new BigDecimal("20"));
        assertThat(criteria.maxPriceIsInclusive()).isFalse();
        server.verify();
    }

    @Test
    void extractCriteria_shouldRecognizeSerbianOutOfStockAndStrictPricePhrases() {
        RestClient.Builder restClientBuilder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restClientBuilder).build();
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/test-model:generateContent"))
                .andRespond(withSuccess(GEMINI_RESPONSE, org.springframework.http.MediaType.APPLICATION_JSON));
        AIBookSearchService service = new AIBookSearchService(
                restClientBuilder, new ObjectMapper(), "test-key", "test-model");

        AiBookSearchCriteria criteria = service.extractCriteria("misterija ispod 20 dolara nije na stanju");

        assertThat(criteria.maxPrice()).isEqualByComparingTo(new BigDecimal("20"));
        assertThat(criteria.maxPriceIsInclusive()).isFalse();
        assertThat(criteria.inStockOnly()).isFalse();
        server.verify();
    }

    @Test
    void extractCriteria_shouldRejectSerbianCyrillicBeforeCallingGemini() {
        AIBookSearchService service = new AIBookSearchService(
                RestClient.builder(), new ObjectMapper(), "test-key", "test-model");

        assertThatThrownBy(() -> service.extractCriteria("\u043a\u045a\u0438\u0433\u0430 \u043e "
                + "\u043c\u0438\u0441\u0442\u0435\u0440\u0438\u0458\u0438"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(exception -> assertThat(((ResponseStatusException) exception).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST));
    }
}
