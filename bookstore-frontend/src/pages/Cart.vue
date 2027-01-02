<template>
  <div class="container py-5 cart-page">
    <h2 class="mb-4">
      <i class="bi bi-cart"></i> {{ t('cart.title') }}
    </h2>

    <!-- Alert Messages -->
    <Alert
      v-if="showAlert"
      :message="alertMessage"
      :type="alertType"
      @close="showAlert = false"
    />

    <!-- Empty Cart State -->
    <div v-if="cartStore.cartItems.length === 0" class="text-center py-5">
      <i class="bi bi-cart-x" style="font-size: 5rem; color: #ccc;"></i>
      <h3 class="mt-4">{{ t('cart.empty') }}</h3>
      <p class="text-muted mb-4">{{ t('cart.emptyMessage') }}</p>
      <router-link to="/" class="btn btn-primary">
        <i class="bi bi-shop"></i> {{ t('cart.continueShopping') }}
      </router-link>
    </div>

    <!-- Cart Items -->
    <div v-else>
      <div class="row cart-layout">
        <div class="col-lg-8">
          <div class="card shadow-sm mb-4">
            <div class="card-body">
              <div v-for="item in cartStore.cartItems" :key="item.id" class="cart-item mb-3 pb-3 border-bottom">
                <div class="row align-items-center cart-item-row">
                  <div class="col-md-6 cart-item-product">
                    <h5 class="mb-1">{{ item.title }}</h5>
                    <p class="text-muted mb-1">
                      <i class="bi bi-person"></i> {{ item.author }}
                    </p>
                    <p class="text-muted small mb-0">
                      <i class="bi bi-code"></i> {{ item.isbn }}
                    </p>
                  </div>
                  <div class="col-md-2 text-center cart-item-price">
                    <p class="mb-0 fw-bold text-success">${{ formatPrice(item.price) }}</p>
                  </div>
                  <div class="col-md-2 cart-item-quantity">
                    <div class="input-group input-group-sm">
                      <button 
                        class="btn btn-outline-secondary" 
                        @click="decreaseQuantity(item)"
                        :disabled="item.quantity <= 1"
                      >
                        <i class="bi bi-dash"></i>
                      </button>
                      <input 
                        type="number" 
                        class="form-control text-center" 
                        :value="item.quantity"
                        @change="updateQuantity(item.id, $event.target)"
                        min="1"
                        :max="item.stockQuantity"
                      />
                      <button 
                        class="btn btn-outline-secondary" 
                        @click="increaseQuantity(item)"
                        :disabled="item.stockQuantity != null && item.quantity >= item.stockQuantity"
                      >
                        <i class="bi bi-plus"></i>
                      </button>
                    </div>
                  </div>
                  <div class="col-md-2 text-end cart-item-remove">
                    <button 
                      class="btn btn-danger btn-sm" 
                      @click="removeItem(item)"
                    >
                      <i class="bi bi-trash"></i> {{ t('cart.remove') }}
                    </button>
                  </div>
                </div>
              </div>
            </div>
          </div>

          <div class="d-flex justify-content-between cart-actions">
            <router-link to="/" class="btn btn-outline-secondary">
              <i class="bi bi-arrow-left"></i> {{ t('cart.continueShopping') }}
            </router-link>
            <button class="btn btn-warning" @click="clearCartConfirm">
              <i class="bi bi-trash"></i> {{ t('cart.clearCart') }}
            </button>
          </div>
        </div>

        <!-- Cart Summary -->
        <div class="col-lg-4 cart-summary">
          <!-- Bulk Discount Info -->
          <BulkDiscountProgress
            v-if="bulkDiscountInfo"
            :discount-info="bulkDiscountInfo"
            :active-rules="activeDiscountRules"
            :show-tiers="true"
            class="mb-3"
          />
          
          <div class="card shadow-sm sticky-top" style="top: 20px;">
            <div class="card-body">
              <h5 class="card-title mb-4">{{ t('cart.summary.title') }}</h5>
              
              <div class="d-flex justify-content-between mb-2">
                <span>{{ t('cart.summary.items', { count: cartStore.totalItems }) }}:</span>
                <span>${{ formatPrice(cartStore.subtotalAmount) }}</span>
              </div>
              
              <!-- Bulk Discount Display -->
              <div v-if="bulkDiscountInfo && bulkDiscountInfo.discountAmount > 0" 
                   class="d-flex justify-content-between mb-2 text-success">
                <span>
                  <i class="bi bi-tag-fill"></i> {{ t('cart.summary.bulkDiscount') }}
                  ({{ bulkDiscountInfo.discountPercentage }}%):
                </span>
                <span>-${{ formatPrice(bulkDiscountInfo.discountAmount) }}</span>
              </div>
              
              <div class="d-flex justify-content-between mb-3 pb-3 border-bottom">
                <span>{{ t('cart.summary.delivery') }}:</span>
                <span class="text-primary">${{ formatPrice(cartStore.deliveryFee) }}</span>
              </div>
              
              <div class="d-flex justify-content-between mb-4">
                <strong>{{ t('cart.summary.total') }}:</strong>
                <strong class="text-primary h5 mb-0">${{ formatPrice(finalTotal) }}</strong>
              </div>

              <button 
                class="btn btn-primary w-100 btn-lg"
                @click="proceedToCheckout"
              >
                {{ t('cart.checkout') }}
                <i class="bi bi-arrow-right"></i>
              </button>

              <p v-if="!authStore.isAuthenticated" class="text-muted text-center small mt-3 mb-0">
                {{ t('cart.signInAtCheckout') }}
              </p>
              
              <p class="text-muted text-center small mt-3 mb-0">
                <i class="bi bi-shield-check"></i> {{ t('cart.secureCheckout') }}
              </p>
            </div>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { useCartStore } from '../stores/cartStore'
import { useAuthStore } from '../stores/authStore'
import Alert from '../components/Alert.vue'
import BulkDiscountProgress from '../components/BulkDiscountProgress.vue'
import bulkDiscountService from '../services/bulkDiscountService'

const router = useRouter()
const cartStore = useCartStore()
const authStore = useAuthStore()
const { t } = useI18n()

const showAlert = ref(false)
const alertMessage = ref('')
const alertType = ref('info')
const activeDiscountRules = ref([])
const bulkDiscountInfo = ref(null)

// Load active discount rules on mount
onMounted(async () => {
  try {
    activeDiscountRules.value = await bulkDiscountService.getActiveRules()
    calculateBulkDiscount()
  } catch (error) {
    console.error('Error loading bulk discount rules:', error)
  }
})

// Watch cart changes and recalculate discounts
watch(() => cartStore.cartItems.length + cartStore.cartItems.reduce((sum, item) => sum + item.quantity, 0), () => {
  calculateBulkDiscount()
}, { deep: true })

// Calculate bulk discount for current cart
const calculateBulkDiscount = () => {
  if (cartStore.cartItems.length > 0 && activeDiscountRules.value.length > 0) {
    bulkDiscountInfo.value = bulkDiscountService.calculateBulkDiscount(
      cartStore.cartItems,
      activeDiscountRules.value
    )
  } else {
    bulkDiscountInfo.value = null
  }
}

// Calculate final total with bulk discount
const finalTotal = computed(() => {
  let total = cartStore.totalAmount
  if (bulkDiscountInfo.value && bulkDiscountInfo.value.discountAmount > 0) {
    total = total - parseFloat(bulkDiscountInfo.value.discountAmount)
  }
  return total
})

const formatPrice = (price) => {
  return parseFloat(price).toFixed(2)
}

const updateQuantity = (itemId, quantity) => {
  const input = typeof quantity === 'object' ? quantity : null
  const qty = parseInt(input ? input.value : quantity)
  if (qty > 0) {
    const result = cartStore.updateQuantity(itemId, qty)
    if (!result.success) {
      showError(t('cart.stockLimit', { stock: result.availableStock, title: result.title }))
      if (input) {
        const item = cartStore.cartItems.find(cartItem => cartItem.id === itemId)
        input.value = item?.quantity ?? ''
      }
    }
  }
}

const increaseQuantity = (item) => {
  const result = cartStore.updateQuantity(item.id, item.quantity + 1)
  if (!result.success) {
    showError(t('cart.stockLimit', { stock: result.availableStock, title: result.title }))
  }
}

const decreaseQuantity = (item) => {
  if (item.quantity > 1) {
    cartStore.updateQuantity(item.id, item.quantity - 1)
  }
}

const removeItem = (item) => {
  if (confirm(t('cart.confirmRemove', { title: item.title }))) {
    cartStore.removeFromCart(item.id)
    showSuccess(t('cart.itemRemoved'))
  }
}

const clearCartConfirm = () => {
  if (confirm(t('cart.confirmClear'))) {
    cartStore.clearCart()
    showSuccess(t('cart.cartCleared'))
  }
}

const proceedToCheckout = () => {
  router.push('/checkout')
}

const showSuccess = (message) => {
  alertMessage.value = message
  alertType.value = 'success'
  showAlert.value = true
}

const showError = (message) => {
  alertMessage.value = message
  alertType.value = 'danger'
  showAlert.value = true
}
</script>

<style scoped>
.cart-item:last-child {
  border-bottom: none !important;
  padding-bottom: 0 !important;
  margin-bottom: 0 !important;
}

input[type="number"]::-webkit-inner-spin-button,
input[type="number"]::-webkit-outer-spin-button {
  opacity: 1;
}
</style>
