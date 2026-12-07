type DisplayField = {
  id: string | number
  name?: string
  chartShowName?: string | null
}

const axisKeys = [
  'xAxis',
  'xAxisExt',
  'yAxis',
  'yAxisExt',
  'extStack',
  'extBubble',
  'extLabel',
  'extTooltip',
  'extColor',
  'drillFields',
  'flowMapStartName',
  'flowMapEndName'
] as const

/** Refresh only presentation metadata by exact field identity. */
export const syncChartFieldDisplayNames = (
  view: Partial<Record<(typeof axisKeys)[number], DisplayField[]>>,
  fields: DisplayField[]
): boolean => {
  const names = new Map<string, string>()
  for (const field of fields) {
    if (field.id != null && field.name?.trim()) names.set(String(field.id), field.name)
  }
  let changed = false
  for (const axis of axisKeys) {
    for (const field of view[axis] || []) {
      const name = names.get(String(field.id))
      if (!name || name === field.name) continue
      if (!field.chartShowName?.trim() || field.chartShowName === field.name) {
        field.chartShowName = null
      }
      field.name = name
      changed = true
    }
  }
  return changed
}
