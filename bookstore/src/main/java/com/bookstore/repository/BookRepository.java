package com.bookstore.repository;

import com.bookstore.model.Book;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Repository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;

import java.util.List;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Optional;
import java.math.BigDecimal;
import jakarta.persistence.criteria.Predicate;

@Repository
public interface BookRepository extends JpaRepository<Book, Long>, JpaSpecificationExecutor<Book> {

    default Page<Book> searchBooks(String title, String author, String isbn, Pageable pageable) {
        Specification<Book> specification = (root, query, criteriaBuilder) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (title != null && !title.isBlank()) {
                predicates.add(criteriaBuilder.like(criteriaBuilder.lower(root.<String>get("title")),
                        "%" + title.trim().toLowerCase(Locale.ROOT) + "%"));
            }
            if (author != null && !author.isBlank()) {
                predicates.add(criteriaBuilder.like(criteriaBuilder.lower(root.<String>get("author")),
                        "%" + author.trim().toLowerCase(Locale.ROOT) + "%"));
            }
            if (isbn != null && !isbn.isBlank()) {
                predicates.add(criteriaBuilder.like(criteriaBuilder.lower(root.<String>get("isbn")),
                        "%" + isbn.trim().toLowerCase(Locale.ROOT) + "%"));
            }
            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };
        return findAll(specification, pageable);
    }

    default Page<Book> searchBooksByCriteria(List<String> keywords, String title, String author, String category,
                                             BigDecimal minPrice, boolean minPriceInclusive,
                                             BigDecimal maxPrice, boolean maxPriceInclusive,
                                             Boolean inStockOnly, Pageable pageable) {
        Specification<Book> specification = (root, query, criteriaBuilder) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (keywords != null && !keywords.isEmpty()) {
                List<Predicate> keywordPredicates = new ArrayList<>();
                for (String keyword : keywords) {
                    if (keyword == null || keyword.isBlank()) {
                        continue;
                    }
                    String pattern = "%" + keyword.trim().toLowerCase(Locale.ROOT) + "%";
                    keywordPredicates.add(criteriaBuilder.or(
                            criteriaBuilder.like(criteriaBuilder.lower(root.<String>get("title")), pattern),
                            criteriaBuilder.like(criteriaBuilder.lower(root.<String>get("author")), pattern),
                            criteriaBuilder.like(criteriaBuilder.lower(root.<String>get("description")), pattern),
                            criteriaBuilder.like(criteriaBuilder.lower(root.<String>get("category")), pattern)));
                }
                if (!keywordPredicates.isEmpty()) {
                    predicates.add(criteriaBuilder.or(keywordPredicates.toArray(Predicate[]::new)));
                }
            }
            if (title != null && !title.isBlank()) {
                predicates.add(criteriaBuilder.like(criteriaBuilder.lower(root.<String>get("title")),
                        "%" + title.trim().toLowerCase(Locale.ROOT) + "%"));
            }
            if (author != null && !author.isBlank()) {
                predicates.add(criteriaBuilder.like(criteriaBuilder.lower(root.<String>get("author")),
                        "%" + author.trim().toLowerCase(Locale.ROOT) + "%"));
            }
            if (category != null && !category.isBlank()) {
                predicates.add(criteriaBuilder.like(criteriaBuilder.lower(root.<String>get("category")),
                        "%" + category.toLowerCase(Locale.ROOT) + "%"));
            }
            if (minPrice != null) {
                predicates.add(minPriceInclusive
                        ? criteriaBuilder.greaterThanOrEqualTo(root.get("price"), minPrice)
                        : criteriaBuilder.greaterThan(root.get("price"), minPrice));
            }
            if (maxPrice != null) {
                predicates.add(maxPriceInclusive
                        ? criteriaBuilder.lessThanOrEqualTo(root.get("price"), maxPrice)
                        : criteriaBuilder.lessThan(root.get("price"), maxPrice));
            }
            if (inStockOnly != null) {
                predicates.add(inStockOnly
                        ? criteriaBuilder.greaterThan(root.<Integer>get("stockQuantity"), 0)
                        : criteriaBuilder.equal(criteriaBuilder.coalesce(root.<Integer>get("stockQuantity"), 0), 0));
            }
            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };
        return findAll(specification, pageable);
    }

    @Query("select distinct b.category from Book b where b.category is not null and trim(b.category) <> ''")
    List<String> findDistinctCategories();

    @Query("select distinct b.author from Book b where b.author is not null and trim(b.author) <> ''")
    List<String> findDistinctAuthors();

    @Query("select b from Book b where lower(b.isbn) like lower(concat('%', :isbn, '%'))")
    List<Book> findByIsbn(@Param("isbn") String isbn);

    List<Book> findByAuthorContainingIgnoreCase(String author);

    List<Book> findByTitleContainingIgnoreCase(String title);

    List<Book> findByTitleIgnoreCase(String title);

    List<Book> findByDescriptionContainingIgnoreCase(String description);

    Optional<Book> findByTitleAndAuthor(String title, String author);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Book b where b.title = :title and b.author = :author")
    Optional<Book> findByTitleAndAuthorForUpdate(@Param("title") String title,
                                                 @Param("author") String author);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Book b where b.id = :id")
    Optional<Book> findByIdForUpdate(@Param("id") Long id);

    boolean existsByIsbn(String isbn);

    @Query("select b from Book b where b.stockQuantity <= :threshold order by b.stockQuantity asc")
    List<Book> findLowStockBooks(@Param("threshold") Integer threshold);
}
