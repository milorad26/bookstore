package com.bookstore.service;

import com.bookstore.dto.BookDTO;
import com.bookstore.dto.BookPageDTO;
import com.bookstore.dto.AiBookSearchCriteria;
import com.bookstore.dto.AiBookSearchResponse;
import com.bookstore.dto.AiBookSearchResult;
import com.bookstore.exception.CatalogPageNotFoundException;
import com.bookstore.model.Book;
import com.bookstore.repository.BookRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Comparator;
import java.util.Optional;
import java.util.stream.IntStream;
import com.bookstore.exception.ResourceNotFoundException;
import java.util.Locale;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class BookService {

    private static final Pattern SINGLE_TITLE_TERM = Pattern.compile("(?U)[\\p{L}\\p{M}\\p{N}]+");
    private static final Pattern TITLE_FRAGMENT = Pattern.compile(
            "(?U)[\\p{L}\\p{M}\\p{N}]+(?:\\s+[\\p{L}\\p{M}\\p{N}]+)*");
    private static final int MIN_TITLE_TERM_LENGTH = 4;

    private static final Map<String, String> GENRE_SYNONYMS = Map.ofEntries(
            Map.entry("mysteries", "mystery"),
            Map.entry("detective", "mystery"),
            Map.entry("detective stories", "mystery"),
            Map.entry("sci fi", "science fiction"),
            Map.entry("scifi", "science fiction"),
            Map.entry("space fiction", "science fiction"),
            Map.entry("romantic fiction", "romance"),
            Map.entry("kids books", "children"));

    private final BookRepository bookRepository;
    private final MessageSource messageSource;

    @Value("${catalog.page-size}")
    private int catalogPageSize;

    public List<BookDTO> getAllBooks() {
        return bookRepository.findAll().stream()
                .map(this::convertToDTO)
                .toList();
    }

    public AiBookSearchResponse searchBooks(AiBookSearchCriteria criteria) {
        List<String> catalogCategories = bookRepository.findDistinctCategories();
        List<String> catalogAuthors = bookRepository.findDistinctAuthors();
        AiBookSearchCriteria normalized = normalizeAiCriteria(criteria,
                catalogCategories == null ? List.of() : catalogCategories,
                catalogAuthors == null ? List.of() : catalogAuthors);
        var pageable = PageRequest.of(0, 50,
                Sort.by("title").ascending().and(Sort.by("id").ascending()));
        List<Book> exactMatches = searchByCriteria(normalized, pageable).getContent();
        if (!exactMatches.isEmpty()) {
            return new AiBookSearchResponse(toAiResults(exactMatches, normalized), List.of());
        }
        if (normalized.title() != null) {
            return new AiBookSearchResponse(List.of(), List.of());
        }

        Map<Long, Book> alternatives = new LinkedHashMap<>();
        if (normalized.category() != null) {
            addBooks(alternatives, searchByCriteria(withSoftCriteria(normalized, List.of(), normalized.category()),
                    pageable).getContent());
        }
        if (!normalized.keywords().isEmpty()) {
            addBooks(alternatives, searchByCriteria(withSoftCriteria(normalized, normalized.keywords(), null),
                    pageable).getContent());
        }
        boolean hasHardConstraints = normalized.minPrice() != null
                || normalized.maxPrice() != null || normalized.inStockOnly() != null;
        if (alternatives.isEmpty() && hasHardConstraints
                && (!normalized.keywords().isEmpty() || normalized.category() != null)) {
            addBooks(alternatives, searchByCriteria(withSoftCriteria(normalized, List.of(), null),
                    pageable).getContent());
        }

        List<Book> limitedAlternatives = alternatives.values().stream().limit(20).toList();
        return new AiBookSearchResponse(List.of(), toAiResults(limitedAlternatives, normalized));
    }

    public Optional<AiBookSearchResponse> searchByCatalogTitle(String query) {
        if (query == null || query.isBlank()) {
            return Optional.empty();
        }

        String titleQuery = query.trim();
        List<Book> books = bookRepository.findByTitleIgnoreCase(titleQuery);
        if (books.isEmpty() && isTitleFragment(titleQuery)) {
            books = bookRepository.findByTitleContainingIgnoreCase(titleQuery);
        }

        List<AiBookSearchResult> matches = books.stream()
                .map(book -> new AiBookSearchResult(convertToDTO(book), List.of("title")))
                .toList();
        return matches.isEmpty()
                ? Optional.empty()
                : Optional.of(new AiBookSearchResponse(matches, List.of()));
    }

    public Optional<AiBookSearchResponse> searchByCatalogDescription(String query) {
        if (query == null || query.isBlank() || !isTitleFragment(query.trim())) {
            return Optional.empty();
        }

        List<Book> books = bookRepository.findByDescriptionContainingIgnoreCase(query.trim());
        List<AiBookSearchResult> matches = books.stream()
                .map(book -> new AiBookSearchResult(convertToDTO(book), List.of("description")))
                .toList();
        return matches.isEmpty()
                ? Optional.empty()
                : Optional.of(new AiBookSearchResponse(matches, List.of()));
    }

    private boolean isTitleFragment(String query) {
        if (!TITLE_FRAGMENT.matcher(query).matches()) {
            return false;
        }
        return java.util.Arrays.stream(query.split("\\s+"))
                .filter(term -> SINGLE_TITLE_TERM.matcher(term).matches())
                .anyMatch(term -> term.codePointCount(0, term.length()) >= MIN_TITLE_TERM_LENGTH);
    }

    private org.springframework.data.domain.Page<Book> searchByCriteria(
            AiBookSearchCriteria criteria, org.springframework.data.domain.Pageable pageable) {
        return bookRepository.searchBooksByCriteria(
                criteria.keywords(), criteria.title(), criteria.author(), criteria.category(),
                criteria.minPrice(), criteria.minPriceIsInclusive(),
                criteria.maxPrice(), criteria.maxPriceIsInclusive(),
                criteria.inStockOnly(), pageable);
    }

    private AiBookSearchCriteria withSoftCriteria(
            AiBookSearchCriteria criteria, List<String> keywords, String category) {
        return new AiBookSearchCriteria(keywords, criteria.title(), criteria.author(), category,
                criteria.minPrice(), criteria.maxPrice(),
                criteria.minPriceInclusive(), criteria.maxPriceInclusive(), criteria.inStockOnly());
    }

    private void addBooks(Map<Long, Book> destination, List<Book> books) {
        books.forEach(book -> destination.putIfAbsent(book.getId(), book));
    }

    private List<AiBookSearchResult> toAiResults(List<Book> books, AiBookSearchCriteria criteria) {
        return books.stream()
                .sorted(Comparator
                        .comparingInt((Book book) -> relevanceScore(book, criteria)).reversed()
                        .thenComparing(Book::getTitle, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(Book::getId))
                .map(book -> new AiBookSearchResult(convertToDTO(book), matchedCriteria(book, criteria)))
                .toList();
    }

    private int relevanceScore(Book book, AiBookSearchCriteria criteria) {
        int score = 0;
        if (criteria.title() != null && containsIgnoreCase(book.getTitle(), criteria.title())) {
            score += normalizeText(book.getTitle()).equals(normalizeText(criteria.title())) ? 10_000 : 9_500;
        }
        if (criteria.author() != null && containsIgnoreCase(book.getAuthor(), criteria.author())) {
            score += normalizeText(book.getAuthor()).equals(normalizeText(criteria.author())) ? 9_000 : 8_500;
        }
        if (criteria.category() != null && containsIgnoreCase(book.getCategory(), criteria.category())) {
            score += normalizeText(book.getCategory()).equals(normalizeText(criteria.category())) ? 8_000 : 7_500;
        }

        List<String> keywords = criteria.keywords() == null ? List.of() : criteria.keywords();
        boolean titleKeywordMatch = keywords.stream().anyMatch(keyword -> containsIgnoreCase(book.getTitle(), keyword));
        boolean categoryKeywordMatch = keywords.stream().anyMatch(keyword -> containsIgnoreCase(book.getCategory(), keyword));
        boolean authorKeywordMatch = keywords.stream().anyMatch(keyword -> containsIgnoreCase(book.getAuthor(), keyword));
        boolean descriptionKeywordMatch = keywords.stream()
                .anyMatch(keyword -> containsIgnoreCase(book.getDescription(), keyword));

        score += IntStream.of(
                        titleKeywordMatch ? 6000 : 0,
                        categoryKeywordMatch ? 5000 : 0,
                        authorKeywordMatch ? 4000 : 0,
                        descriptionKeywordMatch ? 1000 : 0)
                .max()
                .orElse(0);
        return score;
    }

    private List<String> matchedCriteria(Book book, AiBookSearchCriteria criteria) {
        List<String> matched = new ArrayList<>();
        if (criteria.keywords() != null && criteria.keywords().stream().anyMatch(keyword ->
                containsIgnoreCase(book.getTitle(), keyword)
                        || containsIgnoreCase(book.getAuthor(), keyword)
                        || containsIgnoreCase(book.getDescription(), keyword)
                        || containsIgnoreCase(book.getCategory(), keyword))) {
            matched.add("keywords");
        }
        if (criteria.title() != null && containsIgnoreCase(book.getTitle(), criteria.title())) {
            matched.add("title");
        }
        if (criteria.author() != null && containsIgnoreCase(book.getAuthor(), criteria.author())) {
            matched.add("author");
        }
        if (criteria.category() != null
                && containsIgnoreCase(book.getCategory(), criteria.category())) {
            matched.add("category");
        }
        if (criteria.minPrice() != null || criteria.maxPrice() != null) {
            matched.add("price");
        }
        if (criteria.inStockOnly() != null) {
            matched.add("availability");
        }
        return matched;
    }

    private boolean containsIgnoreCase(String value, String query) {
        return value != null && query != null
                && value.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT));
    }

    private AiBookSearchCriteria normalizeAiCriteria(
            AiBookSearchCriteria criteria, List<String> categories, List<String> authors) {
        List<String> keywords = criteria.keywords() == null ? List.of()
                : criteria.keywords().stream()
                        .filter(keyword -> keyword != null && !keyword.isBlank())
                        .map(keyword -> normalizeGenreTerm(keyword, categories))
                        .limit(8)
                        .toList();
        String category = criteria.category() == null || criteria.category().isBlank()
                ? null : normalizeGenreTerm(criteria.category(), categories);
        String title = criteria.title() == null || criteria.title().isBlank() ? null : criteria.title().trim();
        String author = normalizeAuthor(criteria.author(), authors);
        return new AiBookSearchCriteria(keywords, title, author, category, criteria.minPrice(), criteria.maxPrice(),
                criteria.minPriceInclusive(), criteria.maxPriceInclusive(), criteria.inStockOnly());
    }

    private String normalizeAuthor(String requestedAuthor, List<String> authors) {
        if (requestedAuthor == null || requestedAuthor.isBlank()) {
            return null;
        }
        String normalizedRequest = normalizeText(requestedAuthor);
        return authors.stream()
                .filter(catalogAuthor -> isOneEditApart(normalizedRequest, normalizeText(catalogAuthor)))
                .findFirst()
                .orElse(requestedAuthor.trim());
    }

    private String normalizeGenreTerm(String value, List<String> categories) {
        String normalized = normalizeText(value);
        String canonical = GENRE_SYNONYMS.getOrDefault(normalized, normalized);
        for (String category : categories) {
            String normalizedCategory = normalizeText(category);
            String canonicalCategory = GENRE_SYNONYMS.getOrDefault(normalizedCategory, normalizedCategory);
            if (canonical.equals(canonicalCategory) || (normalized.length() >= 5
                    && isOneEditApart(normalized, normalizedCategory))) {
                return category;
            }
        }
        return canonical;
    }

    private String normalizeText(String value) {
        return value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
    }

    private boolean isOneEditApart(String first, String second) {
        if (first.equals(second) || Math.abs(first.length() - second.length()) > 1) {
            return first.equals(second);
        }
        int firstIndex = 0;
        int secondIndex = 0;
        int edits = 0;
        while (firstIndex < first.length() && secondIndex < second.length()) {
            if (first.charAt(firstIndex) == second.charAt(secondIndex)) {
                firstIndex++;
                secondIndex++;
                continue;
            }
            if (++edits > 1) {
                return false;
            }
            if (firstIndex + 1 < first.length() && secondIndex + 1 < second.length()
                    && first.charAt(firstIndex) == second.charAt(secondIndex + 1)
                    && first.charAt(firstIndex + 1) == second.charAt(secondIndex)) {
                firstIndex += 2;
                secondIndex += 2;
            } else if (first.length() > second.length()) {
                firstIndex++;
            } else if (second.length() > first.length()) {
                secondIndex++;
            } else {
                firstIndex++;
                secondIndex++;
            }
        }
        return edits + (firstIndex < first.length() || secondIndex < second.length() ? 1 : 0) <= 1;
    }

    public BookPageDTO getCatalogPage(int page, Integer requestedSize) {
        return getCatalogPage(page, requestedSize, null, null, null);
    }

    public BookPageDTO getCatalogPage(int page, Integer requestedSize,
                                      String title, String author, String isbn) {
        if (page < 1) {
            throw new IllegalArgumentException("Page number must be at least 1");
        }
        int size = requestedSize == null ? catalogPageSize : requestedSize;
        if (size < 1 || size > catalogPageSize) {
            throw new IllegalArgumentException(
                    "Page size must be between 1 and the configured maximum of "
                            + catalogPageSize + " books");
        }

        String titleFilter = normalizeFilter(title);
        String authorFilter = normalizeFilter(author);
        String isbnFilter = normalizeFilter(isbn);
        boolean filtered = titleFilter != null || authorFilter != null || isbnFilter != null;
        Page<Book> bookPage = bookRepository.searchBooks(
                titleFilter, authorFilter, isbnFilter,
                PageRequest.of(page - 1, size, Sort.by("title").ascending().and(Sort.by("id").ascending())));
        if ((page > bookPage.getTotalPages() && !(filtered && page == 1 && bookPage.isEmpty()))
                || (bookPage.isEmpty() && !filtered)) {
            throw new CatalogPageNotFoundException(
                    "Catalog page " + page + " does not exist. Available pages: " + bookPage.getTotalPages());
        }

        return new BookPageDTO(
                bookPage.getContent().stream().map(this::convertToDTO).toList(),
                page,
                bookPage.getSize(),
                bookPage.getTotalElements(),
                bookPage.getTotalPages());
    }

    private String normalizeFilter(String filter) {
        return filter == null || filter.isBlank() ? null : filter.trim();
    }

    public List<BookDTO> getLowStockBooks(int threshold) {
        if (threshold < 0) {
            throw new IllegalArgumentException("Stock threshold cannot be negative");
        }
        return bookRepository.findLowStockBooks(threshold).stream()
                .map(this::convertToDTO)
                .toList();
    }

    public BookDTO getBookById(Long id) {
        Locale locale = LocaleContextHolder.getLocale();
        Book book = bookRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                    messageSource.getMessage("book.notfound.id", new Object[]{id}, locale)));
        return convertToDTO(book);
    }

    public List<BookDTO> getBookByIsbn(String isbn) {
        return bookRepository.findByIsbn(isbn).stream()
                .map(this::convertToDTO)
                .toList();
    }

    public List<BookDTO> searchByAuthor(String author) {
        return bookRepository.findByAuthorContainingIgnoreCase(author).stream()
                .map(this::convertToDTO)
                .toList();
    }

    public List<BookDTO> searchByTitle(String title) {
        return bookRepository.findByTitleContainingIgnoreCase(title).stream()
                .map(this::convertToDTO)
                .toList();
    }

    @Transactional
    public BookDTO createBook(BookDTO bookDTO) {
        Locale locale = LocaleContextHolder.getLocale();
        if (bookRepository.existsByIsbn(bookDTO.getIsbn())) {
            String message = messageSource.getMessage("book.isbn.exists", 
                new Object[]{bookDTO.getIsbn()}, locale);
            throw new IllegalArgumentException(message);
        }
        Book book = convertToEntity(bookDTO);
        Book savedBook = bookRepository.save(book);
        return convertToDTO(savedBook);
    }

    @Transactional
    public BookDTO updateBook(Long id, BookDTO bookDTO) {
        Locale locale = LocaleContextHolder.getLocale();
        Book existingBook = bookRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                    messageSource.getMessage("book.notfound.id", new Object[]{id}, locale)));

        // Check if ISBN is being changed and if new ISBN already exists
        if (!existingBook.getIsbn().equals(bookDTO.getIsbn()) 
            && bookRepository.existsByIsbn(bookDTO.getIsbn())) {
            String message = messageSource.getMessage("book.isbn.exists", 
                new Object[]{bookDTO.getIsbn()}, locale);
            throw new IllegalArgumentException(message);
        }

        existingBook.setTitle(bookDTO.getTitle());
        existingBook.setAuthor(bookDTO.getAuthor());
        existingBook.setIsbn(bookDTO.getIsbn());
        existingBook.setPrice(bookDTO.getPrice());
        existingBook.setDescription(bookDTO.getDescription());
        existingBook.setCategory(bookDTO.getCategory());
        if (bookDTO.getStockQuantity() != null) {
            existingBook.setStockQuantity(bookDTO.getStockQuantity());
        }

        Book updatedBook = bookRepository.save(existingBook);
        return convertToDTO(updatedBook);
    }

    @Transactional
    public void deleteBook(Long id) {
        Locale locale = LocaleContextHolder.getLocale();
        if (!bookRepository.existsById(id)) {
            throw new ResourceNotFoundException(
                messageSource.getMessage("book.notfound.id", new Object[]{id}, locale));
        }
        bookRepository.deleteById(id);
    }

    private BookDTO convertToDTO(Book book) {
        BookDTO dto = new BookDTO();
        dto.setId(book.getId());
        dto.setTitle(book.getTitle());
        dto.setAuthor(book.getAuthor());
        dto.setIsbn(book.getIsbn());
        dto.setPrice(book.getPrice());
        dto.setDescription(book.getDescription());
        dto.setCategory(book.getCategory());
        dto.setStockQuantity(book.getStockQuantity());
        dto.setAverageRating(book.getAverageRating());
        dto.setReviewCount(book.getReviewCount());
        return dto;
    }

    private Book convertToEntity(BookDTO dto) {
        Book book = new Book();
        book.setTitle(dto.getTitle());
        book.setAuthor(dto.getAuthor());
        book.setIsbn(dto.getIsbn());
        book.setPrice(dto.getPrice());
        book.setDescription(dto.getDescription());
        book.setCategory(dto.getCategory());
        book.setStockQuantity(dto.getStockQuantity() != null ? dto.getStockQuantity() : 0);
        return book;
    }
}
