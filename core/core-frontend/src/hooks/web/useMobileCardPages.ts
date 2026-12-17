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
function cityTotal(table: MobileTableModel, total?: number) {
  const rows = table.rows
  const key = table.cityKey
  if (!key) return
  // 跨页只接受同一查询返回的全量统计，后续明细的追加不会重置详情展开状态。
  const remote = total == null ? undefined : table.citySummary
  if (
    total != null &&
    (!remote ||
      remote.cityKey !== key ||
      remote.total !== total ||
      !Number.isSafeInteger(remote.count) ||
      remote.count > total ||
      !remote.row)
  )
    return
  const count =
    remote?.count ?? new Set(rows.map(row => String(row[key] ?? '').trim()).filter(Boolean)).size
  if (count <= Math.max(1, table.grouping?.threshold || 1)) return
  const row: Rows[number] = Object.create(null)
  for (const field of table.measures) {
    const method = field.summary || 'sum'
    if (method === 'hidden') continue
    if (
      ['ratio', 'custom', 'recompute', 'closing'].includes(method) ||
      Object.prototype.hasOwnProperty.call(table.customTotals || {}, field.key)
    ) {
      // 服务端已按筛选范围计算，不能跨页再次相加。
      const totalValue = table.customTotals?.[field.key]
      if (totalValue != null) row[field.key] = totalValue
      continue
    }
    if (method === 'sum' ? !field.additive : !['min', 'max', 'avg', 'avgZero'].includes(method))
      continue
    if (remote) {
      const value = remote.row[field.key]
      if (typeof value === 'string' && value.trim() && Number.isFinite(Number(value)))
        row[field.key] = value
      continue
    }
    let result: Decimal | undefined
    let valid = 0
    for (const item of rows) {
      const value = item[field.key]
      if (value == null || value === '') {
        if (method === 'avgZero' && !result) result = new Decimal(0)
        continue
      }
      if (
        (typeof value !== 'string' && typeof value !== 'number') ||
        !/^[+-]?(?:\d+\.?\d*|\.\d+)(?:e[+-]?\d+)?$/i.test(String(value).trim()) ||
        !Number.isFinite(Number(value))
      ) {
        result = undefined
        break
      }
      valid++
      const number = new Decimal(String(value).trim())
      if (!result) result = number
      else if (method === 'max') result = Decimal.max(result, number)
      else if (method === 'min') result = Decimal.min(result, number)
      else result = result.plus(number)
    }
    if (method === 'avg' && valid) result = result?.div(valid)
    if (method === 'avgZero') result = result?.div(rows.length)
    row[field.key] = result?.toString()
  }
  return { count, row }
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
  const summary = computed(() => {
    const model = table.value
    if (!model?.cityKey || (!source.value && hasRemotePages())) return
    return cityTotal(model, source.value?.total)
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
    if (rows.value.length < table.value.rows.length + extra.value.length) {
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
      limit.value += Math.min(batch.length, 30)
    } catch {
      if (current()) failed.value = true
    } finally {
      if (current()) loading.value = false
    }
  }

  // 首批不足一屏时也能继续。每次追加后重新观察，直到尾部离开视口。
  watch(
    [tail, page, limit, more, failed],
    ([el], _, cleanup) => {
      if (!el || !more.value || failed.value || typeof IntersectionObserver === 'undefined') return
      const observer = new IntersectionObserver(entries => {
        if (
          tail.value === el &&
          !el.closest('.switch-hidden') &&
          entries.some(entry => entry.isIntersecting) &&
          !failed.value
        )
          void load()
      })
      observer.observe(el)
      cleanup(() => observer.disconnect())
    },
    { flush: 'post' }
  )
  const scroll = (event: Event) => {
    const el = event.currentTarget as HTMLElement
    if (summary.value && !tail.value) return
    if (!failed.value && el.scrollHeight - el.scrollTop - el.clientHeight < 100) void load()
  }
  return { rows, summary, tail, more, loading, failed, load, scroll, reset }
}
