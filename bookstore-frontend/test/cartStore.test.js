import { beforeEach, describe, it } from 'node:test'
import assert from 'node:assert/strict'
import { createPinia, setActivePinia } from 'pinia'
import { useCartStore } from '../src/stores/cartStore.js'
import { useAuthStore } from '../src/stores/authStore.js'
import en from '../src/i18n/locales/en.js'
import sr from '../src/i18n/locales/sr.js'

const book = {
  id: 42,
  title: 'Test Book',
  author: 'Test Author',
  isbn: '1234567890',
  price: 12.5,
  stockQuantity: 2
}

describe('cart stock limits', () => {
  it('has inventory alert messages in both supported languages', () => {
    assert.match(en.books.inventoryAlertTitle, /Low-stock alert/)
    assert.match(en.books.inventoryAlertItem, /\{stock\} in stock/)
    assert.match(sr.books.inventoryAlertTitle, /Upozorenje za malu zalihu/)
    assert.match(sr.books.inventoryAlertItem, /na stanju: \{stock\}/)
  })

  beforeEach(() => {
    const values = new Map()
    globalThis.localStorage = {
      getItem: key => values.get(key) ?? null,
      setItem: (key, value) => values.set(key, String(value)),
      removeItem: key => values.delete(key)
    }
    setActivePinia(createPinia())
  })

  it('allows adding up to available stock and rejects the next copy', () => {
    const cart = useCartStore()

    assert.deepEqual(cart.addToCart(book), { success: true })
    assert.deepEqual(cart.addToCart(book), { success: true })
    assert.deepEqual(cart.addToCart(book), { success: false, availableStock: 2 })
    assert.equal(cart.cartItems[0].quantity, 2)
  })

  it('rejects a cart quantity above stock and returns the localized-message parameters', () => {
    const cart = useCartStore()
    cart.addToCart(book)

    assert.deepEqual(cart.updateQuantity(book.id, 3), {
      success: false,
      availableStock: 2,
      title: book.title
    })
    assert.equal(cart.cartItems[0].quantity, 1)
  })

  it('has a stock-limit message in both supported languages', () => {
    assert.match(en.cart.stockLimit, /only \{stock\} available/)
    assert.match(sr.cart.stockLimit, /dostupna količina je \{stock\}/)
  })

  it('keeps a guest cart when signing in and clears it when switching accounts', () => {
    const originalWindow = globalThis.window
    const originalDocument = globalThis.document
    const originalSetTimeout = globalThis.setTimeout
    const originalClearTimeout = globalThis.clearTimeout
    globalThis.window = { addEventListener() {}, removeEventListener() {} }
    globalThis.document = {
      visibilityState: 'visible',
      addEventListener() {},
      removeEventListener() {}
    }
    globalThis.setTimeout = () => 1
    globalThis.clearTimeout = () => {}

    try {
      const cart = useCartStore()
      const auth = useAuthStore()
      const token = createToken({
        exp: Math.floor((Date.now() + 60_000) / 1000),
        session_expires_at: Date.now() + 60_000
      })
      cart.addToCart(book)

      auth.setAuth(token, { id: 1 })
      assert.equal(cart.cartItems.length, 1)

      auth.setAuth(token, { id: 2 })
      assert.equal(cart.cartItems.length, 0)
      auth.logout({ revokeServer: false })
    } finally {
      globalThis.window = originalWindow
      globalThis.document = originalDocument
      globalThis.setTimeout = originalSetTimeout
      globalThis.clearTimeout = originalClearTimeout
    }
  })

  it('explains sign-in is required at checkout in both supported languages', () => {
    assert.match(en.cart.signInAtCheckout, /Sign in will be required/)
    assert.match(sr.cart.signInAtCheckout, /će biti potrebna prijava/)
  })
})

const createToken = (payload) => {
  const encodedPayload = Buffer.from(JSON.stringify(payload)).toString('base64url')
  return `header.${encodedPayload}.signature`
}
