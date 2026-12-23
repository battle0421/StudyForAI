<script setup>
import { computed, nextTick, ref, watch } from 'vue'

const props = defineProps({
  tree: { type: Object, default: null },
  chapter: { type: Object, default: null },
  sectionIndex: { type: Number, default: 0 },
  pointKey: { type: [String, Number], default: null }
})

const emit = defineEmits(['select-section', 'select-point', 'ask', 'close'])

const pointItems = ref([])
const sections = computed(() => props.chapter?.sections || [])
const activeSection = computed(() => sections.value[props.sectionIndex] || null)
const pointCount = computed(() =>
  sections.value.reduce((total, section) => total + (section.points || []).length, 0)
)

const impInfo = (value) =>
  value === 3 ? { label: '重点必考', className: 'imp3' }
    : value === 2 ? { label: '需要掌握', className: 'imp2' }
      : { label: '一般了解', className: 'imp1' }

function isPointActive(index) {
  return props.pointKey !== null && String(props.pointKey) === String(index)
}

watch(
  () => [props.sectionIndex, props.pointKey],
  () => {
    nextTick(() => {
      if (props.pointKey === null) return
      const index = Number(props.pointKey)
      if (Number.isInteger(index) && pointItems.value[index]) {
        pointItems.value[index].scrollIntoView({ block: 'nearest', behavior: 'smooth' })
      }
    })
  }
)
</script>

<template>
  <aside class="knowledge-detail" :style="{ '--chapter-hue': chapter?.hue || '#f0821e' }">
    <header class="kd-header">
      <div class="kd-heading">
        <span class="kd-kicker">学习详情</span>
        <h2>{{ chapter?.title || '选择知识节点' }}</h2>
        <p v-if="chapter">{{ chapter.sections?.length || 0 }} 小节 · {{ pointCount }} 知识点</p>
        <p v-else>点击左侧单元、小节或知识点，在这里查看对应内容。</p>
      </div>
      <el-button text circle title="关闭详情" @click="emit('close')">✕</el-button>
    </header>

    <div v-if="chapter" class="kd-content">
      <nav class="kd-section-tabs" aria-label="小节导航">
        <button
          v-for="(section, index) in sections"
          :key="index"
          class="kd-section-tab"
          :class="{ active: sectionIndex === index }"
          @click="emit('select-section', index)"
        >
          <span class="kd-section-number">{{ index + 1 }}</span>
          <span class="kd-section-title">{{ section.title }}</span>
          <span class="kd-section-count">{{ section.points?.length || 0 }}</span>
        </button>
      </nav>

      <section v-if="activeSection" class="kd-section-content">
        <div class="kd-section-heading">
          <div>
            <span class="kd-section-label">当前小节</span>
            <h3>{{ activeSection.title }}</h3>
          </div>
          <span>{{ activeSection.points?.length || 0 }} 个知识点</span>
        </div>

        <div class="kd-point-list">
          <article
            v-for="(point, index) in activeSection.points || []"
            :key="index"
            :ref="(el) => { if (el) pointItems[index] = el }"
            class="kd-point-item"
            :class="{ active: isPointActive(index) }"
          >
            <button class="kd-point-summary" @click="emit('select-point', index)">
              <span class="kd-point-index">{{ index + 1 }}</span>
              <span class="kd-point-name">{{ point.name }}</span>
              <span class="kd-point-tag" :class="impInfo(point.importance).className">
                {{ impInfo(point.importance).label }}
              </span>
            </button>

            <div v-if="isPointActive(index)" class="kd-point-detail">
              <section class="kd-detail-block">
                <h4>详细讲解</h4>
                <p>{{ point.detail }}</p>
              </section>

              <section v-if="point.keyPoints?.length" class="kd-detail-block">
                <h4>必会要点</h4>
                <ul>
                  <li v-for="(item, keyIndex) in point.keyPoints" :key="keyIndex">{{ item }}</li>
                </ul>
              </section>

              <section v-if="point.example" class="kd-detail-block example">
                <h4>典型例题</h4>
                <p>{{ point.example }}</p>
              </section>

              <section v-if="point.mistake" class="kd-detail-block mistake">
                <h4>易错提醒</h4>
                <p>{{ point.mistake }}</p>
              </section>

              <el-button type="primary" round class="kd-ask-btn" @click="emit('ask', point)">
                没看懂？去问小智老师
              </el-button>
            </div>
          </article>
        </div>
      </section>

      <p v-else class="kd-empty-section">该小节暂无知识点</p>
    </div>

    <div v-else class="kd-empty">
      <div class="kd-empty-icon">▤</div>
      <h3>从左侧知识树开始</h3>
      <p>选择单元后，这里会显示小节导航和知识点详情。</p>
      <div v-if="tree" class="kd-book-info">
        <strong>{{ tree.subject }} · {{ tree.grade }}{{ tree.semester }}</strong>
        <span>{{ tree.edition }}{{ tree.year ? ` · ${tree.year}` : '' }}</span>
        <span v-if="tree.overview">{{ tree.overview }}</span>
      </div>
    </div>
  </aside>
</template>

<style scoped>
.knowledge-detail {
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
  background: #fffdf8;
  border: 2px solid #ffe3c2;
  border-radius: 16px;
  overflow: hidden;
}

.kd-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 16px 18px 14px;
  background: #fffaf2;
  border-bottom: 1px dashed #ffe3c2;
}

.kd-heading {
  min-width: 0;
}

.kd-kicker {
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 1px;
  color: var(--chapter-hue);
}

.kd-heading h2 {
  margin: 5px 0 4px;
  font-size: 20px;
  line-height: 1.4;
  color: #4a3f35;
}

.kd-heading p {
  margin: 0;
  font-size: 12px;
  line-height: 1.6;
  color: #a08c72;
}

.kd-content {
  min-height: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.kd-section-tabs {
  flex: 0 0 auto;
  display: flex;
  gap: 6px;
  overflow-x: auto;
  padding: 10px 12px;
  border-bottom: 1px dashed #ffe3c2;
  background: #fff;
  scrollbar-width: thin;
}

.kd-section-tab {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  gap: 6px;
  max-width: 220px;
  padding: 7px 10px;
  border: 1px solid #ffe3c2;
  border-radius: 999px;
  background: #fffaf2;
  color: #6b5b4b;
  cursor: pointer;
}

.kd-section-tab:hover,
.kd-section-tab.active {
  border-color: var(--chapter-hue);
  background: #fff;
  color: var(--chapter-hue);
}

.kd-section-number {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: var(--chapter-hue);
  color: #fff;
  font-size: 10px;
  font-weight: 700;
}

.kd-section-title {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12px;
}

.kd-section-count {
  font-size: 11px;
  color: #a08c72;
}

.kd-section-content {
  min-height: 0;
  flex: 1;
  overflow: auto;
  padding: 14px;
}

.kd-section-heading {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}

.kd-section-label {
  font-size: 11px;
  color: #a08c72;
}

.kd-section-heading h3 {
  margin: 3px 0 0;
  font-size: 16px;
  color: #4a3f35;
}

.kd-section-heading > span {
  flex: 0 0 auto;
  font-size: 12px;
  color: #a08c72;
}

.kd-point-list {
  display: grid;
  gap: 9px;
}

.kd-point-item {
  border: 1px solid #ffe3c2;
  border-radius: 12px;
  background: #fff;
  overflow: hidden;
  transition: border-color 0.15s, box-shadow 0.15s;
}

.kd-point-item:hover,
.kd-point-item.active {
  border-color: var(--chapter-hue);
  box-shadow: 0 4px 14px rgba(120, 85, 40, 0.09);
}

.kd-point-summary {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 11px 12px;
  border: none;
  background: transparent;
  text-align: left;
  cursor: pointer;
}

.kd-point-index {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: 0 0 22px;
  width: 22px;
  height: 22px;
  border-radius: 50%;
  background: #fff3e4;
  color: var(--chapter-hue);
  font-size: 11px;
  font-weight: 700;
}

.kd-point-name {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  line-height: 1.45;
  color: #4a3f35;
}

.kd-point-tag {
  flex: 0 0 auto;
  padding: 2px 7px;
  border-radius: 999px;
  font-size: 10px;
  font-weight: 700;
}

.kd-point-tag.imp3 { background: #ffe9e0; color: #d9480f; }
.kd-point-tag.imp2 { background: #e3efff; color: #2f7de1; }
.kd-point-tag.imp1 { background: #e6f7ef; color: #1fa06a; }

.kd-point-detail {
  display: grid;
  gap: 10px;
  padding: 0 12px 12px 43px;
}

.kd-detail-block {
  padding: 11px 13px;
  border: 1px solid #ffe9cf;
  border-radius: 10px;
  background: #fffaf2;
}

.kd-detail-block h4 {
  margin: 0 0 6px;
  font-size: 13px;
  color: #8d7b68;
}

.kd-detail-block p {
  margin: 0;
  font-size: 13px;
  line-height: 1.8;
  white-space: pre-wrap;
  color: #4a3f35;
}

.kd-detail-block ul {
  margin: 0;
  padding-left: 18px;
  font-size: 13px;
  line-height: 1.8;
  color: #4a3f35;
}

.kd-detail-block.example {
  background: #eef6ff;
  border-color: #cfe4ff;
}

.kd-detail-block.mistake {
  background: #fff0f0;
  border-color: #ffd6d6;
}

.kd-ask-btn {
  justify-self: start;
  margin-top: 2px;
  font-weight: 700;
}

.kd-empty-section,
.kd-empty {
  margin: 0;
  padding: 24px 18px;
  font-size: 13px;
  color: #a08c72;
}

.kd-empty {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  text-align: center;
}

.kd-empty-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 54px;
  height: 54px;
  margin-bottom: 12px;
  border-radius: 16px;
  background: #fff3e4;
  color: #f0821e;
  font-size: 26px;
}

.kd-empty h3 {
  margin: 0 0 6px;
  font-size: 16px;
  color: #4a3f35;
}

.kd-empty p {
  max-width: 280px;
  margin: 0;
  line-height: 1.7;
}

.kd-book-info {
  display: grid;
  gap: 4px;
  margin-top: 18px;
  padding: 12px 14px;
  border: 1px dashed #ffe3c2;
  border-radius: 12px;
  background: #fff;
  font-size: 12px;
  color: #a08c72;
}

.kd-book-info strong {
  color: #6b5b4b;
}

@media (max-width: 768px) {
  .kd-header { padding: 13px 14px 11px; }
  .kd-heading h2 { font-size: 17px; }
  .kd-section-content { padding: 10px; }
  .kd-point-detail { padding-left: 12px; }
}
</style>
