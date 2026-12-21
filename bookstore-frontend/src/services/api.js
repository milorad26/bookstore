import axios from 'axios'
import { useAuthStore } from '../stores/authStore'
import { isTokenExpired } from '../utils/jwt'

// Use proxy in development, direct URL in production
const API_BASE_URL = import.meta.env.VITE_API_URL || '/api'

const apiClient = axios.create({
  baseURL: API_BASE_URL,
  withCredentials: true,
  headers: {
    'Content-Type': 'application/json'
  }
})

const isPublicEndpoint = (url) => url?.includes('/auth/') || url?.includes('/contact')

const refreshAccessToken = () => useAuthStore().refreshSession()

// Add token and language to requests
apiClient.interceptors.request.use(async (config) => {
  const authStore = useAuthStore()
  const isPublic = isPublicEndpoint(config.url)

  if (authStore.token &&
      !isPublic &&
      isTokenExpired(authStore.token)) {
    await refreshAccessToken()
  }

  if (authStore.token && !isPublic) {
    config.headers.Authorization = `Bearer ${authStore.token}`
  }

  const locale = localStorage.getItem('locale') || 'en'
  config.headers['Accept-Language'] = locale

  return config
}, (error) => Promise.reject(error))

apiClient.interceptors.response.use(
  (response) => response,
  async (error) => {
    const isPublic = isPublicEndpoint(error.config?.url)

    if (error.response?.status === 401 && !isPublic && !error.config?._retry) {
      error.config._retry = true
      try {
        const token = await refreshAccessToken()
        error.config.headers.Authorization = `Bearer ${token}`
        return apiClient(error.config)
      } catch (refreshError) {
        return Promise.reject(refreshError)
      }
    }
    return Promise.reject(error)
  }
)

export default apiClient
