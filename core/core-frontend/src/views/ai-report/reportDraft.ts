import type { AiReportPlan } from '@/api/aiConversation'
import { BASE_VIEW_CONFIG } from '@/views/chart/components/editor/util/chart'
import { DEFAULT_CANVAS_STYLE_DATA_LIGHT } from '@/views/chart/components/editor/util/dataVisualization'
import chartViewManager from '@/views/chart/components/js/panel'
import { cloneDeep } from 'lodash-es'

// Send native appearance defaults only. The server creates all resource IDs,
// data references, axes, layout and unpublished canvas from the owned plan.
export function reportAppearance(plan: AiReportPlan) {
  if (!plan.charts.length || plan.charts.length > 12) throw new Error('invalid plan')
  const appearances = plan.charts.map(chart => {
    const render = chart.type === 'indicator' ? 'custom' : 'antv'
    const implementation = chartViewManager.getChartView(render, chart.type)
    if (!implementation) throw new Error('chart unavailable')
    const view = implementation.setupDefaultOptions({
      ...cloneDeep(BASE_VIEW_CONFIG),
      type: chart.type,
      render,
      title: chart.title
    } as unknown as ChartObj)
    return { customAttr: view.customAttr, customStyle: view.customStyle, senior: view.senior }
  })
  return {
    canvasStyleData: JSON.stringify({
      ...cloneDeep(DEFAULT_CANVAS_STYLE_DATA_LIGHT),
      dvType: 'dashboard'
    }),
    appearances
  }
}
