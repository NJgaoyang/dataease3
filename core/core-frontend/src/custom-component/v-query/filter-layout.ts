interface FilterKind {
  displayType: string
  conditionType?: number
}

const minimumWidth = (filter: FilterKind) => {
  if (filter.displayType === '7') return 320
  if (filter.displayType === '22') return 280
  if (filter.displayType === '8') return [1, 2].includes(Number(filter.conditionType)) ? 440 : 260
  if (filter.displayType === '1') return 200
  return 180
}

/** Respect configured widths wherever possible; fit ordinary filters when there is enough usable space. */
export const getFilterLayout = (
  width: number,
  actionWidth: number,
  spacing: number,
  fields: FilterKind[]
) => {
  const count = fields.length
  const budget = width - Math.max(0, count - 1) * spacing - (actionWidth ? actionWidth + 8 : 0)
  const simple = fields.every(field => !['7', '22', '8'].includes(field.displayType))
  const cap = count > 1 && simple ? Math.floor(budget / count) : 0
  const fieldCap = cap >= Math.max(180, ...fields.map(minimumWidth)) ? cap : 0
  const last = fields[count - 1]
  const inlineActions = !!last && !!actionWidth && width >= minimumWidth(last) + actionWidth + 8
  return { fieldCap, inlineActions }
}
