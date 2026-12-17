import type { AiReportPlan } from '@/api/aiConversation'
import { BASE_VIEW_CONFIG } from '@/views/chart/components/editor/util/chart'
import {
  DEFAULT_CANVAS_STYLE_DATA_LIGHT,
  DEFAULT_CANVAS_STYLE_DATA_DARK,
  DEFAULT_CANVAS_STYLE_DATA_SCREEN_DARK
} from '@/views/chart/components/editor/util/dataVisualization'
import chartViewManager from '@/views/chart/components/js/panel'
import { cloneDeep } from 'lodash-es'

// Send native appearance defaults only. The server creates all resource IDs,
// data references, axes, layout and unpublished canvas from the owned plan.
export function reportAppearance(
  plan: AiReportPlan,
  canvasType: 'dashboard' | 'dataV' = 'dashboard'
) {
  if (!plan.charts.length || plan.charts.length > 12) throw new Error('invalid plan')
  const dark = plan.design ? plan.design.theme === 'dark' : canvasType === 'dataV'
  const appearances = plan.charts.map((chart, index) => {
    const render = chart.type === 'indicator' ? 'custom' : 'antv'
    const implementation = chartViewManager.getChartView(render, chart.type)
    if (!implementation) throw new Error('chart unavailable')
    const view = implementation.setupDefaultOptions({
      ...cloneDeep(BASE_VIEW_CONFIG),
      type: chart.type,
      render,
      title: chart.title
    } as unknown as ChartObj)
    if (plan.design) {
      if (view.customStyle?.text) view.customStyle.text.show = true
      if (plan.design.palette?.length && view.customAttr?.basicStyle) {
        view.customAttr.basicStyle.colors = [...plan.design.palette]
      }
      if (chart.type === 'pie' && plan.design.positions[index]?.donut && view.customAttr?.misc) {
        view.customAttr.misc.pieInnerRadius = 60
      }
    }
    if (dark) {
      const style = view.customStyle
      if (style?.text) {
        style.text.show = true
        style.text.color = '#ffffff'
      }
      for (const axis of [style?.xAxis, style?.yAxis, style?.yAxisExt]) {
        if (!axis) continue
        axis.color = '#dce7f5'
        if (axis.axisLabel) axis.axisLabel.color = '#dce7f5'
      }
      if (style?.legend) style.legend.color = '#dce7f5'
      if (view.customAttr?.misc) {
        view.customAttr.misc.nameFontColor = '#dce7f5'
        view.customAttr.misc.valueFontColor = '#ffffff'
      }
      if (view.customAttr?.tableHeader) {
        view.customAttr.tableHeader.tableHeaderBgColor = '#243b55'
        view.customAttr.tableHeader.tableHeaderFontColor = '#ffffff'
      }
      if (view.customAttr?.tableCell) {
        view.customAttr.tableCell.tableItemBgColor = '#111d30'
        view.customAttr.tableCell.tableFontColor = '#dce7f5'
      }
    }
    return { customAttr: view.customAttr, customStyle: view.customStyle, senior: view.senior }
  })
  return {
    canvasStyleData: JSON.stringify({
      ...cloneDeep(
        dark
          ? canvasType === 'dataV'
            ? DEFAULT_CANVAS_STYLE_DATA_SCREEN_DARK
            : DEFAULT_CANVAS_STYLE_DATA_DARK
          : DEFAULT_CANVAS_STYLE_DATA_LIGHT
      ),
      dvType: canvasType
    }),
    appearances
  }
}
