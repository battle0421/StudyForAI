import { createHttp, authHeader, handleUnauthorized } from './client'

const http = createHttp()

/** 获取可用的 AI 提供商列表 */
export function fetchProviders() {
  return http.get('/providers').then((res) => res.data)
}

/** 同步对话 */
export function chat(provider, messages) {
  return http.post('/chat', { provider, messages }).then((res) => res.data)
}

/**
 * 流式对话（SSE over fetch POST）
 * 后端每条事件数据为 JSON：{type: 'delta'|'done'|'error', content}
 */
export async function chatStream(provider, messages, { onDelta, signal } = {}) {
  const resp = await fetch('/api/chat/stream', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...authHeader() },
    body: JSON.stringify({ provider, messages }),
    signal
  })
  if (!resp.ok) {
    if (resp.status === 401) handleUnauthorized()
    const data = await resp.json().catch(() => ({}))
    throw new Error(data.error || `请求失败（HTTP ${resp.status}）`)
  }

  const reader = resp.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''

  while (true) {
    const { done, value } = await reader.read()
    if (done) break
    buffer += decoder.decode(value, { stream: true })

    // SSE 事件以空行分隔
    let sep
    while ((sep = buffer.indexOf('\n\n')) >= 0) {
      const block = buffer.slice(0, sep)
      buffer = buffer.slice(sep + 2)
      for (const line of block.split('\n')) {
        if (!line.startsWith('data:')) continue
        const payload = JSON.parse(line.slice(5).trim())
        if (payload.type === 'delta') {
          onDelta?.(payload.content)
        } else if (payload.type === 'error') {
          throw new Error(payload.content)
        }
      }
    }
  }
}