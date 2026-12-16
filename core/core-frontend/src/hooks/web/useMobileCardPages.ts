import { computed, ref, shallowRef, watch, type ShallowRef } from 'vue'
import Decimal from 'decimal.js'
import type { MobileTableModel } from '@/utils/mobileTablePresentation'

type Rows = MobileTableModel['rows']
type PageSource = {
  pageSize: number
  total: number
  current: () => boolean
  fetch: (page: number) => Promise<Rows>
}

// 仅使用已授权的原始数值。非加性指标、脱敏值和全空列不能推算成数值。
function cityTotal(table: MobileTableModel, rows: Rows) {
  const key = table.cityKey
  if (!key || rows.length < 2) return
  const cities = new Set(rows.map(row => String(row[key] ?? '').trim()).filter(Boolean))
  if (cities.size < 2) return
  const row: Rows[number] = Object.create(null)
  for (const field of table.measures) {
    const method = field.summary || 'sum'
    if (method === 'custom') {
      // 服务端已按筛选范围计算，不能跨页再次相加。
      row[field.key] = table.customTotals?.[field.key]
      continue
    }
    if (method === 'sum' ? !field.additive : !['min', 'max', 'avg'].includes(method)) continue
    let result: Decimal | undefined
    for (const item of rows) {
      const value = item[field.key]
      if (value == null || value === '') continue
      if (
        (typeof value !== 'string' && typeof value !== 'number') ||
        !/^[+-]?(?:\d+\.?\d*|\.\d+)(?:e[+-]?\d+)?$/i.test(String(value).trim()) ||
        !Number.isFinite(Number(value))
      ) {
        result = undefined
        break
      }
      const number = new Decimal(String(value).trim())
      if (!result) result = number
      else if (method === 'max') result = Decimal.max(result, number)
      else if (method === 'min') result = Decimal.min(result, number)
      else result = result.plus(number)
    }
    // 与原表汇总行一致，平均值以空值策略处理后的总行数为分母。
    row[field.key] = (method === 'avg' ? result?.div(rows.length) : result)?.toString()
  }
  return { count: cities.size, row }
}

// 每个图表独立保留已展示的行，不修改原始查询结果或 PC 表格的页码。
export function useMobileCardPages(
  table: ShallowRef<MobileTableModel | null>,
  hasRemotePages: () => boolean = () => false
) {
  const tail = ref<HTMLElement>()
  const source = shallowRef<PageSource>()
  const extra = shallowRef<Rows>([])
  const page = ref(1)
  const limit = ref(30)
  const loading = ref(false)
  const failed = ref(false)
  const rows = computed(() => {
    const first = table.value?.rows || []
    return first
      .slice(0, limit.value)
      .concat(extra.value.slice(0, Math.max(0, limit.value - first.length)))
  })
  const remoteMore = computed(() => {
    const remote = source.value
    return !!remote && page.value * remote.pageSize < remote.total
  })
  const cityPending = computed(
    () => !!table.value?.cityKey && (remoteMore.value || (!source.value && hasRemotePages()))
  )
  const summary = computed(() => {
    const model = table.value
    if (!model?.cityKey || cityPending.value) return
    return cityTotal(model, model.rows.concat(extra.value))
  })
  const more = computed(
    () =>
      remoteMore.value || rows.value.length < (table.value?.rows.length || 0) + extra.value.length
  )

  const reset = (next?: PageSource) => {
    source.value = next
    page.value = 1
    limit.value = 30
    extra.value = []
    loading.value = false
    failed.value = false
  }

  // 筛选、刷新、卸载都会清空首批数据，旧请求即使晚到也不能追加到新列表。
  watch(
    table,
    model => {
      if (!model) reset()
    },
    { flush: 'sync' }
  )

  const load = async () => {
    if (loading.value || !more.value || !table.value || table.value.mode === 'table') return
    if (!cityPending.value && rows.value.length < table.value.rows.length + extra.value.length) {
      limit.value += 30
      return
    }
    const remote = source.value
    if (!remote?.current()) return
    const current = () => source.value === remote && remote.current()
    loading.value = true
    failed.value = false
    try {
      const batch = await remote.fetch(page.value + 1)
      if (!current()) return
      extra.value = extra.value.concat(batch)
      page.value++
      if (!table.value?.cityKey) limit.value += 30
    } catch {
      if (current()) failed.value = true
    } finally {
      if (current()) loading.value = false
    }
  }

  // 跨页总计必须使用完整结果。逐页加载并复用为详情，详情的 DOM 仍按需分批渲染。
  watch([cityPending, source, page, failed], () => {
    if (cityPending.value && remoteMore.value && !failed.value) void load()
  })

  // 首批不足一屏时也能继续。每次追加后重新观察，直到尾部离开视口。
  watch(
    [tail, page, limit, more, failed],
    ([el], _, cleanup) => {
      if (!el || !more.value || failed.value || typeof IntersectionObserver === 'undefined') return
      const observer = new IntersectionObserver(entries => {
        if (entries.some(entry => entry.isIntersecting) && !failed.value) void load()
      })
      observer.observe(el)
      cleanup(() => observer.disconnect())
    },
    { flush: 'post' }
  )
  const scroll = (event: Event) => {
    const el = event.currentTarget as HTMLElement
    if (!failed.value && el.scrollHeight - el.scrollTop - el.clientHeight < 100) void load()
  }
  return { rows, summary, cityPending, tail, more, loading, failed, load, scroll, reset }
}
