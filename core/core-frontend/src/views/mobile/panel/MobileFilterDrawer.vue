<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { cloneDeep } from 'lodash-es'
import VQuery from '@/custom-component/v-query/Component.vue'
import { publishedConditions } from '@/utils/mobileFilterMemory'
import { useCache } from '@/hooks/web/useCache'
import { useI18n } from '@/hooks/web/useI18n'

type Filter = { id: string; propValue?: object[]; cascade?: object[] }
const props = defineProps<{
  reportId: string
  filters: Filter[]
  availableFilters: Filter[]
  views: Record<string, object>
}>()
const emit = defineEmits(['applied'])
const { t } = useI18n()
const { wsCache } = useCache()
const opened = ref(false)
const trigger = ref<HTMLButtonElement>()
const closeButton = ref<HTMLButtonElement>()
type Query = InstanceType<typeof VQuery>
const queries = new Map<string, Query>()
const register = (id: string, instance: unknown) => {
  if (instance) queries.set(id, instance as Query)
  else queries.delete(id)
}

// Tab 首次激活才挂载查询组件。切换时保留已经初始化的控件，避免重新套用默认值。
type Entry = { source: Filter; draft: Filter; editing: boolean }
const drafts = ref<Entry[]>([])
watch(
  [() => props.filters, () => props.availableFilters],
  ([filters, available], [previous]) => {
    if (
      previous &&
      (previous.length !== filters.length || filters.some((f, i) => f !== previous[i]))
    ) {
      opened.value = false
    }
    const entries = new Map(drafts.value.map(entry => [entry.source, entry]))
    drafts.value = available.flatMap(source => {
      const existing = entries.get(source)
      if (existing) return [existing]
      return filters.includes(source) ? [{ source, draft: { ...source }, editing: false }] : []
    })
  },
  { immediate: true }
)
const commit = (entry: Entry) => {
  entry.source.propValue = cloneDeep(entry.draft.propValue)
  entry.source.cascade = cloneDeep(entry.draft.cascade)
}
const active = computed(() => drafts.value.filter(entry => props.filters.includes(entry.source)))
const open = (event: MouseEvent) => {
  if (moved && event.detail) return
  for (const entry of active.value) {
    if (entry.editing) continue
    commit(entry)
    entry.editing = true
  }
  opened.value = true
  nextTick(() => closeButton.value?.focus({ preventScroll: true }))
}
const close = () => {
  opened.value = false
  nextTick(() => trigger.value?.focus({ preventScroll: true }))
}
const apply = () => {
  const targets = new Set<string>()
  for (const { source } of active.value) {
    const ids = queries.get(source.id)?.queryTargets()
    if (!ids) return
    ids.forEach(id => targets.add(id))
  }
  active.value.forEach(commit)
  queries.get(props.filters[0]?.id)?.submitQuery([...targets])
  emit('applied')
  close()
}
const reset = () =>
  active.value.forEach(({ source }) =>
    queries.get(source.id)?.resetPublished(publishedConditions(source))
  )

// 只记录相对位置，不保存筛选内容。不同用户、组织及报表各自独立。
const positionKey = [
  'user.mobileFilterY',
  wsCache.get('user.uid'),
  wsCache.get('user.oid'),
  props.reportId
].join('.')
const saved = wsCache.get(positionKey)
const ratio = ref(typeof saved === 'number' && saved >= 0 && saved <= 1 ? saved : 0.54)
const top = computed(() => ratio.value * 100 + '%')
let drag: { id: number; start: number; y: number; height: number } | undefined
let moved = false
const startDrag = (event: PointerEvent) => {
  if (!event.isPrimary || event.button !== 0) return
  const button = trigger.value
  if (!button) return
  moved = false
  button.setPointerCapture(event.pointerId)
  const rect = button.getBoundingClientRect()
  drag = {
    id: event.pointerId,
    start: event.clientY,
    y: rect.top + rect.height / 2,
    height: window.innerHeight
  }
}
const move = (event: PointerEvent) => {
  if (!drag || drag.id !== event.pointerId) return
  const dy = event.clientY - drag.start
  if (!moved && Math.abs(dy) < 6) return
  moved = true
  ratio.value = Math.max(0, Math.min(1, (drag.y + dy) / drag.height))
}
const stopDrag = (event: PointerEvent) => {
  if (drag?.id !== event.pointerId) return
  drag = undefined
  if (!moved || event.type === 'pointercancel') return
  try {
    wsCache.set(positionKey, ratio.value)
  } catch {
    // 存储不可用时，当前页面仍保留拖动位置。
  }
}
</script>

<template>
  <Teleport to="body">
    <button
      v-show="filters.length && !opened"
      ref="trigger"
      class="mobile-filter-edge"
      type="button"
      :style="{ '--filter-y': top }"
      :aria-expanded="opened"
      aria-haspopup="dialog"
      @pointerdown="startDrag"
      @pointermove="move"
      @lostpointercapture="stopDrag"
      @pointerup="stopDrag"
      @pointercancel="stopDrag"
      @click="open"
    >
      <svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true">
        <path
          d="M3 4h18l-7 8v6l-4 2v-8L3 4Z"
          stroke="currentColor"
          stroke-width="1.8"
          stroke-linejoin="round"
        />
      </svg>
      <span>{{ t('common.filter') }}</span>
    </button>
    <div
      class="mobile-filter-mask"
      :class="{ opened }"
      :inert="!opened || undefined"
      @click.self="close"
      @keydown.esc="close"
    >
      <section role="dialog" aria-modal="true" :aria-label="t('common.filter_condition')">
        <header>
          {{ t('common.filter_condition') }}
          <button ref="closeButton" type="button" :aria-label="t('commons.close')" @click="close">
            ×
          </button>
        </header>
        <div class="filter-content">
          <div
            v-for="entry in drafts"
            :key="entry.source.id"
            v-show="filters.includes(entry.source)"
          >
            <VQuery
              :ref="instance => register(entry.source.id, instance)"
              drawer
              :defer-query="entry.editing"
              :element="entry.draft"
              :view="views[entry.source.id]"
              show-position="preview"
            />
          </div>
          <footer>
            <el-button @click="reset">{{ t('commons.adv_search.reset') }}</el-button>
            <el-button type="primary" @click="apply">{{
              t('visualization.mobile_apply_filters')
            }}</el-button>
          </footer>
        </div>
      </section>
    </div>
  </Teleport>
</template>

<style scoped lang="less">
.mobile-filter-edge {
  position: fixed;
  right: 0;
  top: clamp(
    calc(54px + env(safe-area-inset-top)),
    var(--filter-y),
    calc(100% - 54px - env(safe-area-inset-bottom))
  );
  transform: translateY(-50%);
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  padding: 10px calc(5px + env(safe-area-inset-right)) 10px 5px;
  border: 0;
  border-radius: 10px 0 0 10px;
  color: #fff;
  background: #276aff;
  font-size: 13px;
  line-height: 16px;
  box-shadow: 0 3px 12px #175ed141;
  z-index: 1000;
  touch-action: none;
  user-select: none;
  cursor: pointer;
  &::before {
    content: '';
    position: absolute;
    inset: -4px 0 -4px -18px;
  }
  span {
    writing-mode: vertical-rl;
    letter-spacing: 2px;
  }
}
.mobile-filter-mask {
  position: fixed;
  inset: 0;
  z-index: 1800;
  background: #08193366;
  opacity: 0;
  visibility: hidden;
  transition: opacity 0.2s, visibility 0.2s;
  color: #1f2329;
  &.opened {
    visibility: visible;
    opacity: 1;
    section {
      transform: none;
    }
  }
  section {
    position: absolute;
    inset: 0 0 0 auto;
    box-sizing: border-box;
    width: min(76vw, 340px);
    display: flex;
    flex-direction: column;
    background: #fff;
    border-radius: 16px 0 0 16px;
    padding: env(safe-area-inset-top) env(safe-area-inset-right) env(safe-area-inset-bottom) 0;
    transform: translateX(100%);
    transition: transform 0.2s ease-out;
  }
  header,
  footer {
    display: flex;
    align-items: center;
  }
  header {
    flex: none;
    padding: 10px 12px;
    justify-content: space-between;
    border-bottom: 1px solid #edf0f5;
    font-weight: 600;
    font-size: 17px;
    button {
      background: transparent;
      color: inherit;
      border: 0;
      width: 36px;
      height: 36px;
      font-size: 24px;
    }
  }
  footer {
    button {
      flex: 1;
      height: 42px;
      &:last-child {
        flex: 1.5;
      }
    }
  }
}
.filter-content {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: 12px;
  :deep(.v-query-container) {
    height: auto;
    margin-bottom: 16px;
    .query-fields-container {
      row-gap: 12px;
    }
    .query-item,
    .query-field,
    .query-select > * {
      width: 100% !important;
      max-width: 100% !important;
    }
  }
}
</style>
