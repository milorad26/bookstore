package com.bookstore.controller;

import com.bookstore.dto.BookDTO;
import com.bookstore.dto.BookPageDTO;
import com.bookstore.dto.AiBookSearchCriteria;
import com.bookstore.dto.AiBookSearchResponse;
import com.bookstore.dto.AiBookSearchResult;
import com.bookstore.exception.CatalogPageNotFoundException;
import com.bookstore.exception.ResourceNotFoundException;
import com.bookstore.security.CustomUserDetailsService;
import com.bookstore.security.JwtUtil;
import com.bookstore.service.BookService;
import com.bookstore.service.AIBookSearchService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(BookController.class)
@AutoConfigureMockMvc(addFilters = false)
class BookControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private BookService bookService;

    @MockBean
    private AIBookSearchService aiBookSearchService;

    @MockBean
    private JwtUtil jwtUtil;

    @MockBean
    private CustomUserDetailsService customUserDetailsService;

    private BookDTO testBookDTO1;
    private BookDTO testBookDTO2;

    @BeforeEach
    void setUp() {
        testBookDTO1 = new BookDTO();
        testBookDTO1.setId(1L);
        testBookDTO1.setTitle("Clean Code");
        testBookDTO1.setAuthor("Robert C. Martin");
        testBookDTO1.setIsbn("978-0-13-235088-4");
        testBookDTO1.setPrice(new BigDecimal("42.99"));
        testBookDTO1.setDescription("A Handbook of Agile Software Craftsmanship");

        testBookDTO2 = new BookDTO();
        testBookDTO2.setId(2L);
        testBookDTO2.setTitle("The Pragmatic Programmer");
        testBookDTO2.setAuthor("Andrew Hunt");
        testBookDTO2.setIsbn("978-0-13-595705-9");
        testBookDTO2.setPrice(new BigDecimal("39.99"));
        testBookDTO2.setDescription("Your Journey to Mastery");
    }

    @Test
    void testGetAllBooks_ShouldReturnBookList() throws Exception {
        // Given
        List<BookDTO> books = Arrays.asList(testBookDTO1, testBookDTO2);
        when(bookService.getAllBooks()).thenReturn(books);

        // When & Then
        mockMvc.perform(get("/api/books"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id", is(1)))
                .andExpect(jsonPath("$[0].title", is("Clean Code")))
                .andExpect(jsonPath("$[0].author", is("Robert C. Martin")))
                .andExpect(jsonPath("$[1].id", is(2)))
                .andExpect(jsonPath("$[1].title", is("The Pragmatic Programmer")));

        verify(bookService).getAllBooks();
    }

    @Test
    void getCatalogPage_shouldApplyDefaultsAndReturnPageMetadata() throws Exception {
        when(bookService.getCatalogPage(1, null, null, null, null))
                .thenReturn(new BookPageDTO(List.of(testBookDTO1), 1, 20, 1, 1));

        mockMvc.perform(get("/api/books/page"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.page", is(1)))
                .andExpect(jsonPath("$.size", is(20)))
                .andExpect(jsonPath("$.totalElements", is(1)))
                .andExpect(jsonPath("$.totalPages", is(1)));

        verify(bookService).getCatalogPage(1, null, null, null, null);
    }

    @Test
    void aiSearch_shouldExtractCriteriaAndReturnMatchingBooks() throws Exception {
        when(bookService.searchByCatalogTitle("mystery under $20")).thenReturn(Optional.empty());
        when(aiBookSearchService.extractCriteria("mystery under $20"))
                .thenReturn(new AiBookSearchCriteria(List.of("mystery"), null, null, "Mystery", null,
                        new BigDecimal("20"), true, false, null));
        when(bookService.searchBooks(any(AiBookSearchCriteria.class))).thenReturn(
                new AiBookSearchResponse(
                        List.of(new AiBookSearchResult(testBookDTO1, List.of("category", "price"))),
                        List.of()));

        mockMvc.perform(post("/api/books/ai-search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("query", "mystery under $20"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exactMatches[0].book.id", is(1)))
                .andExpect(jsonPath("$.exactMatches[0].matchedCriteria", hasSize(2)))
                .andExpect(jsonPath("$.alternatives", hasSize(0)));

        verify(aiBookSearchService).extractCriteria("mystery under $20");
    }

    @Test
    void aiSearch_shouldReturnExactSerbianCatalogTitleWithoutTranslatingIt() throws Exception {
        when(bookService.searchByCatalogTitle("Besnilo")).thenReturn(Optional.of(
                new AiBookSearchResponse(
                        List.of(new AiBookSearchResult(testBookDTO1, List.of("title"))),
                        List.of())));

        mockMvc.perform(post("/api/books/ai-search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("query", "Besnilo"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exactMatches[0].matchedCriteria[0]", is("title")))
                .andExpect(jsonPath("$.alternatives", hasSize(0)));

        verify(bookService).searchByCatalogTitle("Besnilo");
        verifyNoInteractions(aiBookSearchService);
        verify(bookService, never()).searchBooks(any(AiBookSearchCriteria.class));
    }

    @Test
    void aiSearch_shouldReturnSerbianDescriptionPhraseMatchesBeforeCallingAi() throws Exception {
        when(bookService.searchByCatalogDescription("potrazi za slobodom")).thenReturn(Optional.of(
                new AiBookSearchResponse(
                        List.of(new AiBookSearchResult(testBookDTO1, List.of("description"))),
                        List.of())));

        mockMvc.perform(post("/api/books/ai-search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("query", "potrazi za slobodom"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exactMatches[0].matchedCriteria[0]", is("description")))
                .andExpect(jsonPath("$.alternatives", hasSize(0)));

        verify(bookService).searchByCatalogDescription("potrazi za slobodom");
        verifyNoInteractions(aiBookSearchService);
        verify(bookService, never()).searchBooks(any(AiBookSearchCriteria.class));
    }

    @Test
    void aiSearch_shouldPreserveServiceUnavailableStatus() throws Exception {
        when(bookService.searchByCatalogTitle("mystery under $20")).thenReturn(Optional.empty());
        when(aiBookSearchService.extractCriteria("mystery under $20"))
                .thenThrow(new ResponseStatusException(
                        org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                        "AI search is temporarily busy. Please try again shortly."));

        mockMvc.perform(post("/api/books/ai-search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("query", "mystery under $20"))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code", is(503)))
                .andExpect(jsonPath("$.message", containsString("temporarily busy")));
    }

    @Test
    void getCatalogPage_shouldPassSearchFiltersToService() throws Exception {
        when(bookService.getCatalogPage(1, null, "Clean", "Martin", "235088"))
                .thenReturn(new BookPageDTO(List.of(testBookDTO1), 1, 20, 1, 1));

        mockMvc.perform(get("/api/books/page")
                        .param("title", "Clean")
                        .param("author", "Martin")
                        .param("isbn", "235088"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id", is(1)));

        verify(bookService).getCatalogPage(1, null, "Clean", "Martin", "235088");
    }

    @Test
    void getCatalogPage_shouldRejectOutOfRangeParameters() throws Exception {
        mockMvc.perform(get("/api/books/page").param("page", "0"))
                .andExpect(status().isBadRequest());
        when(bookService.getCatalogPage(1, 45, null, null, null))
                .thenThrow(new IllegalArgumentException("Page size must be between 1 and the configured maximum of 20 books"));
        mockMvc.perform(get("/api/books/page").param("size", "45"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("configured maximum of 20 books")));

        verify(bookService).getCatalogPage(1, 45, null, null, null);
    }

    @Test
    void getCatalogPage_shouldReturnNotFoundForUnavailablePage() throws Exception {
        when(bookService.getCatalogPage(5, null, null, null, null))
                .thenThrow(new CatalogPageNotFoundException("Catalog page 5 does not exist. Available pages: 4"));

        mockMvc.perform(get("/api/books/page").param("page", "5"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code", is(404)))
                .andExpect(jsonPath("$.message", containsString("Available pages: 4")));
    }

    @Test
    void testGetBookById_ShouldReturnBook() throws Exception {
        // Given
        when(bookService.getBookById(1L)).thenReturn(testBookDTO1);

        // When & Then
        mockMvc.perform(get("/api/books/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(1)))
                .andExpect(jsonPath("$.title", is("Clean Code")))
                .andExpect(jsonPath("$.author", is("Robert C. Martin")))
                .andExpect(jsonPath("$.isbn", is("978-0-13-235088-4")))
                .andExpect(jsonPath("$.price", is(42.99)));

        verify(bookService).getBookById(1L);
    }

    @Test
    void testGetBookById_WithNonExistentId_ShouldReturn404() throws Exception {
        // Given
        when(bookService.getBookById(999L))
                .thenThrow(new ResourceNotFoundException("Book not found with id: 999"));

        // When & Then
        mockMvc.perform(get("/api/books/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code", is(404)))
                .andExpect(jsonPath("$.message", containsString("Book not found")));

        verify(bookService).getBookById(999L);
    }

    @Test
    void testGetBookByIsbn_ShouldReturnBook() throws Exception {
        // Given
        when(bookService.getBookByIsbn("978-0")).thenReturn(Arrays.asList(testBookDTO1));

        // When & Then
        mockMvc.perform(get("/api/books/isbn/978-0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id", is(1)))
                .andExpect(jsonPath("$[0].title", is("Clean Code")))
                .andExpect(jsonPath("$[0].isbn", is("978-0-13-235088-4")));

        verify(bookService).getBookByIsbn("978-0");
    }

    @Test
    void testGetBookByIsbn_WithNonMatchingIsbn_ShouldReturnNotFound() throws Exception {
        // Given
        when(bookService.getBookByIsbn("999-9-99-999999-9")).thenReturn(Arrays.asList());

        // When & Then
        mockMvc.perform(get("/api/books/isbn/999-9-99-999999-9"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code", is(404)))
                .andExpect(jsonPath("$.message", containsString("Book not found with ISBN")));

        verify(bookService).getBookByIsbn("999-9-99-999999-9");
    }

    @Test
    void testSearchByAuthor_ShouldReturnMatchingBooks() throws Exception {
        // Given
        when(bookService.searchByAuthor("Martin")).thenReturn(Arrays.asList(testBookDTO1));

        // When & Then
        mockMvc.perform(get("/api/books/search/author")
                        .param("author", "Martin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].author", containsString("Martin")));

        verify(bookService).searchByAuthor("Martin");
    }

    @Test
    void testSearchByAuthor_WithNoResults_ShouldReturn404() throws Exception {
        // Given
        when(bookService.searchByAuthor("NonExistent")).thenReturn(Arrays.asList());

        // When & Then
        mockMvc.perform(get("/api/books/search/author")
                        .param("author", "NonExistent"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code", is(404)))
                .andExpect(jsonPath("$.message", containsString("No books found for author")));

        verify(bookService).searchByAuthor("NonExistent");
    }

    @Test
    void testSearchByTitle_ShouldReturnMatchingBooks() throws Exception {
        // Given
        when(bookService.searchByTitle("Code")).thenReturn(Arrays.asList(testBookDTO1));

        // When & Then
        mockMvc.perform(get("/api/books/search/title")
                        .param("title", "Code"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].title", containsString("Code")));

        verify(bookService).searchByTitle("Code");
    }

    @Test
    void testSearchByTitle_WithNoResults_ShouldReturn404() throws Exception {
        // Given
        when(bookService.searchByTitle("NonExistent")).thenReturn(Arrays.asList());

        // When & Then
        mockMvc.perform(get("/api/books/search/title")
                        .param("title", "NonExistent"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code", is(404)))
                .andExpect(jsonPath("$.message", containsString("No books found with title containing")));

        verify(bookService).searchByTitle("NonExistent");
    }

    @Test
    void testCreateBook_ShouldReturnCreatedBook() throws Exception {
        // Given
        BookDTO newBookDTO = new BookDTO();
        newBookDTO.setTitle("Effective Java");
        newBookDTO.setAuthor("Joshua Bloch");
        newBookDTO.setIsbn("978-0-13-468599-1");
        newBookDTO.setPrice(new BigDecimal("49.99"));

        BookDTO createdBookDTO = new BookDTO();
        createdBookDTO.setId(3L);
        createdBookDTO.setTitle("Effective Java");
        createdBookDTO.setAuthor("Joshua Bloch");
        createdBookDTO.setIsbn("978-0-13-468599-1");
        createdBookDTO.setPrice(new BigDecimal("49.99"));

        when(bookService.createBook(any(BookDTO.class))).thenReturn(createdBookDTO);

        // When & Then
        mockMvc.perform(post("/api/books")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(newBookDTO)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id", is(3)))
                .andExpect(jsonPath("$.title", is("Effective Java")))
                .andExpect(jsonPath("$.author", is("Joshua Bloch")))
                .andExpect(jsonPath("$.isbn", is("978-0-13-468599-1")))
                .andExpect(jsonPath("$.price", is(49.99)));

        verify(bookService).createBook(any(BookDTO.class));
    }

    @Test
    void testCreateBook_WithExistingIsbn_ShouldReturn400() throws Exception {
        // Given
        BookDTO duplicateBookDTO = new BookDTO();
        duplicateBookDTO.setTitle("Clean Code");
        duplicateBookDTO.setAuthor("Robert C. Martin");
        duplicateBookDTO.setIsbn("978-0-13-235088-4");
        duplicateBookDTO.setPrice(new BigDecimal("42.99"));

        when(bookService.createBook(any(BookDTO.class)))
                .thenThrow(new IllegalArgumentException("Book with ISBN 978-0-13-235088-4 already exists"));

        // When & Then
        mockMvc.perform(post("/api/books")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(duplicateBookDTO)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is(400)))
                .andExpect(jsonPath("$.message", containsString("already exists")));

        verify(bookService).createBook(any(BookDTO.class));
    }

    @Test
    void testCreateBook_WithInvalidData_ShouldReturn400() throws Exception {
        // Given - Book without required fields
        BookDTO invalidBookDTO = new BookDTO();
        invalidBookDTO.setTitle(""); // Empty title
        invalidBookDTO.setAuthor(""); // Empty author

        // When & Then
        mockMvc.perform(post("/api/books")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidBookDTO)))
                .andExpect(status().isBadRequest());

        verify(bookService, never()).createBook(any());
    }

    @Test
    void testUpdateBook_ShouldReturnUpdatedBook() throws Exception {
        // Given
        BookDTO updatedBookDTO = new BookDTO();
        updatedBookDTO.setId(1L);
        updatedBookDTO.setTitle("Clean Code - Updated");
        updatedBookDTO.setAuthor("Robert C. Martin");
        updatedBookDTO.setIsbn("978-0-13-235088-4");
        updatedBookDTO.setPrice(new BigDecimal("45.99"));

        when(bookService.updateBook(eq(1L), any(BookDTO.class))).thenReturn(updatedBookDTO);

        // When & Then
        mockMvc.perform(put("/api/books/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updatedBookDTO)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(1)))
                .andExpect(jsonPath("$.title", is("Clean Code - Updated")))
                .andExpect(jsonPath("$.price", is(45.99)));

        verify(bookService).updateBook(eq(1L), any(BookDTO.class));
    }

    @Test
    void testUpdateBook_WithNonExistentId_ShouldReturn404() throws Exception {
        // Given
        BookDTO updatedBookDTO = new BookDTO();
        updatedBookDTO.setTitle("Test Book");
        updatedBookDTO.setAuthor("Test Author");
        updatedBookDTO.setIsbn("111-1-11-111111-1");
        updatedBookDTO.setPrice(new BigDecimal("25.99"));

        when(bookService.updateBook(eq(999L), any(BookDTO.class)))
                .thenThrow(new ResourceNotFoundException("Book not found with id: 999"));

        // When & Then
        mockMvc.perform(put("/api/books/999")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updatedBookDTO)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code", is(404)))
                .andExpect(jsonPath("$.message", containsString("Book not found")));

        verify(bookService).updateBook(eq(999L), any(BookDTO.class));
    }

    @Test
    void testDeleteBook_ShouldReturnNoContent() throws Exception {
        // Given
        doNothing().when(bookService).deleteBook(1L);

        // When & Then
        mockMvc.perform(delete("/api/books/1"))
                .andExpect(status().isNoContent());

        verify(bookService).deleteBook(1L);
    }

    @Test
    void testDeleteBook_WithNonExistentId_ShouldReturn404() throws Exception {
        // Given
        doThrow(new ResourceNotFoundException("Book not found with id: 999"))
                .when(bookService).deleteBook(999L);

        // When & Then
        mockMvc.perform(delete("/api/books/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code", is(404)))
                .andExpect(jsonPath("$.message", containsString("Book not found")));

        verify(bookService).deleteBook(999L);
    }

    @Test
    void testGetAllBooks_WithEmptyList_ShouldReturnEmptyArray() throws Exception {
        // Given
        when(bookService.getAllBooks()).thenReturn(Arrays.asList());

        // When & Then
        mockMvc.perform(get("/api/books"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        verify(bookService).getAllBooks();
    }
}
