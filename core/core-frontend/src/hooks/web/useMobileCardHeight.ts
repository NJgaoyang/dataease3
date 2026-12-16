import { computed, inject, provide, ref, shallowReactive, watch, type InjectionKey } from 'vue'
import { mobileMetricSource, type MobileGridItem } from '@/utils/mobileReportLayout'

interface MobileCanvas {
  heights: Map<string, number>
  available: () => number
  designHeight: (id: string) => number
}

const heightsKey: InjectionKey<MobileCanvas> = Symbol('mobileCardHeights')

type Layout = { charts: MobileGridItem[]; offsets: Map<number, number> }
type RowStyle = { height?: number; shift: number }

// 每个页签独立排版，只把内容底边加上标题和标签栏高度交给父画布。
export function useMobileCardRows(
  layout: () => Layout | null,
  cellHeight: () => number,
  canvas: () => HTMLElement | undefined,
  canvasId: () => string,
  relativeRows: () => number
) {
  const parent = inject(heightsKey, null)
  const heights = shallowReactive(new Map<string, number>())
  const viewport = ref(0)
  const chrome = ref(0)
  const owner = ref('')
  const available = () => (parent ? parent.available() - chrome.value : viewport.value)
  // 父 Tab 伸缩后，内部非表格组件仍使用设计时的网格，避免容器与内容互相拉伸。
  const unit = computed(() => {
    const rows = relativeRows()
    const design = parent?.designHeight(owner.value)
    return rows && design && design > chrome.value ? (design - chrome.value) / rows : cellHeight()
  })
  provide(heightsKey, {
    heights,
    available,
    designHeight: id =>
      (layout()?.charts.find(item => String(item.id) === id)?.sizeY || 0) * unit.value
  })
  watch(
    () => layout() && canvas(),
    (el, _, cleanup) => {
      if (!el) return
      const outer = el.closest<HTMLElement>('[data-mobile-card-row]')
      owner.value = outer?.dataset.mobileCardRow || ''
      const measure = () => {
        if (!el.clientHeight) return
        viewport.value = el.clientHeight
        chrome.value = outer ? Math.max(0, outer.offsetHeight - el.clientHeight) : 0
      }
      const observer = new ResizeObserver(measure)
      observer.observe(el)
      if (outer) observer.observe(outer)
      measure()
      cleanup(() => observer.disconnect())
    },
    { flush: 'post', immediate: true }
  )

  const result = computed(() => {
    const styles = new Map<string, RowStyle>()
    const current = layout()
    const limit = available()
    if (!current || !heights.size || !unit.value || limit <= 0) return { styles, bottom: 0 }
    const items = current.charts.filter(item => !item.isPlayer)
    const rows = new Map<number, number>()
    const sizes = new Map<string, number>()
    for (const item of items) {
      const source = mobileMetricSource(item)
      const measured = source && heights.get(source)
      if (!measured) continue
      const end = item.y + item.sizeY
      const band = items.filter(other => other.y < end && other.y + other.sizeY > item.y)
      // 跨行交叠的自由布局保持原位。同排组件按最高的一项给下方留空间。
      if (band.some(other => other.y !== item.y || other.sizeY !== item.sizeY)) continue
      const size = item.component === 'DeTabs' ? measured : Math.min(limit, measured)
      sizes.set(item.id, size)
      const original = item.sizeY * unit.value
      rows.set(end, Math.max(...band.map(other => sizes.get(other.id) ?? original)) - original)
    }
    if (!sizes.size) return { styles, bottom: 0 }
    let bottom = 0
    for (const item of items) {
      const start = item.y - 1 - (current.offsets.get(item.y) || 0)
      let shift = start * (unit.value - cellHeight())
      for (const [end, delta] of rows) {
        if (item.y >= end) shift += delta
      }
      const height = sizes.get(item.id) ?? item.sizeY * unit.value
      bottom = Math.max(bottom, start * cellHeight() + shift + height)
      if (shift || sizes.has(item.id) || unit.value !== cellHeight())
        styles.set(item.id, { height, shift })
    }
    return { styles, bottom: Math.ceil(bottom) }
  })
  if (parent) {
    watch(
      [canvasId, () => result.value.bottom, chrome],
      ([id, bottom, extra], _, cleanup) => {
        if (!bottom) return
        parent.heights.set(id, bottom + extra)
        cleanup(() => parent.heights.delete(id))
      },
      { flush: 'post' }
    )
  }
  return computed(() => result.value.styles)
}

// 卡片读取自然高度，普通表格读取 S2 排版后的高度。两者都要计入标题、分页和内边距。
export function useMobileCardHeight(id: () => string) {
  const body = ref<HTMLElement>()
  const table = ref<HTMLElement>()
  const sheetHeight = ref(0)
  const scope = inject(heightsKey, null)
  if (scope) {
    watch(
      [() => body.value || table.value, id, sheetHeight],
      ([el, key, contentHeight], _, cleanup) => {
        const row = el?.closest<HTMLElement>('[data-mobile-card-row]')
        const scroller = el?.parentElement
        if (!el || !row || !scroller || (!body.value && !contentHeight)) return
        let frame = 0
        const measure = () => {
          frame = 0
          const content = body.value ? el.offsetHeight : contentHeight
          if (!content || !row.offsetHeight) return
          const extra = row.offsetHeight - scroller.clientHeight
          scope.heights.set(String(key), content + extra)
        }
        const observer = new ResizeObserver(() => {
          if (!frame) frame = requestAnimationFrame(measure)
        })
        for (const node of [el, scroller, row]) observer.observe(node)
        cleanup(() => {
          observer.disconnect()
          cancelAnimationFrame(frame)
          scope.heights.delete(String(key))
        })
      },
      { flush: 'post' }
    )
  }
  return { body, table, sheetHeight }
}
