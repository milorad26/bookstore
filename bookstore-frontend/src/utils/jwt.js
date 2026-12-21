/**
 * Decode JWT token without verification (for frontend use only)
 * @param {string} token - JWT token
 * @returns {object|null} Decoded payload or null if invalid
 */
export function decodeToken(token) {
  if (!token) return null
  
  try {
    const parts = token.split('.')
    if (parts.length !== 3) return null
    
    const payload = parts[1]
    const decoded = JSON.parse(atob(payload.replace(/-/g, '+').replace(/_/g, '/')))
    return decoded
  } catch (error) {
    return null
  }
}

/**
 * Check if JWT token is expired
 * @param {string} token - JWT token
 * @returns {boolean} true if expired, false if still valid
 */
export function isTokenExpired(token) {
  const decoded = decodeToken(token)
  if (!decoded || !decoded.exp || !Number.isFinite(decoded.session_expires_at)) return true
  
  const now = Date.now()
  return decoded.exp * 1000 <= now || decoded.session_expires_at <= now
}

/**
 * Get token expiration time in milliseconds
 * @param {string} token - JWT token
 * @returns {number|null} Expiration time in ms or null if invalid
 */
export function getTokenExpiration(token) {
  const decoded = decodeToken(token)
  if (!decoded || !decoded.exp || !Number.isFinite(decoded.session_expires_at)) return null
  
  return Math.min(decoded.exp * 1000, decoded.session_expires_at)
}
