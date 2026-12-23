import { createRouter, createWebHistory } from 'vue-router'
import ChatView from '../views/ChatView.vue'
import KnowledgeView from '../views/KnowledgeView.vue'
import ReviewView from '../views/ReviewView.vue'
import LoginView from '../views/LoginView.vue'
import StudentsView from '../views/StudentsView.vue'
import { authState } from '../store/auth'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/chat' },
    { path: '/login', name: 'login', component: LoginView, meta: { title: '登录', full: true, guest: true } },
    { path: '/chat', name: 'chat', component: ChatView, meta: { title: 'AI 答疑', requiresAuth: true } },
    { path: '/knowledge', name: 'knowledge', component: KnowledgeView, meta: { title: '知识树', wide: true, requiresAuth: true } },
    { path: '/review', name: 'review', component: ReviewView, meta: { title: '作业批改', wide: true, requiresAuth: true } },
    { path: '/students', name: 'students', component: StudentsView, meta: { title: '学生管理', requiresAuth: true, admin: true } }
    // 后续功能页在此注册：出题练习 / 学习计划 ...
  ]
})

// 登录守卫：未登录跳登录页，管理员页面校验角色
router.beforeEach((to) => {
  const authed = Boolean(authState.token)
  if (to.meta.guest) {
    return authed ? { path: '/chat' } : true
  }
  if (to.meta.requiresAuth && !authed) {
    return { path: '/login', query: to.path !== '/chat' ? { redirect: to.fullPath } : {} }
  }
  if (to.meta.admin && authState.user?.role !== 'ADMIN') {
    return { path: '/chat' }
  }
  return true
})

router.afterEach((to) => {
  document.title = to.meta.title ? `${to.meta.title} - AI 学习小助手` : 'AI 学习小助手'
})

export default router
