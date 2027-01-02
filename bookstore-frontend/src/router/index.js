import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from '../stores/authStore'
import { setPostLoginRedirect } from '../utils/loginRedirect'

const routes = [
  {
    path: '/',
    name: 'Home',
    component: () => import('../pages/Shop.vue'),
    meta: { requiresAuth: false }
  },
  {
    path: '/auth/login',
    name: 'Login',
    component: () => import('../pages/Login.vue'),
    meta: { requiresAuth: false }
  },
  {
    path: '/auth/register',
    name: 'Register',
    component: () => import('../pages/Register.vue'),
    meta: { requiresAuth: false }
  },
  {
    path: '/auth/reset-password',
    name: 'ResetPassword',
    component: () => import('../pages/ResetPassword.vue'),
    meta: { requiresAuth: false }
  },
  {
    path: '/cart',
    name: 'Cart',
    component: () => import('../pages/Cart.vue'),
    meta: { requiresAuth: false }
  },
  {
    path: '/checkout',
    name: 'Checkout',
    component: () => import('../pages/Checkout.vue'),
    meta: { requiresAuth: true }
  },
  {
    path: '/gift-cards',
    name: 'GiftCards',
    component: () => import('../pages/GiftCards.vue'),
    meta: { requiresAuth: false }
  },
  {
    path: '/profile',
    name: 'Profile',
    component: () => import('../pages/Profile.vue'),
    meta: { requiresAuth: true }
  },
  {
    path: '/users',
    name: 'Users',
    component: () => import('../pages/Users.vue'),
    meta: { requiresAuth: true }
  },
  {
    path: '/books',
    name: 'Books',
    component: () => import('../pages/Books.vue'),
    meta: { requiresAuth: true }
  },
  {
    path: '/books/:id/reviews',
    name: 'BookReviews',
    component: () => import('../pages/BookReviews.vue'),
    meta: { requiresAuth: false }
  },
  {
    path: '/books/:id',
    name: 'BookDetails',
    component: () => import('../pages/BookDetails.vue'),
    meta: { requiresAuth: false }
  },
  {
    path: '/orders',
    name: 'Orders',
    component: () => import('../pages/Orders.vue'),
    meta: { requiresAuth: true }
  },
  {
    path: '/admin/orders',
    name: 'AllOrders',
    component: () => import('../pages/AllOrders.vue'),
    meta: { requiresAuth: true, requiresAdmin: true }
  },
  {
    path: '/admin/bulk-discounts',
    name: 'BulkDiscounts',
    component: () => import('../pages/BulkDiscounts.vue'),
    meta: { requiresAuth: true, requiresAdminRole: true }
  },
  {
    path: '/admin/reports',
    name: 'Reports',
    component: () => import('../pages/Reports.vue'),
    meta: { requiresAuth: true, requiresAdmin: true }
  }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

router.beforeEach((to, from, next) => {
  const authStore = useAuthStore()
  
  if (to.meta.requiresAuth && !authStore.isAuthenticated) {
    next({ name: 'Login', query: { redirect: to.fullPath } })
  } else if (to.meta.requiresAdminRole) {
    if (authStore.user?.userType !== 'ADMIN') {
      next('/profile')
    } else {
      next()
    }
  } else if (to.meta.requiresAdmin) {
    // Check if user has admin/super_user privileges
    const userType = authStore.user?.userType
    if (userType !== 'ADMIN' && userType !== 'SUPER_USER') {
      next('/profile') // Redirect to profile if not admin
    } else {
      next()
    }
  } else if ((to.name === 'Login' || to.name === 'Register') && authStore.isAuthenticated) {
    const redirect = typeof to.query.redirect === 'string' ? to.query.redirect : '/'
    next(redirect.startsWith('/') && !redirect.startsWith('//') ? redirect : '/')
  } else if (to.name === 'Login' && typeof to.query.redirect === 'string') {
    // Accept legacy ?redirect=... links without showing the query in the URL.
    setPostLoginRedirect(to.query.redirect)
    next({ name: 'Login', query: {} })
  } else {
    next()
  }
})

export default router
