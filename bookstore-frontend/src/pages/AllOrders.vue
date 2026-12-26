<template>
  <div class="orders-page">
    <div class="container py-5">
      <div class="row">
        <div class="col-12">
          <!-- Alert Messages -->
          <Alert v-if="alert.show" :type="alert.type" :message="alert.message" @close="alert.show = false" />
          
          <!-- Header -->
          <div class="d-flex justify-content-between align-items-center mb-4">
            <div>
              <h2>
                <i class="bi bi-list-check"></i> {{ t('orders.title') }}
              </h2>
              <p class="text-muted">{{ t('orders.subtitle') }}</p>
            </div>
            <div>
              <button @click="goBack" class="btn btn-secondary">
                <i class="bi bi-arrow-left"></i> {{ t('orders.backToProfile') }}
              </button>
            </div>
          </div>

          <!-- Search Bar -->
          <div class="card shadow-sm mb-3">
            <div class="card-body">
              <div class="row g-3">
                <div class="col-md-8">
                  <div class="input-group">
                    <span class="input-group-text"><i class="bi bi-search"></i></span>
                    <input 
                      v-model="searchOrderId" 
                      type="text"
                      inputmode="numeric"
                      class="form-control" 
                      :placeholder="t('orders.search.placeholder')"
                      @input="scheduleSearch"
                      @keyup.enter="searchOrder"
                    />
                  </div>
                </div>
                <div class="col-md-2">
                  <button @click="searchOrder" class="btn btn-primary w-100" :disabled="searching || !searchOrderId">
                    <span v-if="searching" class="spinner-border spinner-border-sm me-2"></span>
                    <i v-else class="bi bi-search"></i>
                    {{ t('orders.search.button') }}
                  </button>
                </div>
                <div class="col-md-2">
                  <button @click="clearSearch" class="btn btn-outline-secondary w-100" :disabled="searching">
                    <i class="bi bi-arrow-counterclockwise"></i>
                    {{ t('orders.search.reset') }}
                  </button>
                </div>
              </div>
              <div class="mt-2" v-if="isSearchActive">
                <span class="text-muted"><i class="bi bi-info-circle"></i> {{ t('orders.search.showing') }}: #{{ lastSearchTerm }}</span>
              </div>
            </div>
          </div>

          <!-- Orders Table -->
          <div class="card shadow-sm">
            <div class="card-body">
              <div v-if="loading" class="text-center py-5">
                <div class="spinner-border text-primary" role="status">
                  <span class="visually-hidden">{{ t('common.loading') }}</span>
                </div>
                <p class="mt-3 text-muted">{{ t('orders.loadingOrders') }}</p>
              </div>

              <div v-else-if="orders.length === 0" class="text-center py-5">
                <i class="bi bi-cart-x" style="font-size: 3rem; color: #ccc;"></i>
                <p class="mt-3 text-muted">{{ t('orders.noOrdersFound') }}</p>
              </div>

              <div v-else class="table-responsive" tabindex="0">
                <table class="table table-hover">
                  <thead>
                    <tr>
                      <th>{{ t('orders.table.orderId') }}</th>
                      <th>{{ t('users.table.id') }}</th>
                      <th>{{ t('orders.table.date') }}</th>
                      <th>{{ t('orders.table.total') }}</th>
                      <th>{{ t('orders.table.status') }}</th>
                      <th>{{ t('orders.table.items') }}</th>
                      <th>{{ t('orders.details.shippingAddress') }}</th>
                      <th>{{ t('orders.table.actions') }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr v-for="order in orders" :key="order.id">
                      <td><strong>#{{ order.id }}</strong></td>
                      <td>{{ order.userId }}</td>
                      <td>{{ formatDate(order.orderDate) }}</td>
                      <td>
                        <span class="price-badge">${{ formatPrice(order.totalAmount) }}</span>
                      </td>
                      <td>
                        <span :class="getStatusBadgeClass(order.status)">
                          {{ formatStatus(order.status) }}
                        </span>
                      </td>
                      <td>{{ order.orderItems?.length || 0 }} item(s)</td>
                      <td>
                        <small>{{ truncateAddress(order.shippingAddress) }}</small>
                      </td>
                      <td>
                        <button 
                          @click="viewOrder(order)" 
                          class="btn btn-sm btn-info me-1"
                          :title="t('orders.actions.viewDetails')"
                        >
                          <i class="bi bi-eye"></i>
                        </button>
                        <button 
                          v-if="canConfirm(order)"
                          @click="confirmOrderAction(order)" 
                          class="btn btn-sm btn-success me-1"
                          :title="t('orders.actions.confirmOrder')"
                        >
                          <i class="bi bi-check-circle"></i>
                        </button>
                        <button 
                          v-if="canDeliver(order)"
                          @click="deliverOrderAction(order)" 
                          class="btn btn-sm btn-primary me-1"
                          :title="t('orders.actions.markAsDelivered')"
                        >
                          <i class="bi bi-truck"></i>
                        </button>
                        <button 
                          v-if="canRefund(order)"
                          @click="refundOrderAction(order)" 
                          class="btn btn-sm btn-secondary me-1"
                          :title="t('orders.actions.refundOrder')"
                        >
                          <i class="bi bi-arrow-counterclockwise"></i>
                        </button>
                        <button 
                          v-if="canCancel(order)"
                          @click="cancelOrderAction(order)" 
                          class="btn btn-sm btn-warning me-1"
                          :title="t('orders.actions.cancelOrder')"
                        >
                          <i class="bi bi-x-circle"></i>
                        </button>
                        <button 
                          v-if="canDelete(order)"
                          @click="confirmDelete(order)" 
                          class="btn btn-sm btn-danger"
                          :title="t('common.delete')"
                        >
                          <i class="bi bi-trash"></i>
                        </button>
                      </td>
                    </tr>
                  </tbody>
                </table>
              </div>
              <PaginationControls
                :page="currentPage"
                :size="pageSize"
                :total-elements="totalElements"
                :total-pages="totalPages"
                :item-label="t('orders.title')"
                @change="loadOrders"
              />
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- View Order Modal -->
    <div v-if="showViewModal" class="modal-overlay" @click.self="closeViewModal">
      <div class="modal-content modal-lg">
        <div class="modal-header">
          <h5 class="modal-title">
            <i class="bi bi-receipt"></i>
            {{ t('orders.details.title') }} #{{ selectedOrder?.id }}
          </h5>
          <button @click="closeViewModal" class="btn-close"></button>
        </div>
        <div class="modal-body">
          <div v-if="selectedOrder">
            <div class="row mb-3">
              <div class="col-md-6">
                <p><strong>{{ t('users.table.id') }}:</strong> {{ selectedOrder.userId }}</p>
                <p><strong>{{ t('orders.table.date') }}:</strong> {{ formatDate(selectedOrder.orderDate) }}</p>
                <p><strong>{{ t('orders.details.status') }}:</strong> 
                  <span :class="getStatusBadgeClass(selectedOrder.status)">
                    {{ formatStatus(selectedOrder.status) }}
                  </span>
                </p>
              </div>
              <div class="col-md-6">
                <p><strong>{{ t('orders.details.shippingAddress') }}:</strong><br>{{ selectedOrder.shippingAddress || 'N/A' }}</p>
                <p><strong>{{ t('orders.details.billingAddress') }}:</strong><br>{{ selectedOrder.billingAddress || 'N/A' }}</p>
              </div>
            </div>
            
            <div v-if="selectedOrder.orderNotes" class="mb-3">
              <p><strong>{{ t('orders.details.orderNotes') }}:</strong></p>
              <div class="alert alert-secondary">{{ selectedOrder.orderNotes }}</div>
            </div>

            <div>
              <h6>{{ t('orders.details.orderItems') }}:</h6>
              <table class="table table-sm">
                <thead>
                  <tr>
                    <th>{{ t('books.table.title') }}</th>
                    <th>{{ t('books.table.author') }}</th>
                    <th>{{ t('orders.details.quantity') }}</th>
                    <th>{{ t('orders.details.price') }}</th>
                    <th>{{ t('orders.details.subtotal') }}</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="item in selectedOrder.orderItems" :key="item.id">
                    <td>{{ item.bookTitle }}</td>
                    <td>{{ item.bookAuthor }}</td>
                    <td>{{ item.quantity }}</td>
                    <td>${{ formatPrice(item.price) }}</td>
                    <td>${{ formatPrice(item.subtotal) }}</td>
                  </tr>
                  <tr v-if="selectedOrder.giftCardAmount > 0" class="text-success">
                    <td colspan="4">{{ t('orders.details.giftCardCredit') }}</td>
                    <td>-${{ formatPrice(selectedOrder.giftCardAmount) }}</td>
                  </tr>
                </tbody>
              </table>
            </div>

            <!-- Price Breakdown -->
            <div class="mt-4">
              <div class="card bg-light">
                <div class="card-body">
                  <h6 class="card-title mb-3">{{ t('orders.details.priceBreakdown') || 'Price Breakdown' }}</h6>
                  
                  <div class="d-flex justify-content-between mb-2">
                    <span>{{ t('orders.details.itemsSubtotal') || 'Items Subtotal' }}:</span>
                    <span>${{ formatPrice(calculateItemsSubtotal(selectedOrder)) }}</span>
                  </div>
                  
                  <div class="d-flex justify-content-between mb-2">
                    <span>{{ t('orders.details.shippingFee') || 'Shipping Fee' }}:</span>
                    <span>${{ formatPrice(calculateDeliveryFee(selectedOrder)) }}</span>
                  </div>
                  
                  <div v-if="selectedOrder.bulkDiscountAmount && selectedOrder.bulkDiscountAmount > 0" 
                       class="d-flex justify-content-between mb-2 text-success">
                    <span>
                      <i class="bi bi-tag-fill"></i> {{ t('orders.details.bulkDiscount') || 'Bulk Discount' }}:
                    </span>
                    <span>-${{ formatPrice(selectedOrder.bulkDiscountAmount) }}</span>
                  </div>
                  
                  <div v-if="selectedOrder.discountAmount && selectedOrder.discountAmount > 0" 
                       class="d-flex justify-content-between mb-2 text-success">
                    <span>
                      <i class="bi bi-ticket-perforated-fill"></i> 
                      {{ t('orders.details.couponDiscount') || 'Coupon' }} 
                      <span v-if="selectedOrder.appliedCouponCode" class="badge bg-success">{{ selectedOrder.appliedCouponCode }}</span>:
                    </span>
                    <span>-${{ formatPrice(selectedOrder.discountAmount) }}</span>
                  </div>

                  <div v-if="selectedOrder.giftCardAmount > 0"
                       class="d-flex justify-content-between mb-2 text-success">
                    <span>{{ t('orders.details.giftCardCredit') }}:</span>
                    <span>-${{ formatPrice(selectedOrder.giftCardAmount) }}</span>
                  </div>
                  
                  <hr>
                  
                  <div class="d-flex justify-content-between">
                    <strong class="fs-5">{{ t('orders.details.total') || 'Total' }}:</strong>
                    <strong class="fs-5 text-success">${{ formatPrice(selectedOrder.totalAmount) }}</strong>
                  </div>
                  <div v-if="selectedOrder.giftCardAmount > 0" class="d-flex justify-content-between mt-2">
                    <strong>{{ t('orders.details.amountPaid') }}:</strong>
                    <strong class="text-success">
                      ${{ formatPrice(selectedOrder.totalAmount - selectedOrder.giftCardAmount) }}
                    </strong>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>
        <div class="modal-footer">
          <button @click="closeViewModal" class="btn btn-secondary">{{ t('common.close') }}</button>
        </div>
      </div>
    </div>

    <!-- Delete Confirmation Modal -->
    <div v-if="showDeleteModal" class="modal-overlay" @click.self="closeDeleteModal">
      <div class="modal-content">
        <div class="modal-header">
          <h5 class="modal-title text-danger">
            <i class="bi bi-exclamation-triangle"></i>
            {{ t('orders.delete.title') }}
          </h5>
          <button @click="closeDeleteModal" class="btn-close"></button>
        </div>
        <div class="modal-body">
          <p>{{ t('orders.delete.message') }} #{{ orderToDelete?.id }}?</p>
          <p class="text-danger"><strong>{{ t('orders.delete.warning') }}</strong></p>
        </div>
        <div class="modal-footer">
          <button @click="closeDeleteModal" class="btn btn-secondary">{{ t('common.cancel') }}</button>
          <button @click="deleteOrder" class="btn btn-danger" :disabled="deleting">
            <span v-if="deleting" class="spinner-border spinner-border-sm me-2"></span>
            <i v-else class="bi bi-trash"></i>
            {{ t('orders.delete.button') }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted, onUnmounted, computed } from 'vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { localizedError } from '../utils/localizedError'
import { orderService } from '../services/orderService'
import { useAuthStore } from '../stores/authStore'
import Alert from '../components/Alert.vue'
import PaginationControls from '../components/PaginationControls.vue'

const router = useRouter()
const authStore = useAuthStore()
const { t } = useI18n()

const orders = ref([])
const currentPage = ref(1)
const pageSize = ref(0)
const totalElements = ref(0)
const totalPages = ref(0)
const loading = ref(false)
const deleting = ref(false)
const searching = ref(false)
const showViewModal = ref(false)
const showDeleteModal = ref(false)
const selectedOrder = ref(null)
const orderToDelete = ref(null)
const searchOrderId = ref('')
const isSearchActive = ref(false)
const lastSearchTerm = ref('')
const activeSearchTerm = ref('')
let searchTimer

// Check if user is admin or super user
const isAdmin = computed(() => {
  const userType = authStore.user?.userType
  return userType === 'ADMIN' || userType === 'SUPER_USER'
})

const alert = reactive({
  show: false,
  type: 'success',
  message: ''
})

const showAlert = (type, message) => {
  alert.type = type
  alert.message = message
  alert.show = true
  setTimeout(() => {
    alert.show = false
  }, 5000)
}

const loadOrders = async (page = currentPage.value, prefix = activeSearchTerm.value) => {
  loading.value = true
  try {
    const data = await orderService.getAllOrders(page, prefix)
    if (page > 1 && data.content.length === 0 && page > data.totalPages) {
      await loadOrders(data.totalPages || 1, prefix)
      return
    }
    orders.value = data.content
    currentPage.value = data.page
    pageSize.value = data.size
    totalElements.value = data.totalElements
    totalPages.value = data.totalPages
  } catch (error) {
    showAlert('danger', localizedError(error, t, 'errors.loadOrders'))
  } finally {
    loading.value = false
  }
}

const searchOrder = async () => {
  clearTimeout(searchTimer)
  const prefix = searchOrderId.value.trim()
  activeSearchTerm.value = prefix
  isSearchActive.value = Boolean(prefix)
  lastSearchTerm.value = prefix
  searching.value = true
  try {
    await loadOrders(1, prefix)
  } finally {
    searching.value = false
  }
}

const scheduleSearch = () => {
  clearTimeout(searchTimer)
  searchTimer = setTimeout(searchOrder, 350)
}

const clearSearch = async () => {
  clearTimeout(searchTimer)
  searchOrderId.value = ''
  activeSearchTerm.value = ''
  isSearchActive.value = false
  lastSearchTerm.value = ''
  await loadOrders(1, '')
}

const viewOrder = (order) => {
  selectedOrder.value = order
  showViewModal.value = true
}

const confirmOrderAction = async (order) => {
  if (!confirm(`Confirm order #${order.id}?`)) return
  
  try {
    await orderService.confirmOrder(order.id)
    showAlert('success', `Order #${order.id} confirmed successfully`)
    await loadOrders()
  } catch (error) {
    showAlert('danger', localizedError(error, t, 'errors.confirmOrder'))
  }
}

const cancelOrderAction = async (order) => {
  if (!confirm(`Cancel order #${order.id}?`)) return
  
  try {
    await orderService.cancelOrder(order.id)
    showAlert('success', `Order #${order.id} cancelled successfully`)
    await loadOrders()
  } catch (error) {
    showAlert('danger', localizedError(error, t, 'errors.cancelOrder'))
  }
}

const deliverOrderAction = async (order) => {
  if (!confirm(`Mark order #${order.id} as delivered?`)) return
  
  try {
    await orderService.deliverOrder(order.id)
    showAlert('success', `Order #${order.id} marked as delivered successfully`)
    await loadOrders()
  } catch (error) {
    showAlert('danger', localizedError(error, t, 'errors.deliverOrder'))
  }
}

const refundOrderAction = async (order) => {
  if (!confirm(`Refund order #${order.id}? Stock will be restored.`)) return
  
  try {
    await orderService.refundOrder(order.id)
    showAlert('success', `Order #${order.id} refunded successfully`)
    await loadOrders()
  } catch (error) {
    showAlert('danger', localizedError(error, t, 'errors.refundOrder'))
  }
}

const confirmDelete = (order) => {
  orderToDelete.value = order
  showDeleteModal.value = true
}

const deleteOrder = async () => {
  if (!orderToDelete.value) return
  
  deleting.value = true
  try {
    await orderService.deleteOrder(orderToDelete.value.id)
    showAlert('success', `Order #${orderToDelete.value.id} deleted successfully`)
    closeDeleteModal()
    await loadOrders()
  } catch (error) {
    showAlert('danger', localizedError(error, t, 'errors.deleteOrder'))
  } finally {
    deleting.value = false
  }
}

const canConfirm = (order) => {
  return isAdmin.value && 
         order.status === 'PENDING'
}

const canDeliver = (order) => {
  return isAdmin.value && 
         (order.status === 'PAID' || order.status === 'CONFIRMED')
}

const canRefund = (order) => {
  return isAdmin.value && 
         order.status === 'DELIVERED'
}

const canCancel = (order) => {
  return order.status === 'PENDING' || order.status === 'CONFIRMED'
}

const canDelete = (order) => {
  return authStore.user?.userType === 'ADMIN' && 
         (order.status === 'CANCELLED' || order.status === 'PENDING')
}

const closeViewModal = () => {
  showViewModal.value = false
  selectedOrder.value = null
}

const closeDeleteModal = () => {
  showDeleteModal.value = false
  orderToDelete.value = null
}

const goBack = () => {
  router.push('/profile')
}

const formatDate = (dateString) => {
  if (!dateString) return 'N/A'
  const date = new Date(dateString)
  return date.toLocaleDateString() + ' ' + date.toLocaleTimeString()
}

const formatPrice = (price) => {
  return parseFloat(price).toFixed(2)
}

const calculateItemsSubtotal = (order) => {
  if (!order || !order.orderItems) return 0
  return order.orderItems.reduce((sum, item) => {
    return sum + (item.price * item.quantity)
  }, 0)
}

const calculateDeliveryFee = (order) => {
  if (!order) return 0
  const itemsSubtotal = calculateItemsSubtotal(order)
  const discountAmount = order.discountAmount || 0
  const bulkDiscountAmount = order.bulkDiscountAmount || 0
  // deliveryFee = totalAmount - itemsSubtotal + discountAmount + bulkDiscountAmount
  return order.totalAmount - itemsSubtotal + discountAmount + bulkDiscountAmount
}

const formatStatus = (status) => {
  if (!status) return ''
  return status
}

const truncateAddress = (address) => {
  if (!address) return 'N/A'
  return address.length > 30 ? address.substring(0, 30) + '...' : address
}

const getStatusBadgeClass = (status) => {
  const statusClasses = {
    'PENDING': 'badge bg-warning text-dark',
    'PAID': 'badge bg-info',
    'CONFIRMED': 'badge bg-info',
    'PROCESSING': 'badge bg-primary',
    'SHIPPED': 'badge bg-success',
    'DELIVERED': 'badge bg-success',
    'CANCELLED': 'badge bg-danger',
    'REFUNDED': 'badge bg-secondary'
  }
  return statusClasses[status] || 'badge bg-secondary'
}

onMounted(() => {
  // Check if user has admin permissions
  if (!isAdmin.value) {
    showAlert('danger', t('errors.adminOnly'))
    setTimeout(() => router.push('/profile'), 2000)
    return
  }
  loadOrders()
})

onUnmounted(() => clearTimeout(searchTimer))
</script>

<style scoped>
.orders-page {
  min-height: 100vh;
}

.price-badge {
  font-weight: 600;
  color: #28a745;
}

.modal-overlay {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  bottom: 0;
  background: rgba(0, 0, 0, 0.5);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 1050;
}

.modal-content {
  background: white;
  border-radius: 8px;
  width: 90%;
  max-width: 600px;
  max-height: 90vh;
  overflow-y: auto;
  box-shadow: 0 4px 6px rgba(0, 0, 0, 0.1);
}

.modal-lg {
  max-width: 900px;
}

.modal-header {
  padding: 1rem 1.5rem;
  border-bottom: 1px solid #dee2e6;
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.modal-body {
  padding: 1.5rem;
}

.modal-footer {
  padding: 1rem 1.5rem;
  border-top: 1px solid #dee2e6;
  display: flex;
  justify-content: flex-end;
  gap: 0.5rem;
}

.btn-close {
  background: none;
  border: none;
  font-size: 1.5rem;
  cursor: pointer;
  opacity: 0.5;
}

.btn-close:hover {
  opacity: 1;
}

.order-item-card {
  border: 1px solid #dee2e6;
  border-radius: 4px;
  padding: 1rem;
  background: #f8f9fa;
}
</style>
