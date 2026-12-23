import { h } from 'vue'
import { ElButton, ElMessage } from 'element-plus-secondary'
import { RefreshLeft } from '@element-plus/icons-vue'
import type { CanvasRuntime } from '@/hooks/web/useChartRuntimeCache'
import { useFilter } from '@/hooks/web/useFilter'
import { useEmitt } from '@/hooks/web/useEmitt'
import { useI18n } from '@/hooks/web/useI18n'
import { useAppStoreWithOut } from '@/store/modules/app'
import { getChartExcelTitle, submitExcelDownload } from '@/views/chart/components/js/util'
import { FixedTimeError } from '@/custom-component/v-query/fixed-time-value'
import { DynamicTimeError } from '@/custom-component/v-query/dynamic-default-time'
import { shareAllows } from '@/utils/utils'

const { t } = useI18n()

type ExportChart = {
  element: Record<string, any>
  view: Chart
  tabGroup?: string
  tabTitle?: string
}

// Inactive tabs and off-screen charts may never have mounted a chart instance.
export function dashboardCharts(canvas: CanvasRuntime, currentId?: string) {
  const result: ExportChart[] = []
  const seen = new Set<string>()
  const visit = (items, tabGroup?: string, tabTitle?: string) => {
    if (!Array.isArray(items)) return
    for (const element of items) {
      if (element.dashboardHidden || element.category === 'hidden' || element.isShow === false)
        continue
      if (element.component === 'Group') {
        visit(element.propValue, tabGroup, tabTitle)
      } else if (element.component === 'DeTabs') {
        for (const tab of element.propValue || []) {
          if (!tab.hidden) visit(tab.componentData, element.id, tab.title)
        }
      } else if (element.component === 'UserView' && !seen.has(element.id)) {
        const view = canvas.canvasViewInfo[element.id]
        if (
          !view?.tableId ||
          view.dataFrom === 'template' ||
          ['VQuery', 'picture-group', 'rich-text'].includes(element.innerType)
        )
          continue
        seen.add(element.id)
        result.push({ element, view, tabGroup, tabTitle })
      }
    }
  }
  visit(canvas.componentData)
  if (currentId == null) return result
  const group = result.find(item => item.element.id === currentId)?.tabGroup
  return group ? result.filter(item => item.tabGroup === group) : []
}

export function downloadDashboardExcel(canvas: CanvasRuntime, charts = dashboardCharts(canvas)) {
  if (!shareAllows(2) || !charts.length) return
  const { dvInfo, canvasStyleData } = canvas
  const { view } = charts[0]
  const settings = (canvasStyleData as { dashboard?: Partial<Chart> }).dashboard
  try {
    const sheets = charts.map(({ element, view, tabTitle }) => ({
      viewId: view.id,
      tableId: view.tableId,
      sheetName: tabTitle?.trim() || view.title || element.name || view.name,
      chartExtRequest: {
        filter: useFilter(view.id, false, 'preview', canvas).filter,
        linkageFilters: element.linkageFilters,
        outerParamsFilters: element.outerParamsFilters,
        webParamsFilters: element.webParamsFilters,
        drill: view.chartExtRequest?.drill || [],
        resultCount: settings?.resultCount,
        resultMode: settings?.resultMode
      }
    }))
    submitExcelDownload(
      {
        dvId: dvInfo.id,
        viewId: view.id,
        viewInfo: {
          id: view.id,
          sceneId: dvInfo.id,
          tableId: view.tableId,
          dataFrom: view.dataFrom
        },
        viewName: getChartExcelTitle(dvInfo.name, t('visualization.excel_all_charts')),
        busiFlag: dvInfo.type,
        sheets
      },
      showExcelProgress
    )
  } catch (error) {
    if (!(error instanceof FixedTimeError || error instanceof DynamicTimeError)) throw error
    ElMessage.error({ message: t(error.key), grouping: true })
  }
}

export const showExcelProgress = (response: unknown) => {
  if (response === 'error') return
  const appStore = useAppStoreWithOut()
  const customClass = `de-message-loading de-message-export`
  // 分页组件内嵌 tab 场景下，无法跳转到导出中心，仅提示后台导出中即可
  if (appStore.getEmbeddedTab) {
    ElMessage({
      message: t('data_set.exporting'),
      icon: h(RefreshLeft),
      showClose: true,
      customClass
    })
    return
  }
  ElMessage({
    message: h('p', null, [
      t('data_export.exporting'),
      h(
        ElButton,
        {
          text: true,
          size: 'small',
          class: 'btn-text',
          onClick: () => {
            useEmitt().emitter.emit('data-export-center', { activeName: 'IN_PROGRESS' })
          }
        },
        t('data_export.export_center')
      ),
      t('data_export.export_info')
    ]),
    icon: h(RefreshLeft),
    showClose: true,
    customClass
  })
}
