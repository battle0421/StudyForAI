<script setup>
import { computed, nextTick, ref, watch } from 'vue'

/**
 * 知识树手风琴列表：章 → 单元 → 知识点 逐级缩进展开。
 * 默认全部收起；点击章展开单元，点击单元展开知识点并打开右侧学习详情。
 */
const props = defineProps({
  tree: { type: Object, required: true },
  matchIds: { type: Object, default: () => new Set() },
  selectedId: { type: String, default: null }
})
const emit = defineEmits(['select-point', 'select-section'])

// 章节主色：供右侧详情面板着色使用
const HUES = [
  { main: '#f0821e', soft: '#fff3e4', border: '#ffd9ae' },
  { main: '#2f7de1', soft: '#e9f2ff', border: '#bcd7ff' },
  { main: '#1fa06a', soft: '#e6f7ef', border: '#b5e6cf' },
  { main: '#d6408b', soft: '#fdecf5', border: '#f6c4de' },
  { main: '#7a4fd3', soft: '#f1ebfc', border: '#d6c6f5' },
  { main: '#0e9aa7', soft: '#e5f6f8', border: '#b3e4e9' },
  { main: '#c98a08', soft: '#fdf4dd', border: '#f0dca4' },
  { main: '#e05252', soft: '#fdecec', border: '#f5c2c2' }
]
const hueOf = (i) => HUES[((i % HUES.length) + HUES.length) % HUES.length]
const CHAPTER_ICONS = ['🔢', '📐', '✖️', '➗', '📊', '🧩', '📏', '🧮']
const impLabel = (v) => (v === 3 ? '重点必考' : v === 2 ? '需要掌握' : '一般了解')

const chapters = computed(() => props.tree.chapters || [])
const openChapters = ref(new Set())
const openSections = ref(new Set())
const listEl = ref(null)

// 行元素映射：focusNode 定位滚动用
const nodeEls = {}
function setNodeEl(id, el) {
  if (el) nodeEls[id] = el
  else delete nodeEls[id]
}

function toggleChapter(index) {
  const next = new Set(openChapters.value)
  const id = `c${index}`
  if (next.has(id)) next.delete(id)
  else next.add(id)
  openChapters.value = next
}

function onSectionClick(chapterIndex, sectionIndex, section) {
  const id = `c${chapterIndex}s${sectionIndex}`
  // 点击单元：展开该单元的知识点，并打开右侧学习详情
  const next = new Set(openSections.value)
  if (!next.has(id)) next.add(id)
  openSections.value = next
  emit('select-section', {
    ...section,
    id,
    chapterIndex,
    sectionIndex,
    chapter: chapters.value[chapterIndex]?.title || '',
    hue: hueOf(chapterIndex).main
  })
}

function onPointClick(chapterIndex, sectionIndex, pointIndex, point) {
  const chapter = chapters.value[chapterIndex]
  const section = chapter?.sections?.[sectionIndex]
  emit('select-point', {
    ...point,
    id: `c${chapterIndex}s${sectionIndex}p${pointIndex}`,
    chapterIndex,
    sectionIndex,
    pointIndex,
    chapter: chapter?.title || '',
    section: section?.title || '',
    hue: hueOf(chapterIndex).main
  })
}

// ---------- 工具栏：展开 / 收起 ----------
function expandAll() {
  openChapters.value = new Set(chapters.value.map((_, i) => `c${i}`))
  const secs = new Set()
  chapters.value.forEach((c, i) => (c.sections || []).forEach((_, j) => secs.add(`c${i}s${j}`)))
  openSections.value = secs
}
function expandSections() {
  // 展开到单元：章全开，知识点层收起
  openChapters.value = new Set(chapters.value.map((_, i) => `c${i}`))
  openSections.value = new Set()
}
function collapseAll() {
  openChapters.value = new Set()
  openSections.value = new Set()
}

// ---------- 定位：展开祖先链并滚动到该行 ----------
function focusNode(id) {
  const m = /^(c\d+)(s\d+)?(p\d+)?$/.exec(id || '')
  if (!m) return
  const chaptersOpen = new Set(openChapters.value)
  const sectionsOpen = new Set(openSections.value)
  chaptersOpen.add(m[1])
  if (m[2]) sectionsOpen.add(m[1] + m[2])
  openChapters.value = chaptersOpen
  openSections.value = sectionsOpen
  nextTick(() => nodeEls[id]?.scrollIntoView({ block: 'nearest', behavior: 'smooth' }))
}

// 搜索命中时自动展开命中节点的祖先并滚动到首个命中
watch(() => props.matchIds, (ids) => {
  if (!ids || !ids.size) return
  const first = ids.values().next().value
  if (first) focusNode(first)
})

watch(() => props.tree, () => {
  collapseAll()
  nextTick(() => { if (listEl.value) listEl.value.scrollTop = 0 })
})

function fitView() { /* 列表模式无需适配画布，保留接口兼容 */ }

defineExpose({
  fitView,
  focusNode,
  expandAll,
  expandSections,
  collapseAll,
  chapterHue: (index) => hueOf(index).main
})
</script>

<template>
  <div ref="listEl" class="tree-list">
    <div v-for="(chapter, chapterIndex) in chapters" :key="chapterIndex" class="chapter-block">
      <div
        :ref="(el) => setNodeEl(`c${chapterIndex}`, el)"
        class="chapter-row"
        :class="{ open: openChapters.has(`c${chapterIndex}`) }"
        :title="openChapters.has(`c${chapterIndex}`) ? '点击收起单元' : '点击展开单元'"
        @click="toggleChapter(chapterIndex)"
      >
        <span class="caret">{{ openChapters.has(`c${chapterIndex}`) ? '▼' : '▶' }}</span>
        <span class="chapter-icon">{{ CHAPTER_ICONS[chapterIndex % CHAPTER_ICONS.length] }}</span>
        <span class="chapter-title">{{ chapter.title }}</span>
        <span class="row-meta">{{ (chapter.sections || []).length }} 单元</span>
      </div>

      <div v-if="openChapters.has(`c${chapterIndex}`)" class="chapter-children">
        <template v-for="(section, sectionIndex) in chapter.sections || []" :key="sectionIndex">
          <div
            :ref="(el) => setNodeEl(`c${chapterIndex}s${sectionIndex}`, el)"
            class="section-row"
            :class="{ active: selectedId === `c${chapterIndex}s${sectionIndex}` }"
            title="点击查看学习详情并展开知识点"
            @click="onSectionClick(chapterIndex, sectionIndex, section)"
          >
            <span class="section-dot"></span>
            <span class="section-title">{{ section.title }}</span>
            <span class="row-meta">{{ (section.points || []).length }} 知识点</span>
          </div>

          <div v-if="openSections.has(`c${chapterIndex}s${sectionIndex}`)" class="section-children">
            <div
              v-for="(point, pointIndex) in section.points || []"
              :key="pointIndex"
              :ref="(el) => setNodeEl(`c${chapterIndex}s${sectionIndex}p${pointIndex}`, el)"
              class="point-row"
              :class="{
                active: selectedId === `c${chapterIndex}s${sectionIndex}p${pointIndex}`,
                match: matchIds.has(`c${chapterIndex}s${sectionIndex}p${pointIndex}`)
              }"
              @click="onPointClick(chapterIndex, sectionIndex, pointIndex, point)"
            >
              <span class="point-dot"></span>
              <span class="point-name">{{ point.name }}</span>
              <span class="imp" :class="'imp' + (point.importance || 1)">{{ impLabel(point.importance) }}</span>
            </div>
          </div>
        </template>
      </div>
    </div>
  </div>
</template>

<style scoped>
.tree-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 10px 14px 18px;
  background: #fffdf8;
  scrollbar-width: thin;
}

/* 章行 */
.chapter-row {
  display: flex;
  align-items: center;
  gap: 9px;
  margin: 7px 0;
  padding: 12px 14px;
  border-radius: 10px;
  background: #fbf5ea;
  cursor: pointer;
  user-select: none;
  transition: background 0.15s;
}
.chapter-row:hover {
  background: #f6ecda;
}
.caret {
  flex: 0 0 14px;
  font-size: 11px;
  color: #a08c72;
}
.chapter-icon {
  font-size: 16px;
}
.chapter-title {
  flex: 1;
  min-width: 0;
  font-size: 15px;
  font-weight: 700;
  color: #4a3f35;
}
.row-meta {
  flex: 0 0 auto;
  font-size: 12px;
  color: #a08c72;
}

/* 单元层 */
.chapter-children {
  margin: 0 0 6px 21px;
  padding-left: 15px;
  border-left: 2px dashed #e6d7bf;
}
.section-row {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 10px 12px;
  border-radius: 8px;
  cursor: pointer;
  user-select: none;
  transition: background 0.15s;
}
.section-row:hover {
  background: #f2f8f0;
}
.section-row.active {
  background: #e8f7ef;
}
.section-dot {
  flex: 0 0 8px;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #1fa06a;
}
.section-title {
  flex: 1;
  min-width: 0;
  font-size: 14px;
  font-weight: 600;
  color: #4a3f35;
}
.section-row.active .section-title {
  color: #1d8a5f;
}

/* 知识点层 */
.section-children {
  margin: 2px 0 8px 4px;
  padding-left: 14px;
  border-left: 2px dashed #dfe8d8;
}
.point-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border-radius: 8px;
  cursor: pointer;
  user-select: none;
  transition: background 0.15s;
}
.point-row:hover {
  background: #fff8ec;
}
.point-row.active {
  background: #fff3e4;
}
.point-row.match {
  background: #fff4dc;
  box-shadow: inset 0 0 0 1.5px #ffb02e;
}
.point-dot {
  flex: 0 0 6px;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #f0a24a;
}
.point-name {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  line-height: 1.5;
  color: #4a3f35;
}
.imp {
  flex: 0 0 auto;
  font-size: 10px;
  font-weight: 700;
  padding: 2px 8px;
  border-radius: 999px;
}
.imp3 {
  background: #ffe9e0;
  color: #d9480f;
}
.imp2 {
  background: #e3efff;
  color: #2f7de1;
}
.imp1 {
  background: #e6f7ef;
  color: #1fa06a;
}
</style>
