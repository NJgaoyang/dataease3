type OptionOrder = 'default' | 'asc' | 'desc' | 'customSort'
type SortConfig = {
  sort?: string
  optionOrder?: string
  sortId?: string
  displayId?: string
  optionValueSource?: number
  displayType?: string
  sortList?: unknown[]
  field?: { id?: string }
}

const collator = new Intl.Collator('zh-CN', { numeric: true, sensitivity: 'base' })
const decimal = /^[-+]?(?:\d+(?:\.\d*)?|\.\d+)$/

// Retain legacy automatic/manual source order and legacy tree ascending order.
export const getOptionOrder = (config: SortConfig): OptionOrder => {
  const value =
    config.displayType === '9' || config.optionValueSource !== 1
      ? config.optionOrder ?? (config.displayType === '9' ? 'asc' : 'default')
      : config.sort ?? 'default'
  return ['asc', 'desc', 'customSort'].includes(value) ? (value as OptionOrder) : 'default'
}

export const sortOptions = <T>(
  items: readonly T[],
  config: SortConfig,
  label: (item: T) => unknown,
  isEmpty: (item: T) => boolean = () => false
): T[] => {
  const order = getOptionOrder(config)
  if (order === 'default') return [...items]
  // An explicit alternate dataset sort field is handled by the authorized
  // server query. Do not override that ordering with labels.
  if (
    config.displayType !== '9' &&
    config.optionValueSource === 1 &&
    config.sortId &&
    config.sortId !== (config.displayId || config.field?.id) &&
    order !== 'customSort'
  )
    return [...items]
  const ranks = new Map((config.sortList || []).map((value, index) => [String(value), index]))
  const numeric = items.every(item => isEmpty(item) || decimal.test(String(label(item) ?? '')))
  return [...items].sort((a, b) => {
    if (isEmpty(a) || isEmpty(b)) return Number(isEmpty(b)) - Number(isEmpty(a))
    const x = String(label(a) ?? ''),
      y = String(label(b) ?? '')
    if (order === 'customSort') return (ranks.get(x) ?? Infinity) - (ranks.get(y) ?? Infinity) || 0
    // Natural comparison handles month labels and integer text without
    // converting long identifiers to imprecise JavaScript numbers.
    let cmp: number
    if (numeric) {
      const normalize = (v: string) => {
        const [whole, fraction = ''] = v.replace(/^[-+]/, '').split('.')
        const integer = whole.replace(/^0+/, '') || '0'
        const frac = fraction.replace(/0+$/, '')
        return { integer, frac, negative: v.startsWith('-') && (integer !== '0' || !!frac) }
      }
      const l = normalize(x),
        r = normalize(y)
      if (l.negative !== r.negative) cmp = l.negative ? -1 : 1
      else {
        const width = Math.max(l.frac.length, r.frac.length)
        cmp =
          l.integer.length - r.integer.length ||
          (l.integer < r.integer ? -1 : l.integer > r.integer ? 1 : 0) ||
          (l.frac.padEnd(width, '0') < r.frac.padEnd(width, '0')
            ? -1
            : l.frac.padEnd(width, '0') > r.frac.padEnd(width, '0')
            ? 1
            : 0)
        if (l.negative) cmp = -cmp
      }
    } else cmp = collator.compare(x, y)
    return order === 'desc' ? -cmp : cmp
  })
}
