<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import KnowledgeTree from '../components/KnowledgeTree.vue'
import KnowledgeDetailPanel from '../components/KnowledgeDetailPanel.vue'
import { generateKnowledgeTree, lookupKnowledgeTree } from '../api/knowledge'
import { authState } from '../store/auth'
import { regions, citiesOf, grades, semesters, years, subjectsOf, editionsOf, recommendedEdition } from '../data/curriculum'

const router = useRouter()
const route = useRoute()
// 教材选择按学生独立记忆（知识树数据后端按学生隔离）
const STORAGE_KEY = `studyai.knowledge.selection.${authState.user?.id ?? 'guest'}`
const SPLITTER_KEY = 'studyai.knowledge.treeWidthPercent'
const clamp = (value, min, max) => Math.min(max, Math.max(min, value))

// ---------- 教材选择 ----------
const saved = (() => {
  try { return JSON.parse(localStorage.getItem(STORAGE_KEY)) || {} } catch { return {} }
})()
const region = ref(saved.region || '全国通用')
const city = ref(saved.city || '')
const grade = ref(saved.grade || '三年级')
const semester = ref(saved.semester || '上学期')
const subject = ref(saved.subject || '数学')
const edition = ref(saved.edition || '人教版')
const year = ref(years.includes(saved.year) ? saved.year : years[0])

const subjectOptions = computed(() => subjectsOf(grade.value))
const editionOptions = computed(() => editionsOf(grade.value, subject.value))
const cityOptions = computed(() => citiesOf(region.value))

// 省份变化 → 修正城市；年级变化 → 修正学科；地区/年级/学科变化 → 推荐对应版本
watch(region, () => {
  if (!cityOptions.value.includes(city.value)) city.value = cityOptions.value[0]
})
watch(grade, (value) => {
  if (!subjectsOf(value).includes(subject.value)) subject.value = subjectsOf(value)[0]
})
watch(subjectOptions, (list) => {
  if (!list.includes(subject.value)) subject.value = list[0]
})
watch([region, grade, subject], () => {
  edition.value = recommendedEdition(region.value, grade.value, subject.value)
})
watch(editionOptions, (list) => {
  if (!list.includes(edition.value)) edition.value = list[0]
})

onMounted(async () => {
  if (!cityOptions.value.includes(city.value)) city.value = cityOptions.value[0]
  if (!subjectOptions.value.includes(subject.value)) subject.value = subjectOptions.value[0]
  if (!editionOptions.value.includes(edition.value)) {
    edition.value = recommendedEdition(region.value, grade.value, subject.value)
  }
  // 从批改页跳转过来：按查询参数切换教材维度并定位到具体知识点
  const q = route.query
  let jump = null
  if (q.c !== undefined && q.s !== undefined && q.p !== undefined) {
    jumping.value = true
    if (q.grade) grade.value = String(q.grade)
    if (q.semester) semester.value = String(q.semester)
    if (q.subject) subject.value = String(q.subject)
    jump = { c: Number(q.c), s: Number(q.s), p: Number(q.p), name: q.name ? String(q.name) : '' }
  }
  // 进入页面自动恢复该学生已生成的知识树（Redis 优先、MySQL 兜底，不调 AI）
  await loadExistingTree()
  if (jump) {
    focusJumpPoint(jump)
    jumping.value = false
  }
})

// 跳转定位中：暂停维度切换触发的自动查询，避免重复请求
const jumping = ref(false)

function focusJumpPoint({ c, s, p, name }) {
  if (!tree.value) return
  const point = tree.value.chapters?.[c]?.sections?.[s]?.points?.[p]
  if (!point) {
    ElMessage.info('知识树已更新，该知识点位置失效，请重新生成后再试')
    return
  }
  // 借用搜索命中逻辑自动展开目标节点的祖先链
  search.value = name || point.name || ''
  openPoint({ id: `c${c}s${s}p${p}`, chapterIndex: c, sectionIndex: s, pointIndex: p, name: point.name })
  nextTick(() => treeRef.value?.focusNode(`c${c}s${s}p${p}`))
  ElMessage.success(`已定位到知识点「${point.name}」🎯`)
}

// ---------- 查询已有知识树（不调 AI） ----------
const looking = ref(false)

/** 展示已查询到的知识树 */
function showTree(hit) {
  tree.value = hit.tree
  clearSelection()
  meta.value = { cached: true, source: hit.source }
  state.value = 'ready'
  search.value = ''
}

async function loadExistingTree(manual = false) {
  if (looking.value || state.value === 'loading') return
  looking.value = true
  try {
    const selection = {
      region: region.value, city: city.value, grade: grade.value,
      semester: semester.value, subject: subject.value, edition: edition.value,
      year: year.value
    }
    if (manual) localStorage.setItem(STORAGE_KEY, JSON.stringify(selection))
    const hit = await lookupKnowledgeTree(selection)
    if (hit) {
      showTree(hit)
    } else if (manual) {
      ElMessage.info('这份教材还没有生成过知识树，点击「生成知识树」让 AI 老师备课吧 🌳')
    }
  } catch (error) {
    // 自动查询失败不打扰用户；手动查询给出明确提示
    if (manual) ElMessage.error('查询失败：' + error.message)
  } finally {
    looking.value = false
  }
}

// 切换年级/学期/学科（知识树唯一维度）时自动查询对应学生的知识树；防止级联变更重复触发
let autoLookupTimer = null
watch([grade, semester, subject], () => {
  clearTimeout(autoLookupTimer)
  autoLookupTimer = setTimeout(() => {
    if (state.value === 'loading' || looking.value || jumping.value) return
    // 先清空当前展示，避免残留其他学科/学期的旧树
    tree.value = null
    clearSelection()
    state.value = 'idle'
    loadExistingTree(true)
  }, 300)
})

// ---------- 生成流程 ----------
const state = ref('idle') // idle | loading | ready | error
const tree = ref(null)
const meta = ref({ cached: false })
const stageText = ref('')
const progress = ref({ done: 0, total: 0 })
const errorMsg = ref('')
let controller = null

const percentage = computed(() =>
  progress.value.total ? Math.round((progress.value.done / progress.value.total) * 100) : 0
)

async function generate(refresh = false) {
  if (state.value === 'loading') return
  localStorage.setItem(STORAGE_KEY, JSON.stringify({
    region: region.value, city: city.value, grade: grade.value, semester: semester.value,
    subject: subject.value, edition: edition.value, year: year.value
  }))
  state.value = 'loading'
  stageText.value = '正在连接 AI 老师…'
  progress.value = { done: 0, total: 0 }
  controller = new AbortController()
  try {
    const result = await generateKnowledgeTree(
      {
        region: region.value, city: city.value, grade: grade.value,
        semester: semester.value, subject: subject.value, edition: edition.value,
        year: year.value, refresh
      },
      {
        onStage: (text) => { stageText.value = text },
        onProgress: (payload) => {
          stageText.value = payload.content
          progress.value = { done: payload.done, total: payload.total }
        },
        signal: controller.signal
      }
    )
    tree.value = result.tree
    clearSelection()
    meta.value = { cached: result.cached }
    state.value = 'ready'
    search.value = ''
    ElMessage.success(result.cached ? '知识树已从缓存加载 ⚡' : '知识树生成完成 🌳')
  } catch (error) {
    if (error.name === 'AbortError') {
      state.value = tree.value ? 'ready' : 'idle'
      return
    }
    errorMsg.value = error.message
    state.value = 'error'
  } finally {
    controller = null
  }
}

function cancelGenerate() {
  controller?.abort()
}

/** 生成入口：已存在知识树时需确认，取消则直接展示现有树 */
async function startGenerate() {
  if (state.value === 'loading') return
  try {
    const hit = await lookupKnowledgeTree({
      region: region.value, city: city.value, grade: grade.value,
      semester: semester.value, subject: subject.value, edition: edition.value,
      year: year.value
    })
    if (hit) {
      try {
        await ElMessageBox.confirm(
          '你这个学期的这门学科已经有知识树了，重新生成会覆盖现有的知识树（约需 1~2 分钟）。确定要重新生成吗？',
          '🌳 已存在知识树',
          { confirmButtonText: '覆盖重新生成', cancelButtonText: '查看现有知识树', type: 'warning' }
        )
      } catch {
        // 取消：直接展示已有的知识树
        showTree(hit)
        return
      }
      await generate(true)
      return
    }
  } catch { /* 预查失败不阻塞，继续走正常生成流程 */ }
  await generate(false)
}

// ---------- 统计 / 搜索 ----------
const stats = computed(() => {
  if (!tree.value) return { chapters: 0, sections: 0, points: 0 }
  const chapters = tree.value.chapters || []
  const sections = chapters.reduce((total, chapter) => total + (chapter.sections || []).length, 0)
  const points = chapters.reduce(
    (total, chapter) => total + (chapter.sections || []).reduce((sum, section) => sum + (section.points || []).length, 0),
    0
  )
  return { chapters: chapters.length, sections, points }
})

const search = ref('')
const matchIdx = ref(0)
const matches = computed(() => {
  const query = search.value.trim().toLowerCase()
  if (!query || !tree.value) return []
  const items = []
  ;(tree.value.chapters || []).forEach((chapter, chapterIndex) =>
    (chapter.sections || []).forEach((section, sectionIndex) =>
      (section.points || []).forEach((point, pointIndex) => {
        if ((point.name || '').toLowerCase().includes(query) || (point.detail || '').toLowerCase().includes(query)) {
          items.push({
            id: `c${chapterIndex}s${sectionIndex}p${pointIndex}`,
            chapterIndex,
            sectionIndex,
            pointIndex
          })
        }
      })
    )
  )
  return items
})
const matchIds = computed(() => new Set(matches.value.map((item) => item.id)))

const treeRef = ref(null)
watch(matches, (list) => {
  matchIdx.value = 0
  if (list.length) nextTick(() => treeRef.value?.focusNode(list[0].id))
})

function jumpMatch(step) {
  if (!matches.value.length) return
  matchIdx.value = (matchIdx.value + step + matches.value.length) % matches.value.length
  const match = matches.value[matchIdx.value]
  openPoint(match)
  nextTick(() => treeRef.value?.focusNode(match.id))
}

// ---------- 左右选中状态 ----------
const selectedChapterIndex = ref(null)
const selectedSectionIndex = ref(0)
const selectedPointKey = ref(null)
const selectedNodeId = ref(null)
const selectedChapterHue = ref('#f0821e')
const detailMobileOpen = ref(false)

const selectedChapter = computed(() => {
  const index = selectedChapterIndex.value
  if (index === null) return null
  const chapter = tree.value?.chapters?.[index]
  return chapter ? { ...chapter, hue: selectedChapterHue.value } : null
})

function showDetailOnNarrowScreen() {
  if (window.matchMedia('(max-width: 1099px)').matches) detailMobileOpen.value = true
}

function chapterHue(index) {
  return treeRef.value?.chapterHue?.(index) || '#f0821e'
}

function openSection(section) {
  const chapterIndex = section.chapterIndex ?? selectedChapterIndex.value
  const sectionIndex = section.sectionIndex ?? 0
  if (chapterIndex === null || chapterIndex < 0) return
  selectedChapterIndex.value = chapterIndex
  selectedSectionIndex.value = sectionIndex
  selectedPointKey.value = null
  selectedNodeId.value = section.id || `c${chapterIndex}s${sectionIndex}`
  selectedChapterHue.value = section.hue || chapterHue(chapterIndex)
  showDetailOnNarrowScreen()
}

function openPoint(point) {
  const chapterIndex = point.chapterIndex ?? selectedChapterIndex.value
  const sectionIndex = point.sectionIndex ?? selectedSectionIndex.value
  const pointIndex = point.pointIndex ?? 0
  if (chapterIndex === null || chapterIndex < 0) return
  selectedChapterIndex.value = chapterIndex
  selectedSectionIndex.value = sectionIndex
  selectedPointKey.value = pointIndex
  selectedNodeId.value = point.id || `c${chapterIndex}s${sectionIndex}p${pointIndex}`
  selectedChapterHue.value = point.hue || chapterHue(chapterIndex)
  showDetailOnNarrowScreen()
}

function selectSectionFromPanel(index) {
  if (selectedChapterIndex.value === null) return
  selectedSectionIndex.value = index
  selectedPointKey.value = null
  selectedNodeId.value = `c${selectedChapterIndex.value}s${index}`
}

function selectPointFromPanel(index) {
  if (selectedChapterIndex.value === null) return
  selectedPointKey.value = index
  selectedNodeId.value = `c${selectedChapterIndex.value}s${selectedSectionIndex.value}p${index}`
}

function clearSelection() {
  selectedChapterIndex.value = null
  selectedSectionIndex.value = 0
  selectedPointKey.value = null
  selectedNodeId.value = null
  detailMobileOpen.value = false
}

function askTeacher(point) {
  router.push({
    path: '/chat',
    query: {
      ask: `请用${tree.value.grade}学生能听懂的方式，给我详细讲讲「${point.name}」这个知识点（${tree.value.subject} · ${tree.value.edition}${tree.value.year ? ' · ' + tree.value.year : ''}）`
    }
  })
}

// ---------- 左右分隔条 ----------
const workspaceRef = ref(null)
const treeWidthPercent = ref((() => {
  try {
    const value = Number(localStorage.getItem(SPLITTER_KEY))
    return Number.isFinite(value) && value >= 42 && value <= 68 ? value : 62
  } catch {
    return 62
  }
})())
const resizingWorkspace = ref(false)
let workspaceResizeState = null

function startWorkspaceResize(event) {
  if (event.button !== 0 || !workspaceRef.value || window.innerWidth < 1100) return
  event.preventDefault()
  workspaceResizeState = {
    pointerId: event.pointerId,
    startX: event.clientX,
    startPercent: treeWidthPercent.value,
    width: workspaceRef.value.getBoundingClientRect().width
  }
  resizingWorkspace.value = true
  event.currentTarget.setPointerCapture(event.pointerId)
  document.body.style.cursor = 'col-resize'
}

function moveWorkspaceResize(event) {
  if (!workspaceResizeState) return
  const deltaPercent = (event.clientX - workspaceResizeState.startX) / workspaceResizeState.width * 100
  treeWidthPercent.value = Math.round(clamp(workspaceResizeState.startPercent + deltaPercent, 42, 68))
}

function endWorkspaceResize(event) {
  if (!workspaceResizeState) return
  if (event.currentTarget.hasPointerCapture(workspaceResizeState.pointerId)) {
    event.currentTarget.releasePointerCapture(workspaceResizeState.pointerId)
  }
  workspaceResizeState = null
  resizingWorkspace.value = false
  document.body.style.cursor = ''
  try {
    localStorage.setItem(SPLITTER_KEY, String(treeWidthPercent.value))
  } catch { /* 本地存储不可用时忽略 */ }
}

// ---------- 导出 ----------
function exportJson() {
  const blob = new Blob([JSON.stringify(tree.value, null, 2)], { type: 'application/json' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = `${tree.value.subject}_${tree.value.grade}${tree.value.semester}_${tree.value.edition}_${tree.value.year || '最新'}_知识树.json`
  link.click()
  URL.revokeObjectURL(url)
  ElMessage.success('已导出知识树 JSON 📦')
}

onBeforeUnmount(() => {
  controller?.abort()
  clearTimeout(autoLookupTimer)
  document.body.style.cursor = ''
})
</script>

<template>
  <div class="knowledge-page">
    <!-- 教材选择面板 -->
    <div class="picker-card">
      <div class="picker-fields">
        <label class="field">
          <span class="field-label">📍 地区</span>
          <el-select v-model="region" filterable :disabled="state === 'loading'" style="width: 128px">
            <el-option v-for="item in regions" :key="item" :label="item" :value="item" />
          </el-select>
        </label>
        <label class="field">
          <span class="field-label">🏙️ 城市</span>
          <el-select
            v-model="city"
            filterable
            :disabled="state === 'loading' || cityOptions.length <= 1"
            style="width: 128px"
          >
            <el-option v-for="item in cityOptions" :key="item" :label="item" :value="item" />
          </el-select>
        </label>
        <label class="field">
          <span class="field-label">🎓 年级</span>
          <el-select v-model="grade" :disabled="state === 'loading'" style="width: 110px">
            <el-option v-for="item in grades" :key="item" :label="item" :value="item" />
          </el-select>
        </label>
        <label class="field">
          <span class="field-label">🗓️ 学期</span>
          <el-select v-model="semester" :disabled="state === 'loading'" style="width: 106px">
            <el-option v-for="item in semesters" :key="item" :label="item" :value="item" />
          </el-select>
        </label>
        <label class="field">
          <span class="field-label">📐 学科</span>
          <el-select v-model="subject" :disabled="state === 'loading'" style="width: 122px">
            <el-option v-for="item in subjectOptions" :key="item" :label="item" :value="item" />
          </el-select>
        </label>
        <label class="field">
          <span class="field-label">📚 教材版本</span>
          <el-select v-model="edition" :disabled="state === 'loading'" style="width: 150px">
            <el-option v-for="item in editionOptions" :key="item" :label="item" :value="item" />
          </el-select>
        </label>
        <label class="field">
          <span class="field-label">📅 年份</span>
          <el-select v-model="year" :disabled="state === 'loading'" style="width: 106px">
            <el-option v-for="item in years" :key="item" :label="item === years[0] ? `${item}（最新）` : item" :value="item" />
          </el-select>
        </label>
      </div>
      <div class="gen-actions">
        <el-button
          round
          class="lookup-btn"
          :loading="looking"
          :disabled="state === 'loading'"
          @click="loadExistingTree(true)"
        >
          🔍 查询
        </el-button>
        <el-button
          type="primary"
          round
          class="gen-btn"
          :loading="state === 'loading'"
          @click="startGenerate"
        >
          {{ state === 'loading' ? '生成中…' : '🌳 生成知识树' }}
        </el-button>
      </div>
    </div>

    <!-- 空状态 -->
    <div v-if="state === 'idle'" class="stage-card idle">
      <div class="idle-tree">🌳</div>
      <h2>把整本教材，变成一棵知识树</h2>
      <p>选好地区、城市、年级、学期、学科、教材版本和年份，AI 老师会按该年份现行教材梳理出每一章、每一节的详细知识点。</p>
      <div class="legend">
        <span class="lg root">📘 教材</span><span class="arrow">→</span>
        <span class="lg chapter">章</span><span class="arrow">→</span>
        <span class="lg section">单元</span><span class="arrow">→</span>
        <span class="lg point">知识点（讲解 · 要点 · 例题 · 易错）</span>
      </div>
      <p class="tip">点击章逐层展开单元与知识点，点击单元在右侧查看学习详情。</p>
    </div>

    <!-- 生成中 -->
    <div v-else-if="state === 'loading'" class="stage-card loading">
      <div class="owl">🦉</div>
      <h2>小智老师正在备课…</h2>
      <p class="stage-text">{{ stageText }}</p>
      <el-progress
        class="gen-progress"
        :percentage="percentage"
        :indeterminate="!progress.total"
        :duration="2"
        :stroke-width="14"
        color="#ff9f43"
        striped
        striped-flow
      />
      <p class="tip">正在联网核对最新教材，首次生成约需 1~3 分钟，生成后会缓存，下次秒开 ⚡</p>
      <el-button round @click="cancelGenerate">取消生成</el-button>
    </div>

    <!-- 失败 -->
    <div v-else-if="state === 'error'" class="stage-card error">
      <div class="idle-tree">🌧️</div>
      <h2>哎呀，生成失败了</h2>
      <p class="err-msg">{{ errorMsg }}</p>
      <el-button type="primary" round @click="startGenerate">🔄 再试一次</el-button>
    </div>

    <!-- 左右知识工作区 -->
    <div v-else ref="workspaceRef" class="knowledge-workspace">
      <section class="tree-workspace" :style="{ flexBasis: treeWidthPercent + '%' }">
        <div class="tree-toolbar">
          <div class="stats">
            <el-tag effect="plain" type="warning" size="small">{{ stats.chapters }} 章</el-tag>
            <el-tag effect="plain" type="primary" size="small">{{ stats.sections }} 单元</el-tag>
            <el-tag effect="plain" type="success" size="small">{{ stats.points }} 知识点</el-tag>
            <el-tag v-if="meta.cached" effect="dark" type="info" size="small">🔥 缓存</el-tag>
          </div>

          <div class="search-box">
            <el-input
              v-model="search"
              placeholder="搜索知识点…"
              clearable
              style="width: 220px"
              @keydown.enter.prevent="jumpMatch(1)"
            >
              <template #prefix>🔍</template>
            </el-input>
            <template v-if="search.trim()">
              <span class="match-count">{{ matches.length ? `${matchIdx + 1}/${matches.length}` : '无结果' }}</span>
              <el-button-group>
                <el-button size="small" :disabled="!matches.length" @click="jumpMatch(-1)">↑</el-button>
                <el-button size="small" :disabled="!matches.length" @click="jumpMatch(1)">↓</el-button>
              </el-button-group>
            </template>
          </div>
        </div>

        <div class="tree-actions">
          <el-button size="small" round @click="treeRef?.expandAll()">全部展开</el-button>
          <el-button size="small" round @click="treeRef?.collapseAll()">全部收起</el-button>
          <el-button size="small" round @click="exportJson">📦 导出</el-button>
          <el-button size="small" round type="warning" plain :loading="state === 'loading'" @click="generate(true)">
            🔄 重新生成
          </el-button>
        </div>

        <KnowledgeTree
          ref="treeRef"
          :tree="tree"
          :match-ids="matchIds"
          :selected-id="selectedNodeId"
          @select-point="openPoint"
          @select-section="openSection"
        />
      </section>

      <div
        class="workspace-resizer"
        :class="{ resizing: resizingWorkspace }"
        role="separator"
        aria-orientation="vertical"
        title="拖动调整左右宽度"
        @pointerdown="startWorkspaceResize"
        @pointermove="moveWorkspaceResize"
        @pointerup="endWorkspaceResize"
        @pointercancel="endWorkspaceResize"
      >
        <span></span>
      </div>

      <KnowledgeDetailPanel
        class="detail-panel"
        :class="{ 'mobile-open': detailMobileOpen }"
        :tree="tree"
        :chapter="selectedChapter"
        :section-index="selectedSectionIndex"
        :point-key="selectedPointKey"
        @select-section="selectSectionFromPanel"
        @select-point="selectPointFromPanel"
        @ask="askTeacher"
        @close="clearSelection"
      />

      <div v-if="detailMobileOpen" class="detail-backdrop" @click="detailMobileOpen = false"></div>
    </div>
  </div>
</template>

<style scoped>
.knowledge-page {
  display: flex;
  flex-direction: column;
  gap: 10px;
  height: calc(100vh - 112px);
}

/* 选择面板 */
.picker-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  background: #fff;
  border: 2px solid #ffe3c2;
  border-radius: 14px;
  padding: 9px 14px;
}
.picker-fields {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 10px;
}
.field {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.field-label {
  font-size: 11px;
  font-weight: 600;
  line-height: 1.2;
  color: #8d7b68;
}
.gen-actions {
  display: flex;
  flex-direction: row;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}
.gen-actions .el-button {
  margin-left: 0 !important;
}
.gen-btn {
  min-width: 136px;
  font-weight: 700;
}
.lookup-btn {
  color: #1fa06a;
  border-color: #bfe8d4;
  background: #f0fbf6;
}
.lookup-btn:hover {
  color: #178a5a;
  border-color: #1fa06a;
  background: #e2f7ec;
}

/* 各状态舞台 */
.stage-card {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  text-align: center;
  background: #fff;
  border: 2px solid #ffe3c2;
  border-radius: 16px;
  padding: 32px;
  gap: 10px;
}
.stage-card h2 {
  margin: 4px 0;
  color: var(--primary-dark);
}
.stage-card p {
  margin: 0;
  color: #9b8871;
  max-width: 560px;
  line-height: 1.7;
}
.idle-tree {
  font-size: 64px;
}
.legend {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  justify-content: center;
  gap: 8px;
  margin-top: 10px;
}
.lg {
  font-size: 13px;
  font-weight: 600;
  padding: 6px 14px;
  border-radius: 999px;
  border: 2px solid;
}
.lg.root { background: linear-gradient(135deg, #ffb35c, #f0821e); border-color: #e2622b; color: #fff; }
.lg.chapter { background: #fff; border-color: #2f7de1; color: #2f7de1; }
.lg.section { background: #e6f7ef; border-color: #1fa06a; color: #1fa06a; }
.lg.point { background: #fdecf5; border-color: #d6408b; color: #d6408b; }
.arrow { color: #c2ae95; font-weight: 700; }
.tip { font-size: 12px; color: #b0a08f !important; }
.owl {
  font-size: 60px;
  animation: owl-bob 1.4s ease-in-out infinite;
}
@keyframes owl-bob {
  50% { transform: translateY(-10px) rotate(-6deg); }
}
.stage-text {
  font-weight: 600;
  color: #8d7b68 !important;
}
.gen-progress {
  width: min(440px, 80%);
  margin: 8px 0;
}
.err-msg {
  color: #d9480f !important;
  background: #fff3e4;
  border: 1px dashed #ffd9ae;
  border-radius: 10px;
  padding: 10px 16px;
}

/* 左右工作区 */
.knowledge-workspace {
  position: relative;
  flex: 1;
  min-height: 0;
  display: flex;
  align-items: stretch;
}
.tree-workspace {
  flex: 0 1 auto;
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
  background: #fff;
  border: 2px solid #ffe3c2;
  border-radius: 16px;
  overflow: hidden;
}
.tree-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  padding: 9px 14px 4px;
}
.stats,
.search-box {
  display: flex;
  align-items: center;
  gap: 6px;
}
.search-box {
  gap: 8px;
}
.tree-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  padding: 6px 14px 10px;
  border-bottom: 1px dashed #ffe3c2;
}
.tree-actions .el-button {
  margin-left: 0 !important;
}
.match-count {
  font-size: 12px;
  color: #a08c72;
  min-width: 36px;
  text-align: center;
}
.workspace-resizer {
  flex: 0 0 10px;
  display: flex;
  align-items: center;
  justify-content: center;
  cursor: col-resize;
  touch-action: none;
  user-select: none;
}
.workspace-resizer span {
  width: 3px;
  height: 46px;
  border-radius: 999px;
  background: #ffe3c2;
  transition: background 0.15s;
}
.workspace-resizer:hover span,
.workspace-resizer.resizing span {
  background: #f0821e;
}
.detail-panel {
  flex: 1 1 0;
  min-width: 360px;
}
.detail-backdrop {
  display: none;
}

@media (max-width: 1099px) {
  .tree-workspace {
    flex: 1 1 100% !important;
  }
  .workspace-resizer {
    display: none;
  }
  .detail-panel {
    position: absolute;
    top: 0;
    right: 0;
    bottom: 0;
    z-index: 21;
    width: min(460px, 92vw);
    min-width: 0;
    transform: translateX(calc(100% + 16px));
    transition: transform 0.2s ease;
    box-shadow: -10px 0 30px rgba(120, 85, 40, 0.14);
  }
  .detail-panel.mobile-open {
    transform: translateX(0);
  }
  .detail-backdrop {
    display: block;
    position: absolute;
    inset: 0;
    z-index: 20;
    background: rgba(74, 63, 53, 0.28);
  }
}

@media (max-width: 768px) {
  .knowledge-page {
    height: calc(100vh - 96px);
  }
  .detail-panel {
    width: 100%;
    border-radius: 12px;
  }
  .tree-toolbar {
    align-items: flex-start;
  }
  .search-box {
    order: 3;
    width: 100%;
  }
  .search-box .el-input {
    width: 100% !important;
  }
  .tree-actions {
    width: 100%;
  }
}
</style>
