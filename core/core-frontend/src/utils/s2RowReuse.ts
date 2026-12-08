// Only reuse ordinary table instances whose event closures and presentation
// remain valid. Data-dependent conditions, summaries, merge rules and drill
// structures must be rebuilt; this intentionally prefers correctness.
export const canUpdateTableRows = (
  previous: ChartObj,
  next: ChartObj,
  equal: (a: unknown, b: unknown) => boolean
): boolean => {
  if (!['table-info', 'table-normal'].includes(next.type) || previous.type !== next.type)
    return false
  if (next.drill || previous.drill || !next.data || !previous.data) return false
  const { basicStyle, tableCell, tableHeader } = next.customAttr || {}
  if (
    !basicStyle ||
    !tableCell ||
    !tableHeader ||
    basicStyle.showSummary ||
    tableCell.mergeCells ||
    tableCell.tableFreeze ||
    tableHeader.headerGroup ||
    tableHeader.tableHeaderSort ||
    basicStyle.autoWrap
  )
    return false
  // The query result is already permission-filtered. Compare the complete
  // schema/metadata and non-data configuration, not just column count.
  if (typeof next.senior !== 'object' || next.senior?.threshold?.enable !== false) return false
  if (next.data.fields?.some(field => field.deType === 7)) return false
  const { data: oldData, ...oldConfig } = previous
  const { data: newData, ...newConfig } = next
  delete oldConfig.container
  delete newConfig.container
  if (!equal(oldConfig, newConfig)) return false
  const { tableRow: oldRows, ...oldMeta } = oldData
  const { tableRow: newRows, ...newMeta } = newData
  return (
    Array.isArray(oldRows) &&
    Array.isArray(newRows) &&
    oldRows.length > 0 &&
    newRows.length > 0 &&
    equal(oldMeta, newMeta)
  )
}
