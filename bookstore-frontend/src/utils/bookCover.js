const FALLBACK_BOOK_COVER = `data:image/svg+xml,${encodeURIComponent(
  '<svg xmlns="http://www.w3.org/2000/svg" width="200" height="300" viewBox="0 0 200 300"><rect width="200" height="300" fill="#e9ecef"/><path d="M56 72h88v112H56z" fill="#adb5bd"/><path d="M69 91h62M69 108h62M69 125h45" stroke="#f8f9fa" stroke-width="6"/><text x="100" y="220" fill="#495057" font-family="sans-serif" font-size="16" text-anchor="middle">No cover</text></svg>'
)}`

export const getBookCoverUrl = (isbn) => {
  return isbn ? `https://covers.openlibrary.org/b/isbn/${isbn}-M.jpg` : FALLBACK_BOOK_COVER
}

export const handleBookCoverError = (event) => {
  const image = event.currentTarget
  if (image.src !== FALLBACK_BOOK_COVER) image.src = FALLBACK_BOOK_COVER
}
