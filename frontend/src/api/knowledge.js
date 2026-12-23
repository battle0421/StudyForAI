/**
 * 教材知识树生成（SSE over fetch POST）
 * 后端事件数据为 JSON：
 *   {type:'stage', content}                    阶段提示
 *   {type:'progress', content, done, total}    章节完成进度
 *   {type:'done', content, cached, provider}   content 为完整知识树 JSON 字符串
 *   {type:'error', content}                    错误信息
 */
import { authHeader, handleUnauthorized } from './client'

/**
 * 查询当前学生已有的知识树（后端 Redis 优先、MySQL 兜底，不触发 AI 生成）
 * 命中返回 {tree, source}，未命中返回 null
 */
export async function lookupKnowledgeTree(params) {
  const resp = await fetch('/api/knowledge/lookup', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...authHeader() },
    body: JSON.stringify(params)
  })
  if (!resp.ok) {
    if (resp.status === 401) handleUnauthorized()
    const data = await resp.json().catch(() => ({}))
    throw new Error(data.error || `请求失败（HTTP ${resp.status}）`)
  }
  const data = await resp.json()
  return data.found ? { tree: data.tree, source: data.source } : null
}

export async function generateKnowledgeTree(params, { onStage, onProgress, signal } = {}) {
  const resp = await fetch('/api/knowledge/tree', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...authHeader() },
    body: JSON.stringify(params),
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
  let result = null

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
        if (payload.type === 'stage') {
          onStage?.(payload.content)
        } else if (payload.type === 'progress') {
          onProgress?.(payload)
        } else if (payload.type === 'done') {
          result = { tree: JSON.parse(payload.content), cached: payload.cached, provider: payload.provider }
        } else if (payload.type === 'error') {
          throw new Error(payload.content)
        }
      }
    }
  }

  if (!result) throw new Error('生成中断，未收到完整知识树，请重试')
  return result
}

/** 清空当前学生的知识树缓存，返回清除条数 */
export async function clearKnowledgeCache() {
  const resp = await fetch('/api/knowledge/cache', { method: 'DELETE', headers: authHeader() })
  if (!resp.ok) {
    if (resp.status === 401) handleUnauthorized()
    const data = await resp.json().catch(() => ({}))
    throw new Error(data.error || `请求失败（HTTP ${resp.status}）`)
  }
  const data = await resp.json()
  return data.cleared ?? 0
}