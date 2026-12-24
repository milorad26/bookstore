package com.bookstore.service;

import com.bookstore.dto.BookDTO;
import com.bookstore.dto.AiBookSearchCriteria;
import com.bookstore.exception.ResourceNotFoundException;
import com.bookstore.exception.CatalogPageNotFoundException;
import com.bookstore.model.Book;
import com.bookstore.repository.BookRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.MessageSource;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BookServiceTest {

    @Mock
    private BookRepository bookRepository;

    @Mock
    private MessageSource messageSource;

    @InjectMocks
    private BookService bookService;

    private Book testBook1;
    private Book testBook2;
    private BookDTO testBookDTO1;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(bookService, "catalogPageSize", 20);
        lenient().when(messageSource.getMessage(anyString(), any(Object[].class), any(Locale.class)))
                .thenAnswer(invocation -> {
                    String key = invocation.getArgument(0);
                    Object[] args = invocation.getArgument(1);
                    return switch (key) {
                        case "book.notfound.id" -> "Book not found with id: " + args[0];
                        case "book.isbn.exists" -> "Book with ISBN " + args[0] + " already exists";
                        default -> key;
                    };
                });

        testBook1 = new Book();
        testBook1.setId(1L);
        testBook1.setTitle("Clean Code");
        testBook1.setAuthor("Robert C. Martin");
        testBook1.setIsbn("978-0-13-235088-4");
        testBook1.setPrice(new BigDecimal("42.99"));
        testBook1.setDescription("A Handbook of Agile Software Craftsmanship");
        testBook1.setStockQuantity(10);

        testBook2 = new Book();
        testBook2.setId(2L);
        testBook2.setTitle("The Pragmatic Programmer");
        testBook2.setAuthor("Andrew Hunt");
        testBook2.setIsbn("978-0-13-595705-9");
        testBook2.setPrice(new BigDecimal("39.99"));
        testBook2.setDescription("Your Journey to Mastery");
        testBook2.setStockQuantity(5);

        testBookDTO1 = new BookDTO();
        testBookDTO1.setTitle("Clean Code");
        testBookDTO1.setAuthor("Robert C. Martin");
        testBookDTO1.setIsbn("978-0-13-235088-4");
        testBookDTO1.setPrice(new BigDecimal("42.99"));
        testBookDTO1.setDescription("A Handbook of Agile Software Craftsmanship");
    }

    @Test
    void testGetAllBooks_ShouldReturnBookDTOList() {
        // Given
        List<Book> books = Arrays.asList(testBook1, testBook2);
        when(bookRepository.findAll()).thenReturn(books);

        // When
        List<BookDTO> result = bookService.getAllBooks();

        // Then
        assertThat(result).hasSize(2);
        assertThat(result.get(0).getTitle()).isEqualTo("Clean Code");
        assertThat(result.get(1).getTitle()).isEqualTo("The Pragmatic Programmer");
        verify(bookRepository).findAll();
    }

    @Test
    void getCatalogPage_shouldUseOneBasedPageAndReturnPagedDtos() {
        when(bookRepository.searchBooks(any(), any(), any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(testBook1), PageRequest.of(0, 20), 21));

        var result = bookService.getCatalogPage(1, 20);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().get(0).getTitle()).isEqualTo("Clean Code");
        assertThat(result.getPage()).isEqualTo(1);
        assertThat(result.getSize()).isEqualTo(20);
        assertThat(result.getTotalElements()).isEqualTo(21);
        assertThat(result.getTotalPages()).isEqualTo(2);
        verify(bookRepository).searchBooks(
                any(), any(), any(),
                argThat((Pageable pageable) -> pageable.getPageNumber() == 0
                        && pageable.getPageSize() == 20
                        && pageable.getSort().getOrderFor("title") != null
                        && pageable.getSort().getOrderFor("id") != null));
    }

    @Test
    void searchBooks_shouldCorrectCommonGenreTyposAndReturnMatchReasons() {
        testBook1.setTitle("A Mystery");
        testBook1.setCategory("Mystery");
        testBook1.setPrice(new BigDecimal("19.99"));
        when(bookRepository.findDistinctCategories()).thenReturn(List.of("Mystery"));
        when(bookRepository.findDistinctAuthors()).thenReturn(List.of());
        when(bookRepository.searchBooksByCriteria(
                eq(List.of("Mystery")), eq(null), eq(null), eq("Mystery"), eq(null), eq(true),
                eq(new BigDecimal("20")), eq(false), eq(true), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(testBook1)));

        var result = bookService.searchBooks(new AiBookSearchCriteria(
                List.of("mystrey"), null, null, "Mystrey", null,
                new BigDecimal("20"), true, false, true));

        assertThat(result.exactMatches()).hasSize(1);
        assertThat(result.exactMatches().get(0).book().getTitle()).isEqualTo("A Mystery");
        assertThat(result.exactMatches().get(0).matchedCriteria())
                .containsExactly("keywords", "category", "price", "availability");
        assertThat(result.alternatives()).isEmpty();
    }

    @Test
    void searchBooks_shouldKeepHardLimitsForRelaxedAlternatives() {
        testBook1.setPrice(new BigDecimal("19.99"));
        testBook1.setStockQuantity(5);
        when(bookRepository.findDistinctCategories()).thenReturn(List.of("Mystery"));
        when(bookRepository.findDistinctAuthors()).thenReturn(List.of());
        when(bookRepository.searchBooksByCriteria(any(), any(), any(), any(), any(), anyBoolean(), any(), anyBoolean(),
                any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        when(bookRepository.searchBooksByCriteria(
                eq(List.of()), eq(null), eq(null), eq(null), eq(null), eq(true),
                eq(new BigDecimal("20")), eq(false), eq(true), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(testBook1)));

        var result = bookService.searchBooks(new AiBookSearchCriteria(
                List.of("mystery"), null, null, "Mystery", null,
                new BigDecimal("20"), true, false, true));

        assertThat(result.exactMatches()).isEmpty();
        assertThat(result.alternatives()).hasSize(1);
        assertThat(result.alternatives().get(0).matchedCriteria()).containsExactly("price", "availability");
        verify(bookRepository, times(4)).searchBooksByCriteria(any(), any(), any(), any(), any(), anyBoolean(),
                any(), anyBoolean(), any(), any(Pageable.class));
    }

    @Test
    void searchBooks_shouldMatchSpecificTitleAsAPhraseAndAvoidAlternatives() {
        testBook1.setTitle("A Game of Thrones");
        testBook1.setDescription("A fantasy story about strategy and thrones.");
        when(bookRepository.findDistinctCategories()).thenReturn(List.of("Fantasy"));
        when(bookRepository.findDistinctAuthors()).thenReturn(List.of());
        when(bookRepository.searchBooksByCriteria(
                eq(List.of()), eq("Game of Thrones"), eq(null), eq(null), eq(null), eq(true),
                eq(null), eq(true), eq(null), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(testBook1)));

        var result = bookService.searchBooks(new AiBookSearchCriteria(
                List.of(), "Game of Thrones", null, null, null, null, true, true, null));

        assertThat(result.exactMatches()).hasSize(1);
        assertThat(result.exactMatches().get(0).book().getTitle()).isEqualTo("A Game of Thrones");
        assertThat(result.exactMatches().get(0).matchedCriteria()).containsExactly("title");
        assertThat(result.alternatives()).isEmpty();
    }

    @Test
    void searchBooks_shouldNotBroadenUnmatchedSpecificTitleToAlternatives() {
        when(bookRepository.findDistinctCategories()).thenReturn(List.of("Fantasy"));
        when(bookRepository.findDistinctAuthors()).thenReturn(List.of());
        when(bookRepository.searchBooksByCriteria(any(), any(), any(), any(), any(), anyBoolean(),
                any(), anyBoolean(), any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        var result = bookService.searchBooks(new AiBookSearchCriteria(
                List.of(), "Game of Thrones", null, null, null, null, true, true, null));

        assertThat(result.exactMatches()).isEmpty();
        assertThat(result.alternatives()).isEmpty();
        verify(bookRepository, times(1)).searchBooksByCriteria(any(), any(), any(), any(), any(), anyBoolean(),
                any(), anyBoolean(), any(), any(Pageable.class));
    }

    @Test
    void searchBooks_shouldCombineAuthorAndTopicAndReturnAllBooksMatchingBoth() {
        Book secondCoelhoBook = createBook(3L, "The Alchemist");
        secondCoelhoBook.setAuthor("Paolo Coelho");
        secondCoelhoBook.setCategory("Business");
        secondCoelhoBook.setDescription("Business lessons in a story.");
        Book unrelatedBusinessBook = createBook(4L, "Business Basics");
        unrelatedBusinessBook.setAuthor("Another Author");
        unrelatedBusinessBook.setCategory("Business");
        testBook1.setAuthor("Paolo Coelho");
        testBook1.setCategory("Business");
        testBook1.setDescription("A business guide.");

        when(bookRepository.findDistinctCategories()).thenReturn(List.of("Business"));
        when(bookRepository.findDistinctAuthors()).thenReturn(List.of("Paolo Coelho", "Another Author"));
        when(bookRepository.searchBooksByCriteria(
                eq(List.of("Business")), eq(null), eq("Paolo Coelho"), eq("Business"),
                eq(null), eq(true), eq(null), eq(true), eq(null), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(testBook1, secondCoelhoBook)));

        var result = bookService.searchBooks(new AiBookSearchCriteria(
                List.of("business"), null, "Paulo Coelho", "Business",
                null, null, true, true, null));

        assertThat(result.exactMatches()).hasSize(2);
        assertThat(result.exactMatches()).allSatisfy(match -> {
            assertThat(match.book().getAuthor()).isEqualTo("Paolo Coelho");
            assertThat(match.matchedCriteria()).contains("keywords", "author", "category");
        });
        assertThat(result.exactMatches()).extracting(match -> match.book().getId())
                .doesNotContain(unrelatedBusinessBook.getId());
    }

    @Test
    void searchBooks_shouldRankTitleAndCategoryTopicMatchesAboveDescriptionMatches() {
        Book descriptionMatch = createBook(1L, "A Guide");
        descriptionMatch.setDescription("Learn business principles.");

        Book categoryMatch = createBook(2L, "Planning Ahead");
        categoryMatch.setCategory("Business");

        Book titleMatch = createBook(3L, "Business Planning");

        when(bookRepository.findDistinctCategories()).thenReturn(List.of("Business"));
        when(bookRepository.findDistinctAuthors()).thenReturn(List.of());
        when(bookRepository.searchBooksByCriteria(
                eq(List.of("Business")), eq(null), eq(null), eq(null), eq(null), eq(true),
                eq(null), eq(true), eq(null), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(descriptionMatch, categoryMatch, titleMatch)));

        var result = bookService.searchBooks(new AiBookSearchCriteria(
                List.of("business"), null, null, null, null, null, true, true, null));

        assertThat(result.exactMatches()).extracting(match -> match.book().getId())
                .containsExactly(3L, 2L, 1L);
    }

    @Test
    void searchByCatalogTitle_shouldReturnExactTitleMatchWithoutAiCriteria() {
        testBook1.setTitle("Besnilo");
        when(bookRepository.findByTitleIgnoreCase("Besnilo")).thenReturn(List.of(testBook1));

        var result = bookService.searchByCatalogTitle("  Besnilo  ");

        assertThat(result).isPresent();
        assertThat(result.orElseThrow().exactMatches()).hasSize(1);
        assertThat(result.orElseThrow().exactMatches().get(0).book().getTitle()).isEqualTo("Besnilo");
        assertThat(result.orElseThrow().exactMatches().get(0).matchedCriteria()).containsExactly("title");
        assertThat(result.orElseThrow().alternatives()).isEmpty();
        verify(bookRepository).findByTitleIgnoreCase("Besnilo");
    }

    @Test
    void searchByCatalogTitle_shouldFindSingleSerbianTitleTerm() {
        testBook1.setTitle("Anđeo atentata");
        when(bookRepository.findByTitleIgnoreCase("Anđeo")).thenReturn(List.of());
        when(bookRepository.findByTitleContainingIgnoreCase("Anđeo")).thenReturn(List.of(testBook1));

        var result = bookService.searchByCatalogTitle("Anđeo");

        assertThat(result).isPresent();
        assertThat(result.orElseThrow().exactMatches()).extracting(match -> match.book().getTitle())
                .containsExactly("Anđeo atentata");
        assertThat(result.orElseThrow().exactMatches().get(0).matchedCriteria()).containsExactly("title");
        verify(bookRepository).findByTitleContainingIgnoreCase("Anđeo");
    }

    @Test
    void searchByCatalogTitle_shouldFindSingleTermFromHazarskiRecnik() {
        testBook1.setTitle("Hazarski rečnik");
        when(bookRepository.findByTitleIgnoreCase("Hazarski")).thenReturn(List.of());
        when(bookRepository.findByTitleContainingIgnoreCase("Hazarski")).thenReturn(List.of(testBook1));

        var result = bookService.searchByCatalogTitle("Hazarski");

        assertThat(result).isPresent();
        assertThat(result.orElseThrow().exactMatches()).extracting(match -> match.book().getTitle())
                .containsExactly("Hazarski rečnik");
    }

    @Test
    void searchByCatalogTitle_shouldFindMultiwordPartialTitle() {
        testBook1.setTitle("Uspon i pad");
        when(bookRepository.findByTitleIgnoreCase("uspon i")).thenReturn(List.of());
        when(bookRepository.findByTitleContainingIgnoreCase("uspon i")).thenReturn(List.of(testBook1));

        var result = bookService.searchByCatalogTitle("uspon i");

        assertThat(result).isPresent();
        assertThat(result.orElseThrow().exactMatches()).extracting(match -> match.book().getTitle())
                .containsExactly("Uspon i pad");
        verify(bookRepository).findByTitleContainingIgnoreCase("uspon i");
    }

    @Test
    void searchByCatalogTitle_shouldNotRunBroadSearchForShortSingleTerm() {
        when(bookRepository.findByTitleIgnoreCase("The")).thenReturn(List.of());

        assertThat(bookService.searchByCatalogTitle("The")).isEmpty();
        verify(bookRepository, never()).findByTitleContainingIgnoreCase(anyString());
    }

    @Test
    void searchByCatalogTitle_shouldNotRunTitleSubstringSearchForNaturalLanguageCriteria() {
        when(bookRepository.findByTitleIgnoreCase("mystery under $20")).thenReturn(List.of());

        assertThat(bookService.searchByCatalogTitle("mystery under $20")).isEmpty();
        verify(bookRepository, never()).findByTitleContainingIgnoreCase(anyString());
    }

    @Test
    void searchByCatalogTitle_shouldReturnEmptyWhenCatalogHasNoMatchingTitle() {
        when(bookRepository.findByTitleIgnoreCase("Unknown Book")).thenReturn(List.of());

        assertThat(bookService.searchByCatalogTitle("Unknown Book")).isEmpty();
    }

    @Test
    void searchByCatalogDescription_shouldReturnOnlyBooksContainingTheSerbianPhrase() {
        testBook1.setTitle("Serbian novel");
        testBook1.setDescription("Priča o odrastanju i potrazi za slobodom.");
        when(bookRepository.findByDescriptionContainingIgnoreCase("potrazi za slobodom"))
                .thenReturn(List.of(testBook1));

        var result = bookService.searchByCatalogDescription("potrazi za slobodom");

        assertThat(result).isPresent();
        assertThat(result.orElseThrow().exactMatches()).extracting(match -> match.book().getTitle())
                .containsExactly("Serbian novel");
        assertThat(result.orElseThrow().exactMatches().get(0).matchedCriteria())
                .containsExactly("description");
        assertThat(result.orElseThrow().alternatives()).isEmpty();
        verify(bookRepository).findByDescriptionContainingIgnoreCase("potrazi za slobodom");
    }

    @Test
    void searchByCatalogDescription_shouldNotTreatNaturalLanguageFiltersAsDescriptionFragments() {
        assertThat(bookService.searchByCatalogDescription("mystery under $20")).isEmpty();
        verify(bookRepository, never()).findByDescriptionContainingIgnoreCase(anyString());
    }

    @Test
    void getCatalogPage_shouldNormalizeFiltersAndAllowEmptyFilteredResults() {
        when(bookRepository.searchBooks(any(), any(), any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));

        var result = bookService.getCatalogPage(1, null, "  Clean ", " Martin  ", " ");

        assertThat(result.getContent()).isEmpty();
        assertThat(result.getPage()).isEqualTo(1);
        assertThat(result.getTotalElements()).isZero();
        verify(bookRepository).searchBooks(any(), any(), any(), any(Pageable.class));
    }

    @Test
    void getCatalogPage_shouldRejectInvalidPageAndSize() {
        assertThatThrownBy(() -> bookService.getCatalogPage(0, 20))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bookService.getCatalogPage(1, 45))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(bookRepository);
    }

    @Test
    void getCatalogPage_shouldUseConfiguredDefaultAndMaximumSize() {
        ReflectionTestUtils.setField(bookService, "catalogPageSize", 40);
        when(bookRepository.searchBooks(any(), any(), any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(testBook1), PageRequest.of(0, 40), 1));

        var result = bookService.getCatalogPage(1, null);

        assertThat(result.getSize()).isEqualTo(40);
        verify(bookRepository).searchBooks(any(), any(), any(),
                argThat((Pageable pageable) -> pageable.getPageSize() == 40));
    }

    @Test
    void getCatalogPage_shouldCalculateTotalPagesFromCurrentCatalogSize() {
        when(bookRepository.searchBooks(any(), any(), any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(testBook1), PageRequest.of(5, 20), 120));

        var result = bookService.getCatalogPage(6, 20);

        assertThat(result.getPage()).isEqualTo(6);
        assertThat(result.getSize()).isEqualTo(20);
        assertThat(result.getTotalElements()).isEqualTo(120);
        assertThat(result.getTotalPages()).isEqualTo(6);
    }

    @Test
    void getCatalogPage_shouldAllowShortFinalPage() {
        when(bookRepository.searchBooks(any(), any(), any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(testBook1, testBook2, createBook(3L, "Refactoring")),
                        PageRequest.of(3, 20), 63));

        var result = bookService.getCatalogPage(4, 20);

        assertThat(result.getContent()).hasSize(3);
        assertThat(result.getPage()).isEqualTo(4);
        assertThat(result.getTotalPages()).isEqualTo(4);
    }

    @Test
    void getCatalogPage_shouldThrowDedicatedExceptionForMissingPageOrEmptyCatalog() {
        when(bookRepository.searchBooks(any(), any(), any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(4, 20), 62));

        assertThatThrownBy(() -> bookService.getCatalogPage(5, 20))
                .isInstanceOf(CatalogPageNotFoundException.class)
                .hasMessageContaining("Available pages: 4");

        when(bookRepository.searchBooks(any(), any(), any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));
        assertThatThrownBy(() -> bookService.getCatalogPage(1, 20))
                .isInstanceOf(CatalogPageNotFoundException.class);
    }

    private Book createBook(Long id, String title) {
        Book book = new Book();
        book.setId(id);
        book.setTitle(title);
        book.setAuthor("Test Author");
        book.setIsbn("test-isbn-" + id);
        book.setPrice(new BigDecimal("19.99"));
        book.setStockQuantity(1);
        return book;
    }

    @Test
    void testGetBookById_ShouldReturnBookDTO() {
        // Given
        when(bookRepository.findById(1L)).thenReturn(Optional.of(testBook1));

        // When
        BookDTO result = bookService.getBookById(1L);

        // Then
        assertThat(result).isNotNull();
        assertThat(result.getId()).isEqualTo(1L);
        assertThat(result.getTitle()).isEqualTo("Clean Code");
        assertThat(result.getAuthor()).isEqualTo("Robert C. Martin");
        verify(bookRepository).findById(1L);
    }

    @Test
    void testGetBookById_WithNonExistentId_ShouldThrowException() {
        // Given
        when(bookRepository.findById(999L)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> bookService.getBookById(999L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Book not found with id: 999");
        
        verify(bookRepository).findById(999L);
    }

    @Test
    void testGetBookByIsbn_ShouldReturnMatchingBookDTOs() {
        // Given
        when(bookRepository.findByIsbn("978-0"))
                .thenReturn(Arrays.asList(testBook1));

        // When
        List<BookDTO> result = bookService.getBookByIsbn("978-0");

        // Then
        assertThat(result).hasSize(1);
        assertThat(result.get(0).getIsbn()).isEqualTo("978-0-13-235088-4");
        assertThat(result.get(0).getTitle()).isEqualTo("Clean Code");
        verify(bookRepository).findByIsbn("978-0");
    }

    @Test
    void testGetBookByIsbn_WithNonMatchingIsbn_ShouldReturnEmptyList() {
        // Given
        when(bookRepository.findByIsbn("no-match"))
                .thenReturn(Arrays.asList());

        // When
        List<BookDTO> result = bookService.getBookByIsbn("no-match");

        // Then
        assertThat(result).isEmpty();
        verify(bookRepository).findByIsbn("no-match");
    }

    @Test
    void testSearchByAuthor_ShouldReturnMatchingBooks() {
        // Given
        when(bookRepository.findByAuthorContainingIgnoreCase("Martin"))
                .thenReturn(Arrays.asList(testBook1));

        // When
        List<BookDTO> result = bookService.searchByAuthor("Martin");

        // Then
        assertThat(result).hasSize(1);
        assertThat(result.get(0).getAuthor()).contains("Martin");
        verify(bookRepository).findByAuthorContainingIgnoreCase("Martin");
    }

    @Test
    void testSearchByTitle_ShouldReturnMatchingBooks() {
        // Given
        when(bookRepository.findByTitleContainingIgnoreCase("Code"))
                .thenReturn(Arrays.asList(testBook1));

        // When
        List<BookDTO> result = bookService.searchByTitle("Code");

        // Then
        assertThat(result).hasSize(1);
        assertThat(result.get(0).getTitle()).contains("Code");
        verify(bookRepository).findByTitleContainingIgnoreCase("Code");
    }

    @Test
    void testCreateBook_ShouldSaveAndReturnBookDTO() {
        // Given
        when(bookRepository.existsByIsbn(anyString())).thenReturn(false);
        when(bookRepository.save(any(Book.class))).thenReturn(testBook1);

        // When
        BookDTO result = bookService.createBook(testBookDTO1);

        // Then
        assertThat(result).isNotNull();
        assertThat(result.getTitle()).isEqualTo("Clean Code");
        verify(bookRepository).existsByIsbn("978-0-13-235088-4");
        verify(bookRepository).save(any(Book.class));
    }

    @Test
    void testCreateBook_WithExistingIsbn_ShouldThrowException() {
        // Given
        when(bookRepository.existsByIsbn("978-0-13-235088-4")).thenReturn(true);

        // When & Then
        assertThatThrownBy(() -> bookService.createBook(testBookDTO1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Book with ISBN 978-0-13-235088-4 already exists");
        
        verify(bookRepository).existsByIsbn("978-0-13-235088-4");
        verify(bookRepository, never()).save(any(Book.class));
    }

    @Test
    void testUpdateBook_ShouldModifyAndReturnBookDTO() {
        // Given
        BookDTO updatedDTO = new BookDTO();
        updatedDTO.setTitle("Clean Code - Updated");
        updatedDTO.setAuthor("Robert C. Martin");
        updatedDTO.setIsbn("978-0-13-235088-4");
        updatedDTO.setPrice(new BigDecimal("45.99"));
        updatedDTO.setDescription("Updated description");

        when(bookRepository.findById(1L)).thenReturn(Optional.of(testBook1));
        when(bookRepository.save(any(Book.class))).thenReturn(testBook1);

        // When
        BookDTO result = bookService.updateBook(1L, updatedDTO);

        // Then
        assertThat(result).isNotNull();
        verify(bookRepository).findById(1L);
        verify(bookRepository).save(any(Book.class));
    }

    @Test
    void testUpdateBook_WithNonExistentId_ShouldThrowException() {
        // Given
        when(bookRepository.findById(999L)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> bookService.updateBook(999L, testBookDTO1))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Book not found with id: 999");
        
        verify(bookRepository).findById(999L);
        verify(bookRepository, never()).save(any(Book.class));
    }

    @Test
    void testUpdateBook_WithDifferentIsbnThatAlreadyExists_ShouldThrowException() {
        // Given
        BookDTO updatedDTO = new BookDTO();
        updatedDTO.setTitle("Clean Code");
        updatedDTO.setAuthor("Robert C. Martin");
        updatedDTO.setIsbn("978-0-13-595705-9"); // Different ISBN that already exists
        updatedDTO.setPrice(new BigDecimal("42.99"));

        when(bookRepository.findById(1L)).thenReturn(Optional.of(testBook1));
        when(bookRepository.existsByIsbn("978-0-13-595705-9")).thenReturn(true);

        // When & Then
        assertThatThrownBy(() -> bookService.updateBook(1L, updatedDTO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Book with ISBN 978-0-13-595705-9 already exists");
        
        verify(bookRepository).findById(1L);
        verify(bookRepository).existsByIsbn("978-0-13-595705-9");
        verify(bookRepository, never()).save(any(Book.class));
    }

    @Test
    void testUpdateBook_WithSameIsbn_ShouldNotCheckExistence() {
        // Given
        BookDTO updatedDTO = new BookDTO();
        updatedDTO.setTitle("Clean Code - Updated");
        updatedDTO.setAuthor("Robert C. Martin");
        updatedDTO.setIsbn("978-0-13-235088-4"); // Same ISBN
        updatedDTO.setPrice(new BigDecimal("45.99"));

        when(bookRepository.findById(1L)).thenReturn(Optional.of(testBook1));
        when(bookRepository.save(any(Book.class))).thenReturn(testBook1);

        // When
        BookDTO result = bookService.updateBook(1L, updatedDTO);

        // Then
        assertThat(result).isNotNull();
        verify(bookRepository).findById(1L);
        verify(bookRepository, never()).existsByIsbn(anyString());
        verify(bookRepository).save(any(Book.class));
    }

    @Test
    void testDeleteBook_ShouldRemoveBook() {
        // Given
        when(bookRepository.existsById(1L)).thenReturn(true);
        doNothing().when(bookRepository).deleteById(1L);

        // When
        bookService.deleteBook(1L);

        // Then
        verify(bookRepository).existsById(1L);
        verify(bookRepository).deleteById(1L);
    }

    @Test
    void testDeleteBook_WithNonExistentId_ShouldThrowException() {
        // Given
        when(bookRepository.existsById(999L)).thenReturn(false);

        // When & Then
        assertThatThrownBy(() -> bookService.deleteBook(999L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Book not found with id: 999");
        
        verify(bookRepository).existsById(999L);
        verify(bookRepository, never()).deleteById(any());
    }

    @Test
    void testCreateBook_WithValidData_ShouldCreateBook() {
        // Given
        BookDTO newBookDTO = new BookDTO();
        newBookDTO.setTitle("Test Book");
        newBookDTO.setAuthor("Test Author");
        newBookDTO.setIsbn("111-1-11-111111-1");
        newBookDTO.setPrice(new BigDecimal("25.99"));

        Book savedBook = new Book();
        savedBook.setId(3L);
        savedBook.setTitle("Test Book");
        savedBook.setAuthor("Test Author");
        savedBook.setIsbn("111-1-11-111111-1");
        savedBook.setPrice(new BigDecimal("25.99"));
        savedBook.setStockQuantity(0);

        when(bookRepository.existsByIsbn(anyString())).thenReturn(false);
        when(bookRepository.save(any(Book.class))).thenReturn(savedBook);

        // When
        BookDTO result = bookService.createBook(newBookDTO);

        // Then
        assertThat(result).isNotNull();
        assertThat(result.getTitle()).isEqualTo("Test Book");
        verify(bookRepository).save(any(Book.class));
    }

    @Test
    void testSearchByAuthor_WithNoResults_ShouldReturnEmptyList() {
        // Given
        when(bookRepository.findByAuthorContainingIgnoreCase("NonExistent"))
                .thenReturn(Arrays.asList());

        // When
        List<BookDTO> result = bookService.searchByAuthor("NonExistent");

        // Then
        assertThat(result).isEmpty();
        verify(bookRepository).findByAuthorContainingIgnoreCase("NonExistent");
    }

    @Test
    void testSearchByTitle_WithNoResults_ShouldReturnEmptyList() {
        // Given
        when(bookRepository.findByTitleContainingIgnoreCase("NonExistent"))
                .thenReturn(Arrays.asList());

        // When
        List<BookDTO> result = bookService.searchByTitle("NonExistent");

        // Then
        assertThat(result).isEmpty();
        verify(bookRepository).findByTitleContainingIgnoreCase("NonExistent");
    }
}
