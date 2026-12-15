import type { AiReportMetricPatch } from '@/api/aiConversation'

// Unlike destructive replacement, metric-only extension retains the original native
// chart and all component/filter/jump/linkage objects. Validate the live editor again.
export function metricExtensionTarget(components: any[], views: Record<string, any>, id: string) {
  const component = components.find(c => String(c.id) === id)
  const view = views[id]
  if (
    !/^[1-9][0-9]{0,18}$/.test(id) ||
    !component ||
    component.component !== 'UserView' ||
    component.isLock ||
    component.freeze ||
    component.isHang ||
    component.isShow === false ||
    !view ||
    !['bar', 'line'].includes(view.type) ||
    view.render !== 'antv' ||
    view.isPlugin ||
    !Array.isArray(view.xAxis) ||
    view.xAxis.length !== 1 ||
    !Array.isArray(view.yAxis) ||
    view.yAxis.length < 1 ||
    view.yAxis.length >= 4 ||
    ['xAxisExt', 'yAxisExt', 'extStack', 'extBubble', 'extLabel', 'extTooltip', 'extColor'].some(
      key => view[key]?.length
    ) ||
    [...view.xAxis, ...view.yAxis].some(
      f => !f || f.desensitized || (f.compareCalc?.type && f.compareCalc.type !== 'none')
    )
  )
    throw new Error('unsupported metric extension')
  return view
}
const axes = (values: any[]) =>
  values.map(f => ({ id: String(f.id), summary: String(f.summary ?? '') }))
export function appendMetricExtension(
  components: any[],
  views: Record<string, any>,
  patch: AiReportMetricPatch
) {
  const current = metricExtensionTarget(components, views, patch.chartId)
  if (
    String(current.id) !== patch.chartId ||
    String(current.tableId) !== patch.datasetId ||
    current.type !== patch.type ||
    JSON.stringify(axes(current.xAxis)) !== JSON.stringify(patch.dimensions) ||
    JSON.stringify(axes(current.yAxis)) !== JSON.stringify(patch.originalMetrics) ||
    !Array.isArray(patch.additions) ||
    !patch.additions.length ||
    current.yAxis.length + patch.additions.length > 4
  )
    throw new Error('chart axes changed')
  const ids = new Set(current.yAxis.map(f => String(f.id)))
  for (const field of patch.additions) {
    const id = String(field?.id)
    if (
      !/^[1-9][0-9]{0,18}$/.test(id) ||
      ids.has(id) ||
      String(field.datasetGroupId) !== patch.datasetId ||
      field.groupType !== 'q' ||
      field.desensitized ||
      (field.compareCalc?.type && field.compareCalc.type !== 'none') ||
      (field.aiFormulaTicket && String(field.chartId) !== patch.chartId)
    )
      throw new Error('invalid metric extension')
    ids.add(id)
  }
  return {
    ...views,
    [patch.chartId]: { ...current, yAxis: [...current.yAxis, ...patch.additions] }
  }
}
