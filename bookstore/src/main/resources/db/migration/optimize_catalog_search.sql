-- PostgreSQL indexes for case-insensitive substring catalog searches.
-- Run this migration on PostgreSQL; the pg_trgm operator is used by
-- lower(title/author/isbn) LIKE lower('%term%') predicates.
CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX IF NOT EXISTS idx_books_title_trgm
    ON books USING gin (lower(title) gin_trgm_ops);

CREATE INDEX IF NOT EXISTS idx_books_author_trgm
    ON books USING gin (lower(author) gin_trgm_ops);

CREATE INDEX IF NOT EXISTS idx_books_isbn_trgm
    ON books USING gin (lower(isbn) gin_trgm_ops);

CREATE INDEX IF NOT EXISTS idx_books_title_id
    ON books (title ASC, id ASC);

CREATE INDEX IF NOT EXISTS idx_books_author
    ON books (author);
