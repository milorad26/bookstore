const REDIRECT_KEY = 'postLoginRedirect'

function isSafePath(path) {
  return typeof path === 'string' && path.startsWith('/') && !path.startsWith('//')
}

export function setPostLoginRedirect(path) {
  if (!isSafePath(path)) return
  try {
    sessionStorage.setItem(REDIRECT_KEY, path)
  } catch {
    // Storage may be unavailable (e.g. restricted browsing mode).
  }
}

export function consumePostLoginRedirect(fallback = '/') {
  try {
    const path = sessionStorage.getItem(REDIRECT_KEY)
    sessionStorage.removeItem(REDIRECT_KEY)
    return isSafePath(path) ? path : fallback
  } catch {
    return fallback
  }
}
