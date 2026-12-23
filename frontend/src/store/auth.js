/**
 * 登录状态（轻量响应式模块，不引入 Pinia）：
 * token / user 持久化在 localStorage，供路由守卫、导航栏与 API 层共享。
 */
import { computed, reactive } from 'vue'
import { login as loginApi, fetchMe } from '../api/auth'
import { TOKEN_KEY, USER_KEY } from '../api/client'

function readUser() {
  try {
    return JSON.parse(localStorage.getItem(USER_KEY)) || null
  } catch {
    return null
  }
}

export const authState = reactive({
  token: localStorage.getItem(TOKEN_KEY) || '',
  user: readUser()
})

export const isLoggedIn = computed(() => Boolean(authState.token))
export const isAdmin = computed(() => authState.user?.role === 'ADMIN')

export function setSession(token, user) {
  authState.token = token
  authState.user = user
  localStorage.setItem(TOKEN_KEY, token)
  localStorage.setItem(USER_KEY, JSON.stringify(user))
}

export function setUser(user) {
  authState.user = user
  localStorage.setItem(USER_KEY, JSON.stringify(user))
}

export function clearSession() {
  authState.token = ''
  authState.user = null
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USER_KEY)
}

export async function login(username, password) {
  const data = await loginApi(username, password)
  setSession(data.token, data.user)
  return data.user
}

/** 拉取最新用户信息（资料修改后同步本地缓存） */
export async function refreshMe() {
  const data = await fetchMe()
  setUser(data.user)
  return data.user
}
