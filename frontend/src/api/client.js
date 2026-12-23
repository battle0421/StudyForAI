/**
 * 统一 HTTP 客户端：自动携带 JWT，401 时清除登录态并跳转登录页。
 * token 直接读写 localStorage，避免与 store/auth 形成循环依赖。
 */
import axios from 'axios'

export const TOKEN_KEY = 'studyai.auth.token'
export const USER_KEY = 'studyai.auth.user'

export function getToken() {
  return localStorage.getItem(TOKEN_KEY) || ''
}

/** fetch 类请求（SSE / 上传）使用的鉴权请求头 */
export function authHeader() {
  const token = getToken()
  return token ? { Authorization: `Bearer ${token}` } : {}
}

export function handleUnauthorized() {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USER_KEY)
  if (!window.location.pathname.startsWith('/login')) {
    window.location.href = '/login'
  }
}

export function createHttp(timeout = 120000) {
  const http = axios.create({ baseURL: '/api', timeout })

  http.interceptors.request.use((config) => {
    Object.assign(config.headers, authHeader())
    return config
  })

  // 统一提取后端返回的错误信息
  http.interceptors.response.use(
    (res) => res,
    (err) => {
      if (err.response?.status === 401) handleUnauthorized()
      const message = err.response?.data?.error || err.message || '网络请求失败'
      return Promise.reject(new Error(message))
    }
  )
  return http
}
