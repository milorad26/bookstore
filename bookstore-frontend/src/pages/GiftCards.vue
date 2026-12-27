<template>
  <div class="container py-5 gift-cards-page">
    <section class="gift-card-hero mb-4">
      <span class="gift-card-eyebrow"><i class="bi bi-gift"></i> {{ t('giftCards.eyebrow') }}</span>
      <h1>{{ t('giftCards.title') }}</h1>
      <p>{{ t('giftCards.intro') }}</p>
    </section>

    <div v-if="paymentStatus === 'success'" class="alert alert-success" role="status">
      <i class="bi bi-check-circle me-2"></i>{{ t('giftCards.paymentSuccess') }}
    </div>
    <div v-else-if="paymentStatus === 'delivery_pending'" class="alert alert-info" role="status">
      <i class="bi bi-envelope me-2"></i>{{ t('giftCards.deliveryPending') }}
    </div>
    <div v-else-if="paymentError" class="alert alert-danger" role="alert">
      {{ paymentError }}
    </div>
    <div v-if="wasCancelled" class="alert alert-warning" role="status">
      {{ t('giftCards.paymentCancelled') }}
    </div>
    <div v-if="formError" class="alert alert-danger" role="alert">{{ formError }}</div>

    <div
      v-if="!authStore.isAuthenticated"
      class="alert alert-info d-flex flex-column flex-sm-row align-items-sm-center justify-content-between gap-3"
      role="status"
    >
      <div>
        <i class="bi bi-info-circle me-2"></i>{{ t('giftCards.loginRequired') }}
      </div>
      <button
        type="button"
        class="btn btn-primary flex-shrink-0"
        @click="goToLogin"
      >
        <i class="bi bi-box-arrow-in-right me-1"></i>{{ t('nav.login') }}
      </button>
    </div>

    <form
      v-else
      class="card shadow-sm gift-card-form"
      @submit.prevent="purchaseGiftCard"
    >
      <div class="card-body">
        <h2 class="h4 mb-3">{{ t('giftCards.chooseAmount') }}</h2>
        <div class="row g-2 mb-4">
          <div v-for="amount in presetAmounts" :key="amount" class="col-6 col-md-3">
            <button
              type="button"
              class="btn gift-card-amount w-100"
              :class="{ active: selectedAmount === amount }"
              :aria-pressed="selectedAmount === amount"
              @click="selectedAmount = amount"
            >${{ amount }}</button>
          </div>
        </div>

        <div class="mb-3">
          <label for="gift-recipient-email" class="form-label">{{ t('giftCards.recipientEmail') }}</label>
          <input
            id="gift-recipient-email"
            v-model.trim="recipientEmail"
            type="email"
            class="form-control"
            maxlength="255"
            required
            autocomplete="email"
          />
        </div>

        <div class="mb-3">
          <label for="gift-recipient-name" class="form-label">{{ t('giftCards.recipientName') }}</label>
          <input
            id="gift-recipient-name"
            v-model.trim="recipientName"
            type="text"
            class="form-control"
            maxlength="100"
          />
        </div>

        <div class="mb-4">
          <label for="gift-message" class="form-label">{{ t('giftCards.message') }}</label>
          <textarea
            id="gift-message"
            v-model.trim="message"
            class="form-control"
            maxlength="500"
            rows="3"
          ></textarea>
        </div>

        <p class="small text-muted">{{ t('giftCards.deliveryNote') }}</p>
        <button type="submit" class="btn btn-primary btn-lg" :disabled="isSubmitting || !selectedAmount">
          <span v-if="isSubmitting" class="spinner-border spinner-border-sm me-2" role="status"></span>
          <i v-else class="bi bi-credit-card me-1"></i>
          {{ isSubmitting ? t('giftCards.redirecting') : t('giftCards.buyButton', { amount: selectedAmount }) }}
        </button>
      </div>
    </form>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../stores/authStore'
import { giftCardService } from '../services/giftCardService'
import { localizedError } from '../utils/localizedError'
import { setPostLoginRedirect } from '../utils/loginRedirect'

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()
const { t } = useI18n()

const presetAmounts = [10, 25, 50, 100]
const selectedAmount = ref(25)
const recipientEmail = ref('')
const recipientName = ref('')
const message = ref('')
const isSubmitting = ref(false)
const paymentStatus = ref('')
const paymentError = ref('')
const formError = ref('')
const wasCancelled = computed(() => route.query.cancelled === 'true')

const goToLogin = () => {
  setPostLoginRedirect('/gift-cards')
  router.push({ name: 'Login' })
}

const purchaseGiftCard = async () => {
  formError.value = ''
  if (!authStore.isAuthenticated) {
    formError.value = t('giftCards.loginRequired')
    return
  }

  isSubmitting.value = true
  try {
    const checkout = await giftCardService.createPurchase({
      amount: selectedAmount.value,
      recipientEmail: recipientEmail.value,
      recipientName: recipientName.value || null,
      message: message.value || null
    })
    window.location.assign(checkout.sessionUrl)
  } catch (error) {
    formError.value = localizedError(error, t, 'errors.createGiftCard')
    isSubmitting.value = false
  }
}

onMounted(async () => {
  const purchaseId = route.query.purchase_id
  const sessionId = route.query.session_id
  if (!purchaseId || !sessionId) return

  try {
    const result = await giftCardService.completePurchase(purchaseId, sessionId)
    paymentStatus.value = result.status
    router.replace({ name: 'GiftCards' })
  } catch (error) {
    paymentError.value = localizedError(error, t, 'errors.completeGiftCard')
  }
})
</script>

<style scoped>
.gift-cards-page {
  max-width: 900px;
}

.gift-card-hero {
  padding: clamp(2rem, 5vw, 3.5rem);
  border: 1px solid rgba(115, 36, 48, 0.08);
  border-radius: 24px;
  background: linear-gradient(120deg, #f8eee3, #eed6c6);
}

.gift-card-eyebrow {
  color: #842b3b;
  font-size: 0.8rem;
  font-weight: 700;
  letter-spacing: 0.1em;
  text-transform: uppercase;
}

.gift-card-hero h1 {
  margin: 0.75rem 0;
  color: #332522;
  font-family: Georgia, 'Times New Roman', serif;
}

.gift-card-hero p {
  max-width: 650px;
  margin: 0;
  color: #6d5952;
}

.gift-card-form {
  border: 1px solid rgba(67, 39, 31, 0.08);
  border-radius: 18px;
}

.gift-card-amount {
  padding: 1rem;
  border: 1px solid #842b3b;
  color: #842b3b;
  font-size: 1.2rem;
  font-weight: 700;
}

.gift-card-amount.active,
.gift-card-amount:hover {
  background: #842b3b;
  color: #fff;
}
</style>
