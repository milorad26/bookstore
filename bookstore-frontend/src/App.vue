<template>
  <div class="app">
    <nav class="navbar navbar-expand-lg navbar-dark bg-primary app-navbar">
      <div class="container-fluid">
        <router-link to="/" class="navbar-brand">
          <i class="bi bi-book"></i> {{ t('nav.virtualBookstore') }}
        </router-link>
        <router-link
          v-if="isMobileNavbar && authStore.isAuthenticated && cartStore.totalItems > 0"
          to="/cart"
          class="app-mobile-cart nav-link position-relative"
          :aria-label="`${t('cart.title')}, ${cartStore.totalItems}`"
        >
          <i class="bi bi-cart3" aria-hidden="true"></i>
          <span class="position-absolute top-0 start-100 translate-middle badge rounded-pill bg-danger">
            {{ cartStore.totalItems }}
          </span>
        </router-link>
        <button
          class="navbar-toggler"
          type="button"
          aria-controls="navbarNav"
          :aria-expanded="mobileNavExpanded"
          aria-label="Toggle navigation"
          @click="mobileNavExpanded = !mobileNavExpanded"
        >
          <span class="navbar-toggler-icon"></span>
        </button>
        <div id="navbarNav" class="collapse navbar-collapse" :class="{ show: mobileNavExpanded }">
          <ul class="navbar-nav ms-auto">
            <!-- Cart Icon (only visible when authenticated) -->
            <li class="nav-item" v-if="authStore.isAuthenticated && !isMobileNavbar">
              <router-link to="/cart" class="nav-link position-relative">
                <i class="bi bi-cart3" style="font-size: 1.2rem;"></i>
                <span 
                  v-if="cartStore.totalItems > 0" 
                  class="position-absolute top-0 start-100 translate-middle badge rounded-pill bg-danger"
                  style="font-size: 0.7rem;"
                >
                  {{ cartStore.totalItems }}
                </span>
              </router-link>
            </li>
            <li class="nav-item" v-if="!authStore.isAuthenticated">
              <router-link to="/auth/login" class="nav-link">{{ t('nav.login') }}</router-link>
            </li>
            <li class="nav-item" v-if="!authStore.isAuthenticated">
              <router-link to="/auth/register" class="nav-link">{{ t('nav.register') }}</router-link>
            </li>
            <li class="nav-item" v-if="authStore.isAuthenticated">
              <router-link to="/profile" class="nav-link">
                <i class="bi bi-person-circle"></i> {{ t('nav.profile') }}
              </router-link>
            </li>
            <li class="nav-item" v-if="authStore.isAuthenticated">
              <span class="nav-link">{{ t('nav.welcome') }}, {{ authStore.user?.firstName || authStore.user?.username }}</span>
            </li>
            <li class="nav-item" v-if="authStore.isAuthenticated">
              <button @click="logout" class="btn btn-outline-light nav-link">{{ t('nav.logout') }}</button>
            </li>
            <li class="nav-item">
              <router-link to="/gift-cards" class="nav-link">{{ t('nav.giftCards') }}</router-link>
            </li>
            <li class="nav-item">
              <button type="button" class="btn btn-link nav-link" @click="showContactModal = true">
                {{ t('nav.contact') }}
              </button>
            </li>
            <!-- Language Switcher -->
            <li class="nav-item">
              <LanguageSwitcher />
            </li>
          </ul>
        </div>
      </div>
    </nav>

    <main class="app-content">
      <router-view />
    </main>
    <BookstoreFooter @contact="showContactModal = true" />
    <ContactModal :show="showContactModal" @close="showContactModal = false" />
  </div>
</template>

<script setup>
import { onMounted, onUnmounted, ref } from 'vue'
import { useAuthStore } from './stores/authStore'
import { useCartStore } from './stores/cartStore'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import LanguageSwitcher from './components/LanguageSwitcher.vue'
import BookstoreFooter from './components/BookstoreFooter.vue'
import ContactModal from './components/ContactModal.vue'

const authStore = useAuthStore()
const cartStore = useCartStore()
const router = useRouter()
const { t } = useI18n()
const showContactModal = ref(false)
const mobileNavExpanded = ref(false)
const isMobileNavbar = ref(false)
const mobileNavbarMedia = window.matchMedia('(max-width: 991.98px)')

const updateMobileNavbar = () => {
  isMobileNavbar.value = mobileNavbarMedia.matches
}

onMounted(() => {
  updateMobileNavbar()
  mobileNavbarMedia.addEventListener('change', updateMobileNavbar)
})

onUnmounted(() => {
  mobileNavbarMedia.removeEventListener('change', updateMobileNavbar)
})

router.afterEach(() => {
  mobileNavExpanded.value = false
})

const logout = () => {
  authStore.logout()
  cartStore.clearCart()
  router.push('/auth/login')
}
</script>

<style>
body {
  background-color: #f5f5f5;
}

.app {
  display: flex;
  flex-direction: column;
  min-height: 100vh;
}

.app-content {
  flex: 1;
  min-width: 0;
}
</style>
