<script setup>
import { nextTick, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { chatStream, fetchProviders } from '../api/ai'

const route = useRoute()

const provider = ref('')
const messages = ref([])
const input = ref('')
const loading = ref(false)
const listRef = ref(null)

const suggestions = [
  '3 × 7 等于多少呀？',
  '为什么天空是蓝色的？',
  '"春风又绿江南岸"是什么意思？',
  '帮我讲讲什么是光合作用'
]

onMounted(async () => {
  try {
    const data = await fetchProviders()
    provider.value = data.defaultProvider
  } catch (e) {
    ElMessage.warning('无法获取 AI 服务列表，请确认后端已启动：' + e.message)
  }
  // 从知识树等页面带问题跳转过来时，自动提问
  if (route.query.ask) {
    send(String(route.query.ask))
  }
})

async function scrollToBottom() {
  await nextTick()
  const el = listRef.value
  if (el) el.scrollTop = el.scrollHeight
}

async function send(text) {
  const content = (text ?? input.value).trim()
  if (!content || loading.value) return
  input.value = ''
  loading.value = true

  messages.value.push({ role: 'user', content })
  const reply = ref({ role: 'assistant', content: '' })
  messages.value.push(reply.value)
  scrollToBottom()

  // 只发送对话历史，系统提示词由后端统一注入
  const history = messages.value
    .slice(0, -1)
    .map((m) => ({ role: m.role, content: m.content }))

  try {
    await chatStream(provider.value, history, {
      onDelta: (chunk) => {
        reply.value.content += chunk
        scrollToBottom()
      }
    })
    if (!reply.value.content) {
      reply.value.content = '（AI 没有返回内容，请稍后再试）'
    }
  } catch (e) {
    messages.value.pop()
    ElMessage.error(e.message)
    input.value = content
  } finally {
    loading.value = false
    scrollToBottom()
  }
}

function clearChat() {
  messages.value = []
}
</script>

<template>
  <div class="chat-page">
    <div class="toolbar">
      <el-button text :disabled="!messages.length" @click="clearChat">🧹 清空对话</el-button>
    </div>

    <div ref="listRef" class="message-list">
      <div v-if="!messages.length" class="empty">
        <div class="empty-icon">🦉</div>
        <h2>你好呀，我是小智老师！</h2>
        <p>有不懂的问题都可以问我，我会一步步陪你想明白～</p>
        <div class="suggestions">
          <el-button
            v-for="s in suggestions"
            :key="s"
            round
            class="suggestion"
            @click="send(s)"
          >
            {{ s }}
          </el-button>
        </div>
      </div>

      <div
        v-for="(m, i) in messages"
        :key="i"
        class="message"
        :class="m.role"
      >
        <div class="avatar">{{ m.role === 'user' ? '🧒' : '🦉' }}</div>
        <div class="bubble">
          <template v-if="m.content">{{ m.content }}</template>
          <span v-else class="thinking">小智老师思考中…</span>
        </div>
      </div>
    </div>

    <div class="input-bar">
      <el-input
        v-model="input"
        type="textarea"
        :rows="2"
        resize="none"
        placeholder="把你的问题告诉小智老师吧～（Enter 发送，Shift+Enter 换行）"
        :disabled="loading"
        @keydown.enter.exact.prevent="send()"
      />
      <el-button
        type="primary"
        size="large"
        round
        :loading="loading"
        :disabled="!input.trim()"
        @click="send()"
      >
        发送 ✈️
      </el-button>
    </div>
  </div>
</template>

<style scoped>
.chat-page {
  display: flex;
  flex-direction: column;
  height: calc(100vh - 112px);
  background: #fff;
  border-radius: 16px;
  border: 2px solid #ffe3c2;
  overflow: hidden;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  padding: 12px 16px;
  border-bottom: 1px dashed #ffe3c2;
}

.message-list {
  flex: 1;
  overflow-y: auto;
  padding: 20px;
}

.empty {
  text-align: center;
  padding-top: 48px;
}

.empty-icon {
  font-size: 56px;
}

.empty h2 {
  color: var(--primary-dark);
  margin: 12px 0 4px;
}

.empty p {
  color: #b0a08f;
  margin: 0 0 20px;
}

.suggestions {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 10px;
}

.suggestion {
  margin: 0 !important;
}

.message {
  display: flex;
  gap: 10px;
  margin-bottom: 16px;
}

.message.user {
  flex-direction: row-reverse;
}

.avatar {
  font-size: 28px;
  line-height: 40px;
}

.bubble {
  max-width: 75%;
  padding: 12px 16px;
  border-radius: 14px;
  background: #fff7ec;
  border: 1px solid #ffe3c2;
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 1.7;
}

.message.user .bubble {
  background: #e8f4ff;
  border-color: #cfe8ff;
}

.thinking {
  color: #b0a08f;
}

.input-bar {
  display: flex;
  gap: 12px;
  align-items: flex-end;
  padding: 14px 16px;
  border-top: 1px dashed #ffe3c2;
  background: #fffdf9;
}
</style>