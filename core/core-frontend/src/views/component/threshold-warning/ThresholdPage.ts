export type ThresholdField = { id: string; name: string; groupType: string; deType: number }

export interface DialogRow {
  id: string
  name: string
  status: boolean
  enable: boolean
}

export interface ChartBaseInfo {
  id?: string
  chartId: string
  chartType: string
  chartName: string
  tableId: string
  resourceId: string
  resourceType: string
  resourceName: string
  xAxis: ThresholdField[]
  xAxisExt: ThresholdField[]
  yAxis: ThresholdField[]
  yAxisExt: ThresholdField[]
  extStack: ThresholdField[]
  extBubble: ThresholdField[]
  extLabel: ThresholdField[]
  extTooltip: ThresholdField[]
  extColor: ThresholdField[]
  flowMapStartName: ThresholdField[]
  flowMapEndName: ThresholdField[]
}

export const convertChart2FieldList = (chartInfo: ChartBaseInfo) => {
  return [
    ...(chartInfo.xAxis || []),
    ...(chartInfo.xAxisExt || []),
    ...(chartInfo.yAxis || []),
    ...(chartInfo.yAxisExt || []),
    ...(chartInfo.extStack || []),
    ...(chartInfo.extBubble || []),
    ...(chartInfo.extLabel || []),
    ...(chartInfo.extTooltip || []),
    ...(chartInfo.extColor || []),
    ...(chartInfo.flowMapStartName || []),
    ...(chartInfo.flowMapEndName || [])
  ]
}
