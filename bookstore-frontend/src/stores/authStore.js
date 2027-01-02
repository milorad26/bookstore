import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import { useCartStore } from './cartStore.js'
import { isTokenExpired } from '../utils/jwt.js'

const SESSION_TIMEOUT_MS = 15 * 60 * 1000
const ACTIVITY_EVENTS = ['pointerdown', 'keydown', 'touchstart', 'scroll']
const LAST_ACTIVITY_KEY = 'authLastActivityAt'
const REFRESH_INTERVAL_MS = 60 * 1000
const REFRESH_DEBOUNCE_MS = 5 * 1000
const API_BASE_URL = import.meta.env?.VITE_API_URL || '/api'

let refreshRequest = null

export const useAuthStore = defineStore('auth', () => {
  const token = ref(localStorage.getItem('authToken') || null)
  const user = ref(JSON.parse(localStorage.getItem('user') || 'null'))
  let sessionTimer = null
  let refreshTimer = null
  let activityHandler = null
  let lastRefreshAt = 0
  let sessionGeneration = 0

  const clearSessionTimer = () => {
    if (sessionTimer) {
      clearTimeout(sessionTimer)
      sessionTimer = null
    }
    if (refreshTimer) {
      clearTimeout(refreshTimer)
      refreshTimer = null
    }
    if (activityHandler) {
      ACTIVITY_EVENTS.forEach(eventName => window.removeEventListener(eventName, activityHandler))
      window.removeEventListener('focus', activityHandler)
      document.removeEventListener('visibilitychange', activityHandler)
      activityHandler = null
    }
  }

  const expireSession = () => {
    logout()
    if (window.location.pathname !== '/') {
      window.location.replace('/')
    }
  }

  const scheduleSessionExpiration = () => {
    if (sessionTimer) clearTimeout(sessionTimer)
    const lastActivityAt = Number(localStorage.getItem(LAST_ACTIVITY_KEY))
    const expiresAt = lastActivityAt + SESSION_TIMEOUT_MS
    sessionTimer = setTimeout(expireSession, Math.max(0, expiresAt - Date.now()))
  }

  const scheduleSessionRefresh = () => {
    if (refreshTimer) clearTimeout(refreshTimer)
    const untilRefreshInterval = REFRESH_INTERVAL_MS - (Date.now() - lastRefreshAt)
    const delay = Math.max(0, Math.min(REFRESH_DEBOUNCE_MS, untilRefreshInterval))
    refreshTimer = setTimeout(() => {
      refreshTimer = null
      const lastActivityAt = Number(localStorage.getItem(LAST_ACTIVITY_KEY))
      if (!token.value || !lastActivityAt || Date.now() - lastActivityAt >= SESSION_TIMEOUT_MS) return
      refreshSession().catch(() => {})
    }, delay)
  }

  const refreshSession = () => {
    if (!refreshRequest) {
      const requestGeneration = sessionGeneration
      refreshRequest = fetch(`${API_BASE_URL}/auth/refresh`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        credentials: 'include',
        body: '{}'
      }).then(async response => {
        if (!response.ok) {
          throw new Error(`Session refresh failed with status ${response.status}`)
        }
        const data = await response.json()
        if (!data?.token) {
          throw new Error('Refresh response did not include an access token')
        }
        if (requestGeneration !== sessionGeneration) {
          throw new Error('The session ended before refresh completed')
        }
        token.value = data.token
        localStorage.setItem('authToken', data.token)
        lastRefreshAt = Date.now()
        return data.token
      }).catch(error => {
        if (requestGeneration === sessionGeneration) {
          logout({ revokeServer: false })
          if (window.location.pathname !== '/') {
            window.location.replace('/')
          }
        }
        throw error
      }).finally(() => {
        refreshRequest = null
      })
    }
    return refreshRequest
  }

  const recordActivity = () => {
    if (!token.value) return

    const now = Date.now()
    const lastActivityAt = Number(localStorage.getItem(LAST_ACTIVITY_KEY))
    if (!lastActivityAt || now - lastActivityAt >= SESSION_TIMEOUT_MS) {
      expireSession()
      return
    }

    localStorage.setItem(LAST_ACTIVITY_KEY, String(now))
    scheduleSessionExpiration()

    scheduleSessionRefresh()
  }

  const startSessionTimer = () => {
    clearSessionTimer()
    if (!token.value) return

    const lastActivityAt = Number(localStorage.getItem(LAST_ACTIVITY_KEY))
    if (!lastActivityAt || Date.now() - lastActivityAt >= SESSION_TIMEOUT_MS) {
      expireSession()
      return
    }

    scheduleSessionExpiration()
    activityHandler = () => {
      if (document.visibilityState === 'visible') recordActivity()
    }
    ACTIVITY_EVENTS.forEach(eventName => window.addEventListener(eventName, activityHandler, { passive: true }))
    window.addEventListener('focus', activityHandler)
    document.addEventListener('visibilitychange', activityHandler)

    if (isTokenExpired(token.value)) {
      refreshSession().catch(() => {})
    }
  }

  const isAuthenticated = computed(() => Boolean(token.value))

  const setAuth = (authToken, userData) => {
    sessionGeneration++
    if (token.value && user.value?.id && userData?.id && user.value.id !== userData.id) {
      useCartStore().clearCart()
    }
    token.value = authToken
    user.value = userData
    localStorage.setItem('authToken', authToken)
    localStorage.setItem('user', JSON.stringify(userData))
    localStorage.setItem(LAST_ACTIVITY_KEY, String(Date.now()))
    lastRefreshAt = Date.now()
    startSessionTimer()
  }

  const logout = ({ revokeServer = true } = {}) => {
    sessionGeneration++
    if (revokeServer) {
      const headers = token.value
        ? { Authorization: `Bearer ${token.value}` }
        : {}
      fetch(`${API_BASE_URL}/auth/logout`, {
        method: 'POST',
        headers,
        credentials: 'include',
        keepalive: true
      }).then((response) => {
        if (!response.ok) {
          console.error(`Server logout failed with status ${response.status}`)
        }
      }).catch((error) => {
        console.error('Could not revoke the server session during logout', error)
      })
    }

    clearSessionTimer()
    useCartStore().clearCart()
    token.value = null
    user.value = null
    localStorage.removeItem('authToken')
    localStorage.removeItem('user')
    localStorage.removeItem(LAST_ACTIVITY_KEY)
  }

  const initializeAuth = () => {
    if (token.value) {
      startSessionTimer()
    }
  }

  initializeAuth()

  return {
    token,
    user,
    isAuthenticated,
    setAuth,
    refreshSession,
    logout,
    initializeAuth
  }
}, {
  persist: true
})
