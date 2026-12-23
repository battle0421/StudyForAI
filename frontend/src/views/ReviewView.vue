<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { fetchProviders } from '../api/ai'
import { reviewHomework } from '../api/review'

const providers = ref([])
const provider = ref('')
const providersLoading = ref(false)
const providerError = ref('')
const subject = ref('数学')
const grade = ref('四年级')
const note = ref('')
const files = ref([])
const result = ref('')
const resultProvider = ref('')
const currentPage = ref(0)

/** 将 AI 返回的文本解析为结构化卡片数据 */
const parsedPages = computed(() => {
  if (!result.value) return []
  const text = result.value
  const pages = []

  // 提取各段
  const resultSection = extractSection(text, '【批改结果】', ['【学习建议】'])
  const adviceSection = extractSection(text, '【学习建议】', [])

  // 解析批改结果表格行（7 列：题号 | 对错 | 题目 | 学生作答 | 单元章节 | 知识点 | 简要解析）
  const lines = resultSection.split('\n').filter((l) => {
    const t = l.trim()
    return t && !t.startsWith('题号') && !t.startsWith('示例') && !t.startsWith('注意') && t.includes('|')
  })

  lines.forEach((line) => {
    const parts = line.split('|').map((p) => p.trim())
    if (parts.length < 2) return

    let num, status, question, studentAnswer, chapter, knowledge, explain
    if (parts.length >= 7) {
      ;[num, status, question, studentAnswer, chapter, knowledge, explain] = parts
    } else if (parts.length === 6) {
      // 兼容无题目的 6 列格式
      ;[num, status, studentAnswer, chapter, knowledge, explain] = parts
      question = ''
    } else if (parts.length === 5) {
      ;[num, status, studentAnswer, chapter, knowledge] = parts
      question = ''
      explain = ''
    } else if (parts.length === 4) {
      ;[num, status, chapter, knowledge] = parts
      question = ''
      studentAnswer = ''
      explain = ''
    } else {
      ;[num, status] = parts
      question = ''
      studentAnswer = ''
      chapter = ''
      knowledge = ''
      explain = ''
    }

    const isCorrect = status.includes('✓') || status.includes('正确')
    const isWrong = status.includes('✗') || status.includes('错误')
    const isUnknown = status.includes('?') || status.includes('无法辨认')

    pages.push({
      type: 'question',
      num,
      status,
      isCorrect,
      isWrong,
      isUnknown,
      question: question || '',
      studentAnswer: studentAnswer || '',
      chapter: chapter || '',
      knowledge: knowledge || '',
      explain: explain || ''
    })
  })

  // 学习建议作为最后一页
  if (adviceSection.trim()) {
    pages.push({ type: 'advice', content: adviceSection.trim() })
  }

  // 如果没有解析出任何页，整体作为单页展示
  if (!pages.length) {
    pages.push({ type: 'raw', content: text })
  }
  return pages
})

const totalPages = computed(() => parsedPages.value.length)
const currentCard = computed(() => parsedPages.value[currentPage.value] || null)

function extractSection(fullText, startMarker, endMarkers) {
  const startIdx = fullText.indexOf(startMarker)
  if (startIdx < 0) return ''
  let endIdx = fullText.length
  for (const m of endMarkers) {
    const idx = fullText.indexOf(m, startIdx + startMarker.length)
    if (idx > 0 && idx < endIdx) endIdx = idx
  }
  return fullText.slice(startIdx + startMarker.length, endIdx).trim()
}

function prevPage() {
  if (currentPage.value > 0) currentPage.value--
}
function nextPage() {
  if (currentPage.value < totalPages.value - 1) currentPage.value++
}
function goPage(idx) {
  currentPage.value = idx
}
const errorMessage = ref('')
const loading = ref(false)
const uploadProgress = ref(0)
const dragging = ref(false)
const fileInput = ref(null)

const visionProviders = computed(() => providers.value.filter((item) => item.available && item.visionAvailable))
const currentProvider = computed(() => visionProviders.value.find((item) => item.name === provider.value))
const canSubmit = computed(() => files.value.length > 0 && !loading.value)

async function loadProviders(showMessage = false) {
  providersLoading.value = true
  providerError.value = ''
  try {
    const data = await fetchProviders()
    providers.value = data.providers || []
    const availableProviders = visionProviders.value
    if (!availableProviders.some((item) => item.name === provider.value)) {
      provider.value = availableProviders[0]?.name || ''
    }
    if (!provider.value) {
      providerError.value = '当前没有可用的图片理解模型，请检查后端视觉模型和 API Key 配置'
      if (showMessage) ElMessage.warning(providerError.value)
    }
  } catch (e) {
    providerError.value = '无法获取 AI 服务列表：' + e.message
    if (showMessage) ElMessage.error(providerError.value)
  } finally {
    providersLoading.value = false
  }
}

onMounted(() => loadProviders())

onBeforeUnmount(() => {
  files.value.forEach((item) => URL.revokeObjectURL(item.url))
})

function chooseFiles() {
  if (!loading.value) fileInput.value?.click()
}

function addFiles(selectedFiles) {
  if (loading.value) return
  const allowedTypes = ['image/jpeg', 'image/jpg', 'image/png', 'image/webp']

  for (const file of selectedFiles) {
    if (!allowedTypes.includes(file.type)) {
      ElMessage.error('仅支持 JPEG、PNG 和 WebP 格式的图片')
      continue
    }
    if (file.size > 5 * 1024 * 1024) {
      ElMessage.error(`“${file.name}”超过 5MB，请压缩后重试`)
      continue
    }
    if (files.value.length >= 3) {
      ElMessage.warning('每次最多上传 3 张图片')
      break
    }
    if (files.value.some((item) => item.file.name === file.name && item.file.size === file.size)) {
      continue
    }
    files.value.push({
      id: `${Date.now()}-${files.value.length}-${file.name}`,
      file,
      url: URL.createObjectURL(file)
    })
  }
}

function handleFileChange(event) {
  addFiles(event.target.files)
  event.target.value = ''
}

function handleDrop(event) {
  dragging.value = false
  addFiles(event.dataTransfer.files)
}

function removeFile(id) {
  const index = files.value.findIndex((item) => item.id === id)
  if (index < 0) return
  URL.revokeObjectURL(files.value[index].url)
  files.value.splice(index, 1)
}

function reset() {
  files.value.forEach((item) => URL.revokeObjectURL(item.url))
  files.value = []
  result.value = ''
  resultProvider.value = ''
  currentPage.value = 0
  errorMessage.value = ''
  note.value = ''
  uploadProgress.value = 0
}

async function submit() {
  if (!files.value.length) {
    ElMessage.warning('请先上传作业图片')
    return
  }
  if (!provider.value) {
    await loadProviders(true)
    if (!provider.value) return
  }

  loading.value = true
  errorMessage.value = ''
  result.value = ''
  uploadProgress.value = 0
  try {
    const data = await reviewHomework({
      provider: provider.value,
      images: files.value.map((item) => item.file),
      subject: subject.value,
      grade: grade.value,
      note: note.value
    }, {
      onUploadProgress: (event) => {
        uploadProgress.value = event.total ? Math.round((event.loaded / event.total) * 100) : 0
      }
    })
    result.value = data.result
    resultProvider.value = data.provider
    currentPage.value = 0
  } catch (e) {
    errorMessage.value = e.message
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="review-page">
    <header class="page-heading">
      <div>
        <h2>作业批改</h2>
        <p>上传纸质作业或手写练习照片，AI 老师逐题检查并讲解错题。</p>
      </div>
      <div class="model-badge" :class="{ unavailable: !currentProvider }">
        <span class="status-dot"></span>
        {{ currentProvider?.visionModel || '视觉模型未就绪' }}
      </div>
    </header>

    <div class="review-grid">
      <section class="panel upload-panel">
        <div class="panel-title">
          <h3>上传作业</h3>
          <span>{{ files.length }}/3 张</span>
        </div>

        <input
          ref="fileInput"
          type="file"
          accept="image/jpeg,image/png,image/webp"
          multiple
          hidden
          @change="handleFileChange"
        />

        <div
          class="drop-zone"
          :class="{ dragging, disabled: loading }"
          role="button"
          tabindex="0"
          @click="chooseFiles"
          @keydown.enter.prevent="chooseFiles"
          @dragover.prevent="dragging = true"
          @dragleave.prevent="dragging = false"
          @drop.prevent="handleDrop"
        >
          <div class="upload-symbol">+</div>
          <p class="drop-title">点击选择或拖拽作业图片到这里</p>
          <p class="drop-hint">支持 JPG、PNG、WebP，单张不超过 5MB，最多 3 张</p>
        </div>

        <div v-if="files.length" class="preview-grid">
          <div v-for="item in files" :key="item.id" class="preview-item">
            <img :src="item.url" :alt="item.file.name" />
            <button
              type="button"
              class="remove-button"
              title="移除图片"
              :disabled="loading"
              @click.stop="removeFile(item.id)"
            >
              ×
            </button>
            <span class="file-name">{{ item.file.name }}</span>
          </div>
        </div>

        <div v-if="providerError" class="provider-alert">
          <span>{{ providerError }}</span>
          <el-button link type="primary" :loading="providersLoading" @click="loadProviders(true)">重试</el-button>
        </div>

        <div class="review-options">
          <label class="field">
            <span>年级</span>
            <el-select v-model="grade" :disabled="loading">
              <el-option
                v-for="item in ['一年级', '二年级', '三年级', '四年级', '五年级', '六年级']"
                :key="item"
                :label="item"
                :value="item"
              />
            </el-select>
          </label>
          <label class="field">
            <span>学科</span>
            <el-select v-model="subject" :disabled="loading">
              <el-option
                v-for="item in ['数学', '语文', '英语', '科学', '其他']"
                :key="item"
                :label="item"
                :value="item"
              />
            </el-select>
          </label>
        </div>

        <label class="field note-field">
          <span>批改要求 <small>选填</small></span>
          <el-input
            v-model="note"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            resize="none"
            placeholder="例如：请重点讲解应用题，并用适合四年级孩子的方式说明。"
            :disabled="loading"
          />
        </label>

        <label v-if="visionProviders.length > 1" class="field provider-field">
          <span>视觉模型服务</span>
          <el-select v-model="provider" :disabled="loading">
            <el-option
              v-for="item in visionProviders"
              :key="item.name"
              :label="`${item.name}（${item.visionModel}）`"
              :value="item.name"
            />
          </el-select>
        </label>

        <div class="actions">
          <el-button :disabled="loading || !files.length" @click="reset">清空</el-button>
          <el-button type="primary" size="large" :loading="loading" :disabled="!canSubmit" @click="submit">
            开始批改
          </el-button>
        </div>
        <p class="privacy-tip">图片仅用于本次批改，不在服务器保存。</p>
      </section>

      <section class="panel result-panel">
        <div class="panel-title">
          <h3>批改结果</h3>
          <span v-if="resultProvider">{{ resultProvider }}</span>
        </div>

        <div v-if="loading" class="state-box loading-state">
          <div class="spinner"></div>
          <h4>AI 老师正在认真批改</h4>
          <p>正在识别题目和作答，请稍等一会儿…</p>
          <el-progress v-if="uploadProgress > 0 && uploadProgress < 100" :percentage="uploadProgress" />
        </div>

        <div v-else-if="errorMessage" class="state-box error-state">
          <h4>批改没有完成</h4>
          <p>{{ errorMessage }}</p>
          <el-button type="primary" plain @click="submit">重新批改</el-button>
        </div>

        <div v-else-if="result" class="paged-result">
          <!-- 顶部概要条 -->
          <div v-if="totalPages > 1" class="result-summary-bar">
            共 {{ parsedPages.filter(p => p.type === 'question').length }} 题，
            ✓ {{ parsedPages.filter(p => p.isCorrect).length }} 正确，
            ✗ {{ parsedPages.filter(p => p.isWrong).length }} 错误
          </div>

          <!-- 卡片区域 -->
          <div class="card-viewport">
            <Transition name="slide" mode="out-in">
              <div :key="currentPage" class="question-card">
                <template v-if="currentCard.type === 'question'">
                  <div class="card-header">
                    <span class="q-num">{{ currentCard.num }}</span>
                    <span
                      class="q-status"
                      :class="{ correct: currentCard.isCorrect, wrong: currentCard.isWrong, unknown: currentCard.isUnknown }"
                    >{{ currentCard.status }}</span>
                    <span v-if="currentCard.studentAnswer" class="q-answer">作答：{{ currentCard.studentAnswer }}</span>
                  </div>
                  <div v-if="currentCard.question" class="card-question">
                    <p>{{ currentCard.question }}</p>
                  </div>
                  <div v-if="currentCard.chapter || currentCard.knowledge" class="card-meta">
                    <span v-if="currentCard.chapter" class="meta-item">📖 {{ currentCard.chapter }}</span>
                    <span v-if="currentCard.knowledge" class="meta-item">💡 {{ currentCard.knowledge }}</span>
                  </div>
                  <div v-if="currentCard.explain" class="card-explain">
                    <h5>解析</h5>
                    <p>{{ currentCard.explain }}</p>
                  </div>
                </template>
                <template v-else-if="currentCard.type === 'advice'">
                  <div class="card-header">
                    <span class="q-num">📝 学习建议</span>
                  </div>
                  <div class="card-advice"><p>{{ currentCard.content }}</p></div>
                </template>
                <template v-else>
                  <div class="card-raw">{{ currentCard.content }}</div>
                </template>
              </div>
            </Transition>
          </div>

          <!-- 翻页控件 -->
          <div v-if="totalPages > 1" class="pager">
            <el-button :disabled="currentPage === 0" circle @click="prevPage">‹</el-button>
            <div class="pager-dots">
              <span
                v-for="(p, i) in parsedPages"
                :key="i"
                class="dot"
                :class="{ active: i === currentPage, [p.isCorrect ? 'dot-ok' : p.isWrong ? 'dot-err' : 'dot-na']: p.type === 'question' }"
                @click="goPage(i)"
              ></span>
            </div>
            <span class="pager-info">{{ currentPage + 1 }} / {{ totalPages }}</span>
            <el-button :disabled="currentPage >= totalPages - 1" circle @click="nextPage">›</el-button>
          </div>
        </div>

        <div v-else class="state-box empty-state">
          <div class="result-placeholder">批改报告</div>
          <h4>这里会显示逐题批改结果</h4>
          <p>包含整体概况、逐题判断、错题讲解和学习建议。</p>
          <ul>
            <li>照片尽量平整、光线充足、字迹清晰</li>
            <li>每次按页面顺序上传，批改会更准确</li>
            <li>可以补充批改要求，突出重点需求</li>
          </ul>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.review-page {
  min-height: calc(100vh - 112px);
}

.page-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  margin-bottom: 18px;
}

.page-heading h2 {
  margin: 0 0 6px;
  color: var(--primary-dark);
  font-size: 24px;
}

.page-heading p {
  margin: 0;
  color: #8d7d6d;
  font-size: 14px;
}

.model-badge {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
  padding: 8px 12px;
  border: 1px solid #ffe3c2;
  border-radius: 999px;
  background: #fff;
  color: #9a6a36;
  font-size: 12px;
}

.status-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #67c23a;
}

.model-badge.unavailable {
  border-color: #f0c0c0;
  color: #b46a6a;
}

.model-badge.unavailable .status-dot {
  background: #c0c0c0;
}

.provider-alert {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 14px;
  padding: 10px 12px;
  border: 1px solid #f3d8ae;
  border-radius: 10px;
  background: #fff8e8;
  color: #9a6a36;
  font-size: 12px;
  line-height: 1.6;
}

.provider-alert :deep(.el-button) {
  flex-shrink: 0;
}

.review-grid {
  display: grid;
  grid-template-columns: minmax(340px, 0.9fr) minmax(420px, 1.1fr);
  gap: 18px;
  align-items: start;
}

.panel {
  padding: 20px;
  border: 2px solid #ffe3c2;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 6px 20px rgba(226, 157, 79, 0.08);
}

.panel-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 16px;
}

.panel-title h3 {
  margin: 0;
  color: var(--text-main);
  font-size: 17px;
}

.panel-title span {
  color: #a08f7e;
  font-size: 12px;
}

.drop-zone {
  padding: 28px 18px;
  border: 2px dashed #ffc98a;
  border-radius: 14px;
  background: #fffaf3;
  text-align: center;
  cursor: pointer;
  transition: border-color 0.2s, background 0.2s, transform 0.2s;
}

.drop-zone:hover,
.drop-zone.dragging {
  border-color: var(--primary);
  background: #fff3e2;
}

.drop-zone.disabled {
  cursor: not-allowed;
  opacity: 0.65;
}

.upload-symbol {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 44px;
  height: 44px;
  margin-bottom: 10px;
  border-radius: 50%;
  background: #ffe8c9;
  color: var(--primary-dark);
  font-size: 28px;
  line-height: 1;
}

.drop-title {
  margin: 0 0 6px;
  color: #6f5a46;
  font-weight: 600;
}

.drop-hint {
  margin: 0;
  color: #aa9784;
  font-size: 12px;
}

.preview-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
  margin-top: 14px;
}

.preview-item {
  position: relative;
  overflow: hidden;
  border: 1px solid #ffe3c2;
  border-radius: 10px;
  background: #fffaf3;
}

.preview-item img {
  display: block;
  width: 100%;
  height: 100px;
  object-fit: cover;
}

.file-name {
  display: block;
  overflow: hidden;
  padding: 5px 7px;
  color: #8d7d6d;
  font-size: 11px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.remove-button {
  position: absolute;
  top: 5px;
  right: 5px;
  width: 24px;
  height: 24px;
  padding: 0;
  border: none;
  border-radius: 50%;
  background: rgba(74, 63, 53, 0.72);
  color: #fff;
  font-size: 18px;
  line-height: 22px;
  cursor: pointer;
}

.review-options {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
  margin-top: 18px;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 7px;
  color: #6f5a46;
  font-size: 13px;
  font-weight: 600;
}

.field small {
  color: #aa9784;
  font-weight: 400;
}

.field :deep(.el-select),
.field :deep(.el-textarea) {
  width: 100%;
}

.note-field,
.provider-field {
  margin-top: 14px;
}

.actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 20px;
}

.privacy-tip {
  margin: 12px 0 0;
  color: #aa9784;
  font-size: 12px;
  text-align: right;
}

.result-panel {
  min-height: 520px;
}

.state-box {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  min-height: 440px;
  padding: 30px;
  text-align: center;
}

.state-box h4 {
  margin: 16px 0 8px;
  color: #6f5a46;
  font-size: 17px;
}

.state-box p {
  max-width: 420px;
  margin: 0;
  color: #a08f7e;
  font-size: 14px;
  line-height: 1.7;
}

.state-box ul {
  margin: 24px 0 0;
  padding-left: 20px;
  color: #9a8876;
  font-size: 13px;
  line-height: 2;
  text-align: left;
}

.result-placeholder {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 92px;
  height: 108px;
  border: 2px solid #ffd7aa;
  border-radius: 10px;
  background: #fff8ee;
  color: #d69a57;
  font-weight: 600;
}

.spinner {
  width: 42px;
  height: 42px;
  border: 4px solid #ffe8c9;
  border-top-color: var(--primary);
  border-radius: 50%;
  animation: spin 0.9s linear infinite;
}

.loading-state :deep(.el-progress) {
  width: min(320px, 80%);
  margin-top: 20px;
}

.error-state :deep(.el-button) {
  margin-top: 20px;
}

.result-content {
  min-height: 440px;
  padding: 18px;
  border-radius: 12px;
  background: #fffaf3;
  color: #574839;
  font-size: 14px;
  line-height: 1.9;
  white-space: pre-wrap;
  word-break: break-word;
}

/* ---- 翻页批改卡片 ---- */
.paged-result {
  display: flex;
  flex-direction: column;
  min-height: 440px;
}

.result-summary-bar {
  padding: 10px 14px;
  margin-bottom: 12px;
  border-radius: 10px;
  background: #f0faf0;
  color: #4a7c4a;
  font-size: 13px;
  font-weight: 600;
}

.card-viewport {
  flex: 1;
  overflow: hidden;
}

.question-card {
  padding: 20px;
  border: 1.5px solid #ffe3c2;
  border-radius: 14px;
  background: #fffdf8;
  box-shadow: 0 4px 16px rgba(226, 157, 79, 0.06);
}

.card-header {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
}

.q-num {
  font-size: 16px;
  font-weight: 700;
  color: #574839;
}

.q-status {
  padding: 3px 10px;
  border-radius: 999px;
  font-size: 13px;
  font-weight: 600;
}

.q-status.correct {
  background: #e8f8e8;
  color: #389e38;
}

.q-status.wrong {
  background: #fdecec;
  color: #d04545;
}

.q-status.unknown {
  background: #f5f0e8;
  color: #9a8876;
}

.q-answer {
  padding: 3px 10px;
  border-radius: 8px;
  background: #eef4ff;
  color: #3a6bc5;
  font-size: 13px;
  font-weight: 500;
}

.card-question {
  margin-bottom: 12px;
  padding: 12px 14px;
  border-radius: 10px;
  background: #f8f6f2;
  border-left: 3px solid #d4c8bc;
}

.card-question p {
  margin: 0;
  color: #574839;
  font-size: 14px;
  line-height: 1.7;
  white-space: pre-wrap;
}

.card-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 14px;
}

.meta-item {
  padding: 4px 10px;
  border-radius: 8px;
  background: #fff3e2;
  color: #9a6a36;
  font-size: 12px;
}

.card-explain {
  padding: 14px;
  border-radius: 10px;
  background: #fff8ee;
  border-left: 3px solid #ffc98a;
}

.card-explain h5 {
  margin: 0 0 8px;
  color: #9a6a36;
  font-size: 13px;
}

.card-explain p {
  margin: 0;
  color: #574839;
  font-size: 14px;
  line-height: 1.8;
  white-space: pre-wrap;
}

.card-advice p {
  margin: 0;
  color: #574839;
  font-size: 14px;
  line-height: 1.9;
  white-space: pre-wrap;
}

.card-raw {
  color: #574839;
  font-size: 14px;
  line-height: 1.9;
  white-space: pre-wrap;
  word-break: break-word;
}

.pager {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 12px;
  padding-top: 16px;
}

.pager-dots {
  display: flex;
  gap: 6px;
}

.dot {
  width: 10px;
  height: 10px;
  border-radius: 50%;
  background: #e0d6cc;
  cursor: pointer;
  transition: transform 0.2s, background 0.2s;
}

.dot.active {
  transform: scale(1.3);
  background: var(--primary);
}

.dot.dot-ok { background: #a3d9a3; }
.dot.dot-err { background: #f5a8a8; }
.dot.dot-na { background: #d4c8bc; }

.dot.dot-ok.active { background: #389e38; }
.dot.dot-err.active { background: #d04545; }

.pager-info {
  color: #8d7d6d;
  font-size: 13px;
  min-width: 48px;
  text-align: center;
}

/* 翻页动画 */
.slide-enter-active,
.slide-leave-active {
  transition: transform 0.25s ease, opacity 0.25s ease;
}

.slide-enter-from {
  transform: translateX(24px);
  opacity: 0;
}

.slide-leave-to {
  transform: translateX(-24px);
  opacity: 0;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

@media (max-width: 980px) {
  .review-grid {
    grid-template-columns: 1fr;
  }

  .result-panel,
  .state-box {
    min-height: 360px;
  }
}

@media (max-width: 560px) {
  .page-heading {
    align-items: flex-start;
    flex-direction: column;
  }

  .panel {
    padding: 16px;
  }

  .review-options {
    grid-template-columns: 1fr;
  }
}
</style>
