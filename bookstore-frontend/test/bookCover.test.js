import { describe, it } from 'node:test'
import assert from 'node:assert/strict'
import { getBookCoverUrl, handleBookCoverError } from '../src/utils/bookCover.js'

describe('book cover loading helpers', () => {
  it('uses the medium Open Library cover for catalog thumbnails', () => {
    assert.equal(
      getBookCoverUrl('9780593135211'),
      'https://covers.openlibrary.org/b/isbn/9780593135211-M.jpg'
    )
  })

  it('uses a local fallback when there is no ISBN', () => {
    assert.match(getBookCoverUrl(null), /^data:image\/svg\+xml,/)
  })

  it('replaces a failed cover with a local fallback without another network request', () => {
    const image = { src: getBookCoverUrl('9780593135211') }

    handleBookCoverError({ currentTarget: image })

    assert.match(image.src, /^data:image\/svg\+xml,/)
  })
})
