<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'

/**
 * 知识故障树画布：根节点（教材）→ 章 → 节 → 知识点，自上而下故障树布局。
 * 支持拖拽平移、滚轮缩放、节点折叠展开、搜索高亮定位。
 */
const props = defineProps({
  tree: { type: Object, required: true },
  matchIds: { type: Object, default: () => new Set() },
  selectedId: { type: String, default: null }
})
const emit = defineEmits(['select-point', 'select-chapter', 'select-section'])

// 布局常量：各层级的纵向位置与节点尺寸
const LEVEL_Y = [0, 168, 330, 486]
const SIZE = {
  root: { w: 264, h: 78 },
  chapter: { w: 184, h: 86 },
  section: { w: 176, h: 66 },
  point: { w: 176, h: 92 }
}
const GAP = 26

// 章节配色：同一章的节与知识点继承同一色系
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

const viewport = ref(null)
const scale = ref(1)
const panX = ref(0)
const panY = ref(0)
const dragging = ref(false)
const collapsed = ref(new Set())

function defaultCollapsed() {
  // 默认展开到章一级，点击章展开小节，点击小节展开知识点
  return new Set((props.tree.chapters || []).map((_, i) => `c${i}`))
}

// ---------- 布局：经典整齐树布局，叶子横向排开，父节点居中于子节点上方 ----------
const layout = computed(() => {
  const t = props.tree
  const root = {
    id: 'root', type: 'root', data: t, hue: 0,
    children: (t.chapters || []).map((c, i) => ({
      id: `c${i}`, type: 'chapter', data: c, hue: i, chapterIndex: i,
      sectionCount: (c.sections || []).length,
      pointCount: (c.sections || []).reduce((a, s) => a + (s.points || []).length, 0),
      children: (c.sections || []).map((s, j) => ({
        id: `c${i}s${j}`, type: 'section', data: s, hue: i,
        chapterIndex: i, sectionIndex: j,
        pointCount: (s.points || []).length,
        children: (s.points || []).map((p, k) => ({
          id: `c${i}s${j}p${k}`, type: 'point', data: p, hue: i,
          chapterIndex: i, sectionIndex: j, pointIndex: k,
          path: { chapter: c.title, section: s.title }, children: []
        }))
      }))
    }))
  }

  const nodes = []
  const edges = []
  const isCollapsed = (n) => collapsed.value.has(n.id)

  function measure(n) {
    const own = SIZE[n.type].w + GAP
    if (!n.children.length || isCollapsed(n)) {
      n.span = own
    } else {
      let w = 0
      n.children.forEach((k) => { w += measure(k) })
      n.span = Math.max(own, w)
    }
    return n.span
  }

  function place(n, left, depth) {
    const { w, h } = SIZE[n.type]
    n.x = left + n.span / 2 - w / 2
    n.y = LEVEL_Y[depth]
    n.w = w
    n.h = h
    nodes.push(n)
    if (n.children.length && !isCollapsed(n)) {
      const kidsW = n.children.reduce((a, k) => a + k.span, 0)
      let cx = left + (n.span - kidsW) / 2
      for (const k of n.children) {
        place(k, cx, depth + 1)
        edges.push({
          id: `${n.id}-${k.id}`,
          x1: n.x + w / 2, y1: n.y + h,
          x2: k.x + k.w / 2, y2: k.y,
          hue: k.hue
        })
        cx += k.span
      }
    }
  }

  const width = measure(root)
  place(root, 0, 0)
  const height = Math.max(...nodes.map((n) => n.y + n.h)) + 48
  return { nodes, edges, width, height }
})

function edgePath(e) {
  const midY = (e.y1 + e.y2) / 2
  return `M ${e.x1} ${e.y1} L ${e.x1} ${midY} L ${e.x2} ${midY} L ${e.x2} ${e.y2}`
}

function nodeStyle(n) {
  const hue = hueOf(n.hue)
  return {
    left: `${n.x}px`, top: `${n.y}px`, width: `${n.w}px`, height: `${n.h}px`,
    '--hue': hue.main, '--hue-soft': hue.soft, '--hue-border': hue.border
  }
}

const isCollapsed = (n) => collapsed.value.has(n.id)
const impLabel = (v) => (v === 3 ? '★ 重点' : v === 2 ? '◆ 掌握' : '○ 了解')

// ---------- 平移 / 缩放 ----------
const clamp = (v, lo, hi) => Math.min(hi, Math.max(lo, v))
let drag = null
let suppressClick = false

function onPointerDown(e) {
  if (e.button !== 0) return
  suppressClick = false
  drag = {
    pointerId: e.pointerId,
    x: e.clientX,
    y: e.clientY,
    px: panX.value,
    py: panY.value,
    moved: false,
    captured: false
  }
}
function onPointerMove(e) {
  if (!drag) return
  const dx = e.clientX - drag.x
  const dy = e.clientY - drag.y
  if (Math.abs(dx) + Math.abs(dy) > 4) {
    drag.moved = true
    dragging.value = true
    // 仅在真正拖动后捕获指针，避免正常点击节点时 click 事件被画布接管
    if (!drag.captured) {
      viewport.value.setPointerCapture(drag.pointerId)
      drag.captured = true
    }
  }
  if (drag.moved) {
    panX.value = drag.px + dx
    panY.value = drag.py + dy
  }
}
function onPointerUp() {
  suppressClick = !!drag?.moved
  if (drag?.captured && viewport.value.hasPointerCapture(drag.pointerId)) {
    viewport.value.releasePointerCapture(drag.pointerId)
  }
  drag = null
  dragging.value = false
}

function zoomAt(factor, cx, cy) {
  const ns = clamp(scale.value * factor, 0.08, 2.5)
  const k = ns / scale.value
  panX.value = cx - k * (cx - panX.value)
  panY.value = cy - k * (cy - panY.value)
  scale.value = ns
}
function onWheel(e) {
  const rect = viewport.value.getBoundingClientRect()
  zoomAt(e.deltaY < 0 ? 1.12 : 1 / 1.12, e.clientX - rect.left, e.clientY - rect.top)
}
function zoomIn() {
  zoomAt(1.25, viewport.value.clientWidth / 2, viewport.value.clientHeight / 2)
}
function zoomOut() {
  zoomAt(1 / 1.25, viewport.value.clientWidth / 2, viewport.value.clientHeight / 2)
}
function resetZoom() {
  zoomAt(1 / scale.value, viewport.value.clientWidth / 2, viewport.value.clientHeight / 2)
}

function fitView() {
  if (!viewport.value) return
  const vw = viewport.value.clientWidth
  const vh = viewport.value.clientHeight
  const { width, height } = layout.value
  const s = clamp(Math.min((vw - 60) / width, (vh - 60) / height), 0.08, 1.15)
  scale.value = s
  panX.value = (vw - width * s) / 2
  panY.value = Math.max(20, (vh - height * s) / 2)
}

function focusNode(id) {
  const n = layout.value.nodes.find((x) => x.id === id)
  if (!n || !viewport.value) return
  const s = Math.max(scale.value, 0.9)
  scale.value = s
  panX.value = viewport.value.clientWidth / 2 - (n.x + n.w / 2) * s
  panY.value = viewport.value.clientHeight / 2 - (n.y + n.h / 2) * s
}

// 展开后自动聚焦当前节点及其可见后代，确保向下展开的内容进入视野
function focusSubtree(id) {
  nextTick(() => {
    if (!viewport.value) return
    const prefix = id.includes('s') ? id + 'p' : id + 's'
    const nodes = layout.value.nodes.filter((n) => n.id === id || n.id.startsWith(prefix))
    if (!nodes.length) return
    const minX = Math.min(...nodes.map((n) => n.x))
    const minY = Math.min(...nodes.map((n) => n.y))
    const maxX = Math.max(...nodes.map((n) => n.x + n.w))
    const maxY = Math.max(...nodes.map((n) => n.y + n.h))
    const vw = viewport.value.clientWidth
    const vh = viewport.value.clientHeight
    const s = clamp(Math.min((vw - 80) / (maxX - minX), (vh - 80) / (maxY - minY)), 0.08, 1.15)
    scale.value = s
    panX.value = (vw - (maxX - minX) * s) / 2 - minX * s
    panY.value = Math.max(20, (vh - (maxY - minY) * s) / 2 - minY * s)
  })
}

// ---------- 折叠 / 展开 ----------
function toggle(n) {
  const next = new Set(collapsed.value)
  if (next.has(n.id)) next.delete(n.id)
  else next.add(n.id)
  collapsed.value = next
  focusSubtree(n.id)
}
function expandAll() {
  collapsed.value = new Set()
  nextTick(fitView)
}
function expandSections() {
  collapsed.value = new Set(
    layout.value.nodes.filter((n) => n.type === 'section').map((n) => n.id)
  )
  nextTick(fitView)
}
function collapseAll() {
  collapsed.value = defaultCollapsed()
  nextTick(fitView)
}

function expandNode(n) {
  if (!collapsed.value.has(n.id)) return
  const next = new Set(collapsed.value)
  next.delete(n.id)
  collapsed.value = next
  nextTick(() => focusSubtree(n.id))
}

function onNodeClick(n) {
  if (suppressClick) return
  if (n.type === 'root') {
    fitView()
  } else if (n.type === 'point') {
    emit('select-point', {
      ...n.data,
      id: n.id,
      chapterIndex: n.chapterIndex,
      sectionIndex: n.sectionIndex,
      pointIndex: n.pointIndex,
      chapter: n.path.chapter,
      section: n.path.section,
      hue: hueOf(n.hue).main
    })
  } else if (n.type === 'chapter') {
    expandNode(n)
    emit('select-chapter', {
      ...n.data,
      id: n.id,
      chapterIndex: n.chapterIndex,
      hue: hueOf(n.hue).main
    })
  } else {
    expandNode(n)
    emit('select-section', {
      ...n.data,
      id: n.id,
      chapterIndex: n.chapterIndex,
      sectionIndex: n.sectionIndex,
      chapter: layout.value.nodes.find((node) => node.id === `c${n.chapterIndex}`)?.data.title || '',
      hue: hueOf(n.hue).main
    })
  }
}

// 搜索命中时自动展开命中节点的祖先
watch(() => props.matchIds, (ids) => {
  if (!ids || !ids.size) return
  const next = new Set(collapsed.value)
  for (const id of ids) {
    const m = /^(c\d+)(s\d+)?p\d+$/.exec(id)
    if (m) {
      next.delete(m[1])
      if (m[2]) next.delete(m[1] + m[2])
    }
  }
  collapsed.value = next
})

watch(() => props.tree, () => {
  collapsed.value = defaultCollapsed()
  nextTick(fitView)
})

let resizeObserver = null
onMounted(() => {
  collapsed.value = defaultCollapsed()
  nextTick(fitView)
  resizeObserver = new ResizeObserver(() => fitView())
  resizeObserver.observe(viewport.value)
})
onBeforeUnmount(() => resizeObserver?.disconnect())

defineExpose({
  fitView,
  focusNode,
  expandAll,
  expandSections,
  collapseAll,
  zoomIn,
  zoomOut,
  resetZoom,
  chapterHue: (index) => hueOf(index).main
})
</script>

<template>
  <div
    ref="viewport"
    class="ft-viewport"
    :class="{ dragging }"
    @pointerdown="onPointerDown"
    @pointermove="onPointerMove"
    @pointerup="onPointerUp"
    @pointercancel="onPointerUp"
    @wheel.prevent="onWheel"
  >
    <div
      class="ft-canvas"
      :style="{
        width: layout.width + 'px',
        height: layout.height + 'px',
        transform: `translate(${panX}px, ${panY}px) scale(${scale})`
      }"
    >
      <svg class="ft-edges" :width="layout.width" :height="layout.height">
        <g v-for="e in layout.edges" :key="e.id">
          <path :d="edgePath(e)" />
          <circle :cx="e.x1" :cy="e.y1 + 7" r="4.5" :fill="hueOf(e.hue).main" />
        </g>
      </svg>

      <div
        v-for="n in layout.nodes"
        :key="n.id"
        class="ft-node"
        :class="[n.type, { off: isCollapsed(n) && n.children.length, match: n.type === 'point' && matchIds.has(n.id), selected: selectedId === n.id }]"
        :style="nodeStyle(n)"
        :title="n.type === 'chapter' ? '点击查看本单元知识点' : n.type === 'section' ? (isCollapsed(n) ? '点击向下展开' : '点击向上收起') : ''"
        @click="onNodeClick(n)"
      >
        <template v-if="n.type === 'root'">
          <span class="root-icon">📘</span>
          <span class="root-text">
            <span class="root-title">{{ n.data.subject }} · {{ n.data.grade }}{{ n.data.semester }}</span>
            <span class="root-sub">{{ n.data.edition }}{{ n.data.year ? ' · ' + n.data.year : '' }} ｜ {{ n.data.region }}</span>
          </span>
        </template>

        <template v-else-if="n.type === 'chapter'">
          <span class="node-title">{{ n.data.title }}</span>
          <span class="node-meta">
            <span class="counts">{{ n.sectionCount }} 小节 · {{ n.pointCount }} 知识点</span>
            <span class="chapter-action">知识点 ›</span>
          </span>
        </template>

        <template v-else-if="n.type === 'section'">
          <span class="node-title">{{ n.data.title }}</span>
          <span class="node-meta">
            <span class="counts">{{ n.pointCount }} 个知识点</span>
            <button
              class="chev"
              :title="isCollapsed(n) ? '展开知识点' : '收起知识点'"
              @pointerdown.stop
              @click.stop="toggle(n)"
            >{{ isCollapsed(n) ? '▾' : '▴' }}</button>
          </span>
        </template>

        <template v-else>
          <span class="node-title">{{ n.data.name }}</span>
          <span class="point-foot">
            <span class="imp" :class="'imp' + (n.data.importance || 1)">{{ impLabel(n.data.importance) }}</span>
            <span class="detail-hint">详情 ›</span>
          </span>
        </template>
      </div>
    </div>

    <div class="ft-zoom" @pointerdown.stop>
      <button title="缩小" @click="zoomOut">−</button>
      <span class="zoom-val">{{ Math.round(scale * 100) }}%</span>
      <button title="放大" @click="zoomIn">＋</button>
      <button title="适应窗口" @click="fitView">⤢</button>
      <button title="实际大小" @click="resetZoom">1:1</button>
    </div>
  </div>
</template>

<style scoped>
.ft-viewport {
  position: relative;
  flex: 1;
  min-height: 0;
  overflow: hidden;
  cursor: grab;
  background: #fffdf8;
  touch-action: none;
  user-select: none;
}
.ft-viewport.dragging {
  cursor: grabbing;
}

.ft-canvas {
  position: absolute;
  left: 0;
  top: 0;
  transform-origin: 0 0;
  background-image: radial-gradient(#f3e4cf 1.2px, transparent 1.2px);
  background-size: 26px 26px;
}

.ft-edges {
  position: absolute;
  left: 0;
  top: 0;
  pointer-events: none;
}
.ft-edges path {
  fill: none;
  stroke: #d9c6ae;
  stroke-width: 2;
}

.ft-node {
  position: absolute;
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 6px;
  padding: 10px 12px;
  border-radius: 12px;
  cursor: pointer;
  transition: box-shadow 0.18s, translate 0.18s;
}
.ft-node:hover {
  translate: 0 -2px;
  box-shadow: 0 8px 20px rgba(120, 85, 40, 0.18);
  z-index: 2;
}

.node-title {
  font-size: 13px;
  font-weight: 600;
  line-height: 1.35;
  color: #4a3f35;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.node-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 11px;
  color: #9b8871;
}
.chev {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  padding: 0;
  border: none;
  border-radius: 50%;
  background: transparent;
  font-size: 12px;
  color: var(--hue);
  font-weight: 700;
  cursor: pointer;
}
.chev:hover {
  background: rgba(255, 255, 255, 0.75);
}
.chapter-action {
  font-size: 11px;
  color: var(--hue);
  font-weight: 700;
  white-space: nowrap;
}

/* 根节点：教材 */
.ft-node.root {
  flex-direction: row;
  align-items: center;
  gap: 10px;
  background: linear-gradient(135deg, #ffb35c, #f0821e 60%, #e2622b);
  border: 2px solid #e2622b;
  box-shadow: 0 6px 18px rgba(240, 130, 30, 0.35);
}
.root-icon {
  font-size: 30px;
}
.root-text {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}
.root-title {
  font-size: 15px;
  font-weight: 800;
  color: #fff;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.root-sub {
  font-size: 11px;
  color: #ffe9d2;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

/* 章节点：顶部色条 */
.ft-node.chapter {
  background: #fff;
  border: 2px solid var(--hue-border);
  border-top: 5px solid var(--hue);
}
.ft-node.chapter .node-title {
  -webkit-line-clamp: 2;
}
.ft-node.chapter.off {
  background: var(--hue-soft);
}

/* 节节点 */
.ft-node.section {
  background: var(--hue-soft);
  border: 2px solid var(--hue-border);
}
.ft-node.section.off {
  border-style: dashed;
}

/* 知识点叶子 */
.ft-node.point {
  background: #fff;
  border: 2px solid var(--hue-border);
  box-shadow: 0 2px 8px rgba(120, 85, 40, 0.08);
}
.point-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.imp {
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
.detail-hint {
  font-size: 10px;
  color: #c2ae95;
  opacity: 0;
  transition: opacity 0.15s;
}
.ft-node.point:hover .detail-hint {
  opacity: 1;
}

/* 当前选中节点 */
.ft-node.selected {
  outline: 3px solid var(--hue);
  outline-offset: 3px;
  box-shadow: 0 0 0 6px var(--hue-soft), 0 8px 20px rgba(120, 85, 40, 0.16);
  z-index: 3;
}

/* 搜索命中高亮 */
.ft-node.match {
  border-color: #ffb02e;
  box-shadow: 0 0 0 4px rgba(255, 176, 46, 0.35), 0 6px 16px rgba(255, 176, 46, 0.3);
  animation: match-pulse 1.2s ease-in-out infinite;
}
@keyframes match-pulse {
  50% {
    box-shadow: 0 0 0 7px rgba(255, 176, 46, 0.18), 0 6px 16px rgba(255, 176, 46, 0.3);
  }
}

.ft-zoom {
  position: absolute;
  right: 14px;
  bottom: 14px;
  display: flex;
  align-items: center;
  gap: 4px;
  background: #fff;
  border: 2px solid #ffe3c2;
  border-radius: 999px;
  padding: 4px 8px;
  box-shadow: 0 4px 14px rgba(120, 85, 40, 0.12);
  cursor: default;
}
.ft-zoom button {
  border: none;
  background: transparent;
  font-size: 15px;
  color: #8d7b68;
  width: 28px;
  height: 28px;
  border-radius: 50%;
  cursor: pointer;
  transition: background 0.15s, color 0.15s;
}
.ft-zoom button:hover {
  background: #fff3e4;
  color: #f0821e;
}
.zoom-val {
  font-size: 11px;
  color: #a08c72;
  min-width: 38px;
  text-align: center;
}
</style>