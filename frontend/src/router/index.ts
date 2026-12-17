import { createRouter, createWebHashHistory } from 'vue-router'

/**
 * 用 hash 路由：前端构建产物由 Spring Boot 静态托管，
 * hash 模式不需要服务端配置"任意路径回退到 index.html"。
 */
const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    {
      path: '/login',
      name: 'login',
      component: () => import('@/views/Login.vue'),
      meta: { public: true }
    },
    {
      path: '/',
      component: () => import('@/layouts/MainLayout.vue'),
      redirect: '/dashboard',
      children: [
        { path: 'dashboard', name: 'dashboard', component: () => import('@/views/Dashboard.vue') },
        { path: 'agents', name: 'agents', component: () => import('@/views/Agents.vue') },
        { path: 'resources', name: 'resources', component: () => import('@/views/Resources.vue') },
        { path: 'policies', name: 'policies', component: () => import('@/views/Policies.vue') },
        { path: 'audit', name: 'audit', component: () => import('@/views/AuditLogs.vue') },
        { path: 'risk', name: 'risk', component: () => import('@/views/RiskEvents.vue') },
        { path: 'playground', name: 'playground', component: () => import('@/views/Playground.vue') }
      ]
    },
    { path: '/:pathMatch(.*)*', redirect: '/dashboard' }
  ]
})

router.beforeEach((to) => {
  const token = localStorage.getItem('ag_token')
  if (!to.meta.public && !token) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  if (to.path === '/login' && token) {
    return { path: '/dashboard' }
  }
  return true
})

export default router
