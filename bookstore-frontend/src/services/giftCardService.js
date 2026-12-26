import apiClient from './api'
import { sanitizeErrorMessage } from '../utils/errorHandler'

export const giftCardService = {
  async createPurchase(purchase) {
    try {
      const response = await apiClient.post('/gift-cards/purchases', purchase)
      return response.data
    } catch (error) {
      throw parseError(error)
    }
  },

  async completePurchase(purchaseId, sessionId) {
    try {
      const response = await apiClient.get(
        `/gift-cards/purchases/${purchaseId}/success`,
        { params: { session_id: sessionId } }
      )
      return response.data
    } catch (error) {
      throw parseError(error)
    }
  },

  async validateCode(code) {
    try {
      const response = await apiClient.post('/gift-cards/validate', { code })
      return response.data
    } catch (error) {
      throw parseError(error)
    }
  }
}

function parseError(error) {
  const rawMessage = error.response?.data?.message
    || (typeof error.response?.data === 'string' ? error.response.data : null)
    || error.message
    || 'An unexpected error occurred.'

  return {
    message: sanitizeErrorMessage(rawMessage, 'An unexpected error occurred'),
    status: error.response?.status || 500
  }
}
