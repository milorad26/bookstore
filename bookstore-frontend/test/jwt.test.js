import { describe, it } from 'node:test'
import assert from 'node:assert/strict'
import { getTokenExpiration, isTokenExpired } from '../src/utils/jwt.js'

const createToken = (payload) => {
  const encodedPayload = Buffer.from(JSON.stringify(payload)).toString('base64url')
  return `header.${encodedPayload}.signature`
}

describe('session token expiration', () => {
  it('rejects legacy access tokens without an inactivity deadline', () => {
    const token = createToken({ exp: Math.floor(Date.now() / 1000) + 60 })

    assert.equal(isTokenExpired(token), true)
    assert.equal(getTokenExpiration(token), null)
  })

  it('expires a token at its inactivity deadline even if access expiry is later', () => {
    const now = Date.now()
    const token = createToken({
      exp: Math.floor((now + 60_000) / 1000),
      session_expires_at: now - 1
    })

    assert.equal(isTokenExpired(token), true)
  })

  it('uses the earlier access or session deadline for the local timer', () => {
    const now = Date.now()
    const sessionDeadline = now + 30_000
    const token = createToken({
      exp: Math.floor((now + 60_000) / 1000),
      session_expires_at: sessionDeadline
    })

    assert.equal(isTokenExpired(token), false)
    assert.equal(getTokenExpiration(token), sessionDeadline)
  })
})
