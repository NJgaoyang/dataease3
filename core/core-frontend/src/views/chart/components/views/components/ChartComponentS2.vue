<script lang="ts" setup>
import {
  computed,
  CSSProperties,
  inject,
  nextTick,
  onBeforeUnmount,
  onMounted,
  PropType,
  reactive,
  ref,
  shallowRef,
  ShallowRef,
  toRaw,
  watch,
  toRefs
} from 'vue'
import { useI18n } from '@/hooks/web/useI18n'
import { getData } from '@/api/chart'
import { getPagedSummary } from '@/utils/tableSummary'
import { rendererChartRequest } from '@/utils/chartRequestSnapshot'
import { chartRenderFrame } from '@/utils/chartRenderFrame'
import { useLatestQuery } from '@/hooks/web/useQueryScope'
import { useMobileCardHeight } from '@/hooks/web/useMobileCardHeight'
import { useMobileCardPages } from '@/hooks/web/useMobileCardPages'
import type { QueryRequest } from '@/config/axios/queryScope'
import { provideChartRuntimeCache } from '@/hooks/web/useChartRuntimeCache'
import {
  tableImageUrl,
  TABLE_IMAGE_PLACEHOLDER
} from '@/views/chart/components/js/panel/common/tableImage'
import chartViewManager from '@/views/chart/components/js/panel'
import { handleTableEmptyStrategy } from '@/views/chart/components/js/panel/common/common_table'
import { useAppStoreWithOut } from '@/store/modules/app'
import { dvMainStoreWithOut } from '@/store/modules/data-visualization/dvMain'
import ViewTrackBar from '@/components/visualization/ViewTrackBar.vue'
import { storeToRefs } from 'pinia'
import { S2ChartView } from '@/views/chart/components/js/panel/types/impl/s2'
import { ElMessage, ElPagination } from 'element-plus-secondary'
import MobileMetricRows from './MobileMetricRows.vue'
import ChartError from '@/views/chart/components/views/components/ChartError.vue'
import { defaultsDeep, cloneDeep, debounce, isEqual } from 'lodash-es'
import { BASE_VIEW_CONFIG } from '../../editor/util/chart'
import { customAttrTrans, customStyleTrans, recursionTransObj } from '@/utils/canvasStyle'
import { deepCopy, isISOMobile, isMobile } from '@/utils/utils'
import { useEmitt } from '@/hooks/web/useEmitt'
import { isDashboard, trackBarStyleCheck } from '@/utils/canvasUtils'
import { S2Event, type S2CellType, type SpreadSheet } from '@antv/s2'
import { parseJson } from '../../js/util'
import {
  mobileCardRequest,
  resolveMobileTable,
  type MobileTableModel,
  type MobileField
} from '@/utils/mobileTablePresentation'
import { isMobileReportPreview } from '@/utils/mobileReportLayout'
import { canUpdateTableRows } from '@/utils/s2RowReuse'
import { createSerialRenderQueue } from '@/utils/serialRenderQueue'
import { formatterItem, valueFormatter } from '../../js/formatter'

const dvMainStore = dvMainStoreWithOut()
const {
  nowPanelTrackInfo,
  nowPanelJumpInfo,
  mobileInPc,
  canvasStyleData,
  embeddedCallBack,
  inMobile
} = storeToRefs(dvMainStore)
const { emitter } = useEmitt()
const useSvgCrispBackground = computed(
  () => dvMainStore.dvInfo.type === 'dataV' && canvasStyleData.value.enableSvgRenderer
)

const { t } = useI18n()

// S2 owns the facet timer. Stop it before replacing or resizing the sheet.
function stopFacetTimer(facet?: object) {
  const timer = facet && Reflect.get(facet, 'timer')
  if (typeof timer?.stop !== 'function') return false
  timer.stop()
  return true
}

const props = defineProps({
  element: {
    type: Object,
    default() {
      return {
        propValue: null
      }
    }
  },
  view: {
    type: Object as PropType<ChartObj>,
    default() {
      return {
        propValue: null
      }
    }
  },
  showPosition: {
    type: String,
    required: false,
    default: 'canvas'
  },
  scale: {
    type: Number,
    required: false,
    default: 1
  },
  terminal: {
    type: String,
    default: 'pc'
  },
  drillLength: {
    type: Number,
    required: false,
    default: 0
  },
  //图表渲染id后缀
  suffixId: {
    type: String,
    required: false,
    default: 'common'
  },
  fontFamily: {
    type: String,
    required: false,
    default: 'inherit'
  }
})

const emit = defineEmits(['onPointClick', 'onChartClick', 'onDrillFilters', 'onJumpClick'])
const dataVMobile = !isDashboard() && isMobile()
// PC 内的手机预览使用独立 iframe，需要同时识别移动预览状态。
const mobileImagePreview = computed(
  () => isDashboard() && (inMobile.value || mobileInPc.value || !!isMobile())
)

const { view, showPosition, scale, terminal, drillLength, suffixId } = toRefs(props)

const isError = ref(false)
const errMsg = ref('')
const failedId = ref('')
let retryChart: (() => void) | undefined
const chartExtRequest = inject('chartExtRequest') as ShallowRef<object>

const state = reactive({
  curActionId: null,
  curTrackMenu: [],
  trackBarStyle: {
    position: 'absolute',
    left: '50px',
    top: '50px'
  },
  linkageActiveParam: null,
  pointParam: null,
  loading: false,
  data: { fields: [] }, // 图表数据
  pageInfo: {
    total: 0,
    pageSize: 20,
    currentPage: 1
  },
  totalItems: 0,
  countPending: false,
  countFailed: false,
  summaryFailed: false,
  showPage: false,
  pageStyle: 'simple',
  currentPageSize: 0,
  imgEnlarge: false,
  imgSrc: ''
})
const PAGE_CHARTS = ['table-info', 'table-normal']
// 接口空结果可能返回 null，统一补齐 S2 表格依赖的数据结构
const normalizeChartData = (data?: Partial<Chart['data']> | null): Partial<Chart['data']> => ({
  ...data,
  data: data?.data ?? [],
  fields: data?.fields ?? [],
  tableRow: data?.tableRow ?? []
})
// 图表数据不用全响应式
let chartData = shallowRef<Partial<Chart['data']>>(normalizeChartData())
const mobileTable = shallowRef<MobileTableModel | null>(null)
const {
  body: metricBody,
  table: sheetContainer,
  sheetHeight
} = useMobileCardHeight(() => view.value.id)
const cardMode = computed(() => mobileTable.value && mobileTable.value.mode !== 'table')
const {
  rows: cardRows,
  summary: citySummary,
  tail: cardTail,
  more: moreCards,
  loading: loadingCards,
  failed: cardLoadFailed,
  load: loadCards,
  scroll: extendCards,
  reset: resetCards
} = useMobileCardPages(
  mobileTable,
  () =>
    actualChart?.customAttr.basicStyle.tablePageMode === 'page' &&
    state.totalItems > state.pageInfo.pageSize
)
const formatCardValue = (row, field: MobileField) => {
  const value = row[field.key]
  if (value === null || value === undefined) return '—'
  if (!field.measure || value === '') return String(value)
  const number = Number(value)
  if (!Number.isFinite(number)) return String(value)
  return String(valueFormatter(number, cloneDeep(field.formatter || formatterItem)))
}
const cardClick = (event: MouseEvent, row, field: MobileField) => {
  if (!field || !mobileTable.value) return
  const { dimensions, measures, rank } = mobileTable.value
  const fields = [...dimensions, ...measures, ...(rank ? [rank] : [])]
  const rect = (event.currentTarget as HTMLElement).closest('.canvas-area')?.getBoundingClientRect()
  action({
    x: event.clientX - (rect?.left || 0),
    y: event.clientY - (rect?.top || 0),
    data: {
      name: field.id,
      dimensionList: fields.map(item => ({ id: item.id, value: row[item.key] })),
      quotaList: [],
      sourceType: actualChart.type
    }
  })
}
const rankMaximum = computed(() => {
  const field = mobileTable.value?.measures[0]
  return field
    ? (mobileTable.value?.rows || []).reduce(
        (max, row) => Math.max(max, Math.abs(Number(row[field.key])) || 0),
        1
      )
    : 1
})
const rankWidth = (row, field: MobileField) =>
  Math.min(100, ((Math.abs(Number(row[field.key])) || 0) / rankMaximum.value) * 100) + '%'

const chartRuntime = provideChartRuntimeCache(
  () => props.view as Chart,
  () => props.showPosition
)

const containerId =
  'container-' +
  showPosition.value +
  '-' +
  view.value.id +
  '-' +
  suffixId.value +
  '-' +
  chartRuntime.id
const viewTrack = ref(null)

const dataQuery = useLatestQuery('chart-data')
let chartRenderVersion = 0
let pendingQueryCallback: (() => void) | undefined
let retryCount: (() => void) | undefined
const invalidateQuery = () => {
  dataQuery.invalidate()
  state.countPending = false
  state.summaryFailed = false
  state.countFailed = false
  retryCount = undefined
  mobileTable.value = null
  pendingQueryCallback = undefined
  chartRenderVersion++
  debounceRender.cancel()
  resolveRenderChart()
}

const fetchSummaryPage = async (
  query: Chart,
  request: QueryRequest,
  page: number,
  pageSize: number
) => {
  const next = request.fork('table-summary')
  try {
    const attr =
      typeof query.customAttr === 'string' ? parseJson(query.customAttr) : query.customAttr
    return await getData(
      {
        ...query,
        customAttr: { ...attr, basicStyle: { ...attr?.basicStyle, showSummary: false } },
        monitorQueryId: Array.from(crypto.getRandomValues(new Uint8Array(16)), b =>
          b.toString(16).padStart(2, '0')
        ).join(''),
        chartExtRequest: { ...query.chartExtRequest, goPage: page, pageSize }
      },
      next,
      true,
      true
    )
  } finally {
    next.finish()
  }
}

let summaryAt = 0
const calcData = (viewInfo: Chart, callback, resetPageInfo = true, pageTurn = false) => {
  const complete = callback || pendingQueryCallback
  invalidateQuery()
  pendingQueryCallback = complete
  const request = dataQuery.start()
  try {
    const attributes =
      typeof viewInfo.customAttr === 'string' ? parseJson(viewInfo.customAttr) : viewInfo.customAttr
    if (attributes.basicStyle.tablePageStyle === 'general') {
      if (state.currentPageSize !== 0) {
        viewInfo.chartExtRequest.pageSize = state.currentPageSize
        state.pageInfo.pageSize = state.currentPageSize
      } else {
        viewInfo.chartExtRequest.pageSize = state.pageInfo.pageSize
      }
    } else {
      delete viewInfo.chartExtRequest?.pageSize
    }
    if (viewInfo.tableId || viewInfo['dataFrom'] === 'template') {
      isError.value = false
      const snapshot = rendererChartRequest(viewInfo)
      const v =
        inMobile.value &&
        showPosition.value === 'preview' &&
        canvasStyleData.value.mobileSetting?.metricCards === true &&
        isMobileReportPreview()
          ? mobileCardRequest(
              snapshot,
              attributes,
              canvasStyleData.value.mobileSetting?.groupTotals?.[snapshot.id]
            )
          : snapshot
      const pagedSummary =
        attributes.basicStyle.showSummary &&
        attributes.basicStyle.tablePageMode === 'page' &&
        PAGE_CHARTS.includes(v.type) &&
        v === snapshot &&
        v.dataFrom !== 'template'
      const previous =
        pageTurn && pagedSummary && Date.now() - summaryAt < 30000 ? chartData.value : undefined
      const tag = previous?.fullSummary && previous.summaryTag
      const deferred =
        v.type === 'table-normal' &&
        showPosition.value === 'preview' &&
        !inMobile.value &&
        !pagedSummary
      return getData(
        tag
          ? { ...v, customAttr: { ...attributes, pageSummaryTag: tag } }
          : deferred
          ? { ...v, paginationCountMode: 'defer' }
          : v,
        request,
        ['preview', 'edit-preview', 'multiplexing'].includes(showPosition.value),
        true
      )
        .then(async res => {
          if (!request.isCurrent()) return
          if (showPosition.value === 'preview' && !(await chartRenderFrame(request.isCurrent)))
            return
          if (!request.isCurrent()) return
          if (res.code && res.code !== 0) {
            isError.value = true
            errMsg.value = res.msg
            failedId.value = v.monitorQueryId || ''
            retryChart = () => {
              if (!request.isCurrent()) return
              const monitorQueryId = Array.from(crypto.getRandomValues(new Uint8Array(16)), b =>
                b.toString(16).padStart(2, '0')
              ).join('')
              void calcData({ ...viewInfo, monitorQueryId }, undefined, resetPageInfo)
            }
          } else {
            const data = normalizeChartData(res?.data as Partial<Chart['data']> | null)
            if (data.summaryUnchanged && tag && data.summaryTag === tag) {
              data.fullSummary = previous.fullSummary
              data.customSumResult = previous.customSumResult
              res = { ...res, data }
            } else {
              summaryAt = data.summaryTag && data.fullSummary ? Date.now() : 0
            }
            if (tag && 'customAttr' in res) res.customAttr = attributes
            if (
              pagedSummary &&
              !data.fullSummary &&
              data.tableRow.length &&
              (Number(res.totalItems) !== data.tableRow.length || res.paginationCountPending)
            ) {
              const pageSize = Number(
                v.chartExtRequest?.pageSize ?? attributes.basicStyle.tablePageSize ?? 20
              )
              try {
                data.fullSummary = await getPagedSummary(
                  { ...v, ...res } as Chart,
                  Number(v.chartExtRequest?.goPage ?? 1),
                  pageSize,
                  attributes.basicStyle.seriesSummary,
                  (page, size) => fetchSummaryPage(v, request, page, size),
                  request.isCurrent,
                  chart => handleTableEmptyStrategy(chart)
                )
              } catch {
                if (!request.isCurrent()) return
                // 保留本页明细，不用本页小计冒充总计。
                data.fullSummary = { SUMMARY: true }
                state.summaryFailed = true
              }
              if (!request.isCurrent()) return
              // 明细弹窗从当前图表实例读取结果，保留总计但不把它写入明细数组。
              res = { ...res, data }
            }
            chartData.value = data
            state.countPending = res?.paginationCountPending === true
            state.countFailed = false
            state.totalItems = res?.totalItems
            chartRuntime.setDetails(res)
            if (chartRuntime.publishToStore) dvMainStore.setViewDataDetails(viewInfo.id, res)
            if (!res.drill) {
              chartRuntime.pureData = res.data
              if (chartRuntime.publishToStore)
                dvMainStore.setPureCanvasViewDataInfo(viewInfo.id, res)
            }
            emit('onDrillFilters', res?.drillFilters)
            await renderChart(res as unknown as Chart, resetPageInfo, true)
            if (request.isCurrent() && mobileTable.value) bindCardPages(v, request)
            if (request.isCurrent() && state.countPending) {
              const resolveTotal = async () => {
                if (!request.isCurrent() || !state.countPending) return
                state.countFailed = false
                const countRequest = request.fork('chart-page-count')
                try {
                  const count = await getData(
                    {
                      ...v,
                      monitorQueryId: Array.from(crypto.getRandomValues(new Uint8Array(16)), b =>
                        b.toString(16).padStart(2, '0')
                      ).join(''),
                      paginationCountMode: 'only'
                    },
                    countRequest,
                    true,
                    true
                  )
                  if (!request.isCurrent()) return
                  if (
                    (count.code && count.code !== 0) ||
                    count.paginationCountPending !== false ||
                    !Number.isSafeInteger(count.totalItems) ||
                    count.totalItems < 0
                  )
                    throw new Error('Invalid page total')
                  state.totalItems = count.totalItems
                  state.countPending = false
                  retryCount = undefined
                  res.totalItems = count.totalItems
                  res.totalPage = count.totalPage
                  delete res.paginationCountPending
                  chartRuntime.setDetails(res)
                  if (chartRuntime.publishToStore) dvMainStore.setViewDataDetails(viewInfo.id, res)
                  if (!res.drill && chartRuntime.publishToStore)
                    dvMainStore.setPureCanvasViewDataInfo(viewInfo.id, res)
                  if (actualChart) setupPage(actualChart, false)
                } catch {
                  if (request.isCurrent()) state.countFailed = true
                } finally {
                  countRequest.finish()
                }
              }
              retryCount = () => void resolveTotal()
              void resolveTotal()
            }
          }
          if (request.isCurrent()) {
            pendingQueryCallback = undefined
            complete?.(!isError.value)
          }
        })
        .catch(() => {
          if (request.isCurrent()) {
            pendingQueryCallback = undefined
            complete?.(false)
          }
        })
        .finally(request.finish)
    } else {
      request.finish()
      pendingQueryCallback = undefined
      complete?.()
    }
  } catch (error) {
    request.finish()
    if (request.isCurrent()) pendingQueryCallback = undefined
    throw error
  }
}
// 图表对象不用响应式
let myChart: SpreadSheet = null
let chartComponentUnmounted = false
// 实际渲染的图表信息，适应缩放
let actualChart: ChartObj
let lastRenderedChart: ChartObj | undefined
let lastRenderedPageInfo: typeof state.pageInfo | undefined
let sheetRenderPending = false
const sheetRenderQueue = createSerialRenderQueue()
let renderChartResolvers: Array<() => void> = []
const resolveRenderChart = () => {
  const resolvers = renderChartResolvers
  renderChartResolvers = []
  resolvers.forEach(resolve => resolve())
}
const renderChartFromDialog = (viewInfo: Chart, chartDataInfo) => {
  chartData.value = normalizeChartData(chartDataInfo)
  return renderChart(viewInfo, false)
}
// 处理存量图表的默认值
const handleDefaultVal = (chart: Chart) => {
  const customAttr = parseJson(chart.customAttr)
  // 明细表默认合并单元格，存量的不合并
  if (customAttr.tableCell.mergeCells === undefined) {
    customAttr.tableCell.mergeCells = false
  }
  if (chart.type === 'table-pivot') {
    if (!customAttr.tableTotal?.row?.subTotalsDimensionsNew) {
      customAttr.tableTotal.row.subTotalsDimensionsNew =
        !!customAttr.tableTotal.row.subTotalsDimensionsNew
    }
    const { tableHeader } = customAttr
    // 存量透视表处理
    if (!tableHeader.tableHeaderColBgColor) {
      const tableHeaderAlign =
        tableHeader.tableHeaderAlign === 'custom' ? 'left' : tableHeader.tableHeaderAlign
      tableHeader.tableHeaderColBgColor = tableHeader.tableHeaderBgColor
      tableHeader.tableHeaderColFontColor = tableHeader.tableHeaderFontColor
      tableHeader.tableTitleColFontSize = tableHeader.tableTitleFontSize
      tableHeader.tableHeaderColAlign = tableHeaderAlign
      tableHeader.isColBolder = tableHeader.isBolder
      tableHeader.isColItalic = tableHeader.isItalic

      tableHeader.tableHeaderCornerBgColor = tableHeader.tableHeaderBgColor
      tableHeader.tableHeaderCornerFontColor = tableHeader.tableHeaderFontColor
      tableHeader.tableTitleCornerFontSize = tableHeader.tableTitleFontSize
      tableHeader.tableHeaderCornerAlign = tableHeaderAlign
      tableHeader.isCornerBolder = tableHeader.isBolder
      tableHeader.isCornerItalic = tableHeader.isItalic
    }
  }
}
// 样式配置触发本地重绘时 view 不包含接口返回的下钻状态
const restoreDrillState = (chart: ChartObj) => {
  if (chart.drill === true && chart.drillFilters?.length) {
    return
  }
  const drillRequests = chart.chartExtRequest?.drill ?? []
  const drillFields = chart.drillFields ?? []
  if (!drillRequests.length || drillRequests.length >= drillFields.length) {
    return
  }

  // 请求层级、配置字段与返回数据必须同时匹配
  const entryField = drillFields[0]
  const currentDrillField = drillFields[drillRequests.length]
  const entryFieldExists = chart.xAxis?.some(field => String(field.id) === String(entryField?.id))
  const currentFieldExists = chart.data?.fields?.some(
    field => String(field.id) === String(currentDrillField?.id)
  )
  if (!entryFieldExists || !currentFieldExists) {
    return
  }

  const restoredFilters: Filter[] = []
  for (let index = 0; index < drillRequests.length; index++) {
    const drillField = drillFields[index]
    const dimension = drillRequests[index].dimensionList?.find(
      item => String(item.id) === String(drillField?.id)
    )
    if (!dimension || !drillField) {
      return
    }
    restoredFilters.push({
      fieldId: String(dimension.id),
      datasetTableField: drillField
    })
  }

  // 完整校验后整体恢复，避免产生半有效的下钻状态
  chart.drill = true
  chart.drillFilters = restoredFilters
}
const isMobileDesigner = () =>
  mobileInPc.value && !inMobile.value && isDashboard() && showPosition.value === 'canvas'

const cardModel = (chart: ChartObj, total: number) =>
  resolveMobileTable(
    {
      ...chart,
      data: {
        ...chart.data,
        tableRow: handleTableEmptyStrategy(chart) as Chart['data']['tableRow']
      }
    },
    total,
    canvasStyleData.value.mobileSetting?.metricCards,
    canvasStyleData.value.mobileSetting?.groupTotals?.[chart.id]
  )

const updateMobileTable = () => {
  const report =
    isMobileReportPreview() && inMobile.value && ['preview', 'canvas'].includes(showPosition.value)
  const model = report || isMobileDesigner() ? cardModel(actualChart, state.totalItems) : null
  // 已知整表为空才收起表头和分页，计数中、翻页越界或查询失败仍保留原有处理。
  if (
    report &&
    model?.mode === 'table' &&
    PAGE_CHARTS.includes(actualChart.type) &&
    !actualChart.data.tableRow?.length &&
    !state.countPending &&
    !state.countFailed &&
    !state.summaryFailed &&
    !(state.totalItems > 0)
  )
    model.mode = 'empty'
  mobileTable.value = model
}

const bindCardPages = (query: Chart, request: QueryRequest) => {
  const pageSize = Number(query.chartExtRequest?.pageSize ?? state.pageInfo.pageSize)
  const total = Number(state.totalItems)
  if (
    actualChart.customAttr.basicStyle.tablePageMode !== 'page' ||
    !Number.isSafeInteger(pageSize) ||
    pageSize < 1 ||
    !Number.isSafeInteger(total) ||
    total <= pageSize
  ) {
    resetCards()
    return
  }
  resetCards({
    pageSize,
    total,
    current: request.isCurrent,
    fetch: async page => {
      const next = request.fork('mobile-card-page')
      try {
        const attr =
          typeof query.customAttr === 'string' ? parseJson(query.customAttr) : query.customAttr
        const response = await getData(
          {
            ...query,
            customAttr: {
              ...attr,
              basicStyle: { ...attr?.basicStyle, showSummary: false, mobileUpdatedField: undefined }
            },
            monitorQueryId: Array.from(crypto.getRandomValues(new Uint8Array(16)), b =>
              b.toString(16).padStart(2, '0')
            ).join(''),
            chartExtRequest: { ...query.chartExtRequest, goPage: page, mobileCityKey: undefined }
          },
          next,
          true,
          true
        )
        if (!next.isCurrent()) return []
        if (response.code || !response.data?.tableRow?.length) throw new Error('Invalid card page')
        if (
          (mobileTable.value?.cityKey || mobileTable.value?.updatedAt) &&
          ((response.totalItems != null && Number(response.totalItems) !== total) ||
            response.data.tableRow.length !== Math.min(pageSize, total - (page - 1) * pageSize))
        )
          throw new Error('Card page size or total changed')
        const result = cardModel(
          {
            ...actualChart,
            ...response,
            // 续页关闭汇总查询，渲染仍沿用首批已经确认的列配置。
            customAttr: actualChart.customAttr,
            data: normalizeChartData(response.data)
          } as ChartObj,
          total
        )
        const first = mobileTable.value
        // 后续页只能使用与首批相同的可见字段，不混合不同的授权结果。
        if (
          !first ||
          result.mode === 'table' ||
          !isEqual(result.dimensions, first.dimensions) ||
          !isEqual(result.measures, first.measures)
        )
          throw new Error('Card columns changed')
        return result.rows
      } finally {
        next.finish()
      }
    }
  })
}

// PC 移动布局设计器只切换展示，继续使用当前授权结果和已挂载的 S2。
watch(
  () => canvasStyleData.value.mobileSetting?.metricCards,
  () => {
    if (!actualChart || !mobileTable.value) return
    updateMobileTable()
    // 在普通表格翻页后开启指标卡时，先回到首批，避免重复计入当前页。
    if (cardMode.value && state.pageInfo.currentPage > 1) {
      handleCurrentChange(1)
      return
    }
    // 手机上预览时首屏可能只挂载了卡片，关闭优化时用现有数据恢复表格。
    if (!cardMode.value && !myChart && showPosition.value === 'preview') {
      nextTick(() => {
        if (!chartComponentUnmounted && !cardMode.value && mobileTable.value) debounceRender()
      })
    }
  }
)

watch(
  () => canvasStyleData.value.mobileSetting?.groupTotals?.[view.value.id],
  (group, before) => {
    if (!actualChart || !mobileTable.value || isEqual(group, before)) return
    if (
      showPosition.value === 'preview' &&
      (group?.fieldId !== before?.fieldId || group?.updatedField !== before?.updatedField)
    ) {
      handleCurrentChange(1)
    } else updateMobileTable()
  },
  { deep: true }
)

const renderChart = (viewInfo: Chart, resetPageInfo?: boolean, dataReady = false) => {
  if (!viewInfo) {
    return Promise.resolve()
  }
  handleDefaultVal(viewInfo)
  // view 为引用对象 需要存库 view.data 直接赋值会导致保存不必要的数据
  actualChart = {
    ...defaultsDeep(deepCopy({ ...viewInfo, data: undefined }), cloneDeep(BASE_VIEW_CONFIG)),
    data: deepCopy(chartData.value),
    fontFamily: props.fontFamily
  } as ChartObj

  // 在样式转换前恢复，确保表格按当前下钻层级构造列
  restoreDrillState(actualChart)
  recursionTransObj(customAttrTrans, actualChart.customAttr, scale.value, terminal.value)
  recursionTransObj(customStyleTrans, actualChart.customStyle, scale.value, terminal.value)

  setupPage(actualChart, resetPageInfo)
  updateMobileTable()
  // Mobile report cards have their own DOM and interaction; non-pivot exports
  // use authorized result data. Do not render an invisible S2 canvas as well.
  if (cardMode.value && showPosition.value === 'preview' && !chartRuntime.publishToStore) {
    const version = ++chartRenderVersion
    debounceRender.cancel()
    resolveRenderChart()
    chartRuntime.instance = undefined
    lastRenderedChart = undefined
    lastRenderedPageInfo = undefined
    // A previous asynchronous sheet render must settle before destroying its instance.
    void sheetRenderQueue
      .run(async () => {
        if (chartComponentUnmounted || version !== chartRenderVersion) return
        stopFacetTimer(myChart?.facet)
        myChart?.facet?.cancelScrollFrame()
        myChart?.destroy()
        myChart = null
        sheetRenderPending = false
      })
      .catch(error => console.warn('S2 cleanup failed', error))
    return nextTick()
  }
  // Identical authorized results and presentation can keep the existing sheet.
  // Changed rows use the conservative adapter below; complex tables rebuild.
  if (
    dataReady &&
    myChart?.facet &&
    chartRuntime.instance === myChart &&
    !sheetRenderPending &&
    isEqual(lastRenderedChart, actualChart) &&
    isEqual(lastRenderedPageInfo, state.pageInfo)
  ) {
    return Promise.resolve()
  }
  return new Promise<void>(resolve => {
    renderChartResolvers.push(resolve)
    const version = ++chartRenderVersion
    nextTick(() => {
      if (!chartComponentUnmounted && version === chartRenderVersion) {
        debounceRender()
        // A completed query already provides a stable data snapshot; no extra 500ms wait.
        if (dataReady) debounceRender.flush()
      }
    })
  })
}

const markSvgCellBackground = (cell: S2CellType) => {
  const background = cell.getBackgroundShape()
  const backgroundClass = 'de-s2-cell-background'
  if (!background || background.classList.includes(backgroundClass)) {
    return
  }
  // 仅标记背景，缩放时对齐其边缘，不影响文字、图标和实际边框。
  background.className = [...background.classList, backgroundClass].join(' ')
}

const debounceRender = debounce(() => {
  const version = chartRenderVersion
  const resolvers = renderChartResolvers
  renderChartResolvers = []
  const current = () => !chartComponentUnmounted && version === chartRenderVersion
  return sheetRenderQueue.run(async () => {
    try {
      if (
        !current() ||
        !actualChart ||
        (cardMode.value && showPosition.value === 'preview' && !chartRuntime.publishToStore)
      ) {
        return
      }
      if (
        !sheetRenderPending &&
        myChart?.facet &&
        chartRuntime.instance === myChart &&
        lastRenderedChart &&
        isEqual(lastRenderedPageInfo, state.pageInfo) &&
        canUpdateTableRows(lastRenderedChart, actualChart, isEqual)
      ) {
        const sheet = myChart
        lastRenderedChart = undefined
        sheetRenderPending = true
        try {
          stopFacetTimer(sheet.facet)
          sheet.facet?.cancelScrollFrame()
          sheet.hideTooltip()
          sheet.setDataCfg({ ...sheet.dataCfg, data: handleTableEmptyStrategy(actualChart) }, true)
          await sheet.render()
          if (current() && sheet === myChart) {
            lastRenderedChart = actualChart
            lastRenderedPageInfo = cloneDeep(state.pageInfo)
            initScroll()
          }
          return
        } catch {
          if (!current()) return
          // A failed update falls back to a new sheet with the current data.
        } finally {
          if (sheet === myChart) sheetRenderPending = false
        }
      }
      if (!current()) return
      lastRenderedChart = undefined
      lastRenderedPageInfo = undefined
      const previousSheet = myChart
      chartRuntime.instance = undefined
      if (
        previousSheet &&
        chartRuntime.publishToStore &&
        toRaw(dvMainStore.getViewInstanceInfo(actualChart.id)) === toRaw(previousSheet)
      )
        dvMainStore.setViewInstanceInfo(actualChart.id, undefined)
      stopFacetTimer(previousSheet?.facet)
      previousSheet?.facet?.cancelScrollFrame()
      previousSheet?.destroy()
      previousSheet?.getCanvasElement()?.remove()
      myChart = null
      const chartView = chartViewManager.getChartView(
        actualChart.render,
        actualChart.type
      ) as S2ChartView<any>
      myChart = chartView.drawChart({
        container: containerId,
        chart: toRaw(actualChart),
        chartObj: myChart,
        pageInfo: state.pageInfo,
        action,
        resizeAction,
        touchAction
      })
      if (useSvgCrispBackground.value && myChart) {
        const sheet = myChart
        const createMergedCell = sheet.options.mergedCell
        if (createMergedCell) {
          // S2 批量创建合并格不触发单元格渲染事件，需在创建时标记背景。
          sheet.setOptions({
            mergedCell: (spreadsheet, cells, meta) => {
              const cell = createMergedCell(spreadsheet, cells, meta)
              markSvgCellBackground(cell)
              return cell
            }
          })
        }
        // 普通数据格使用独立的批量渲染事件，滚动后新生成的背景也需要标记。
        const markDataCellBackgrounds = () => {
          sheet.facet.getDataCells().forEach(markSvgCellBackground)
        }
        sheet.on(S2Event.LAYOUT_CELL_RENDER, markSvgCellBackground)
        sheet.on(S2Event.LAYOUT_AFTER_REAL_DATA_CELL_RENDER, markDataCellBackgrounds)
      }
      const sheet = myChart
      const renderedChart = actualChart
      const renderedPage = cloneDeep(state.pageInfo)
      sheetRenderPending = true
      try {
        await sheet?.render()
        if (current() && sheet && sheet === myChart) {
          chartRuntime.instance = sheet
          if (chartRuntime.publishToStore) dvMainStore.setViewInstanceInfo(renderedChart.id, sheet)
          lastRenderedChart = renderedChart
          lastRenderedPageInfo = renderedPage
          if (!cardMode.value) initScroll()
        }
      } catch (error) {
        if (current()) console.warn('S2 render failed', error)
      } finally {
        if (sheet === myChart) sheetRenderPending = false
      }
    } catch (error) {
      if (current()) console.warn('S2 render failed', error)
    } finally {
      resolvers.forEach(resolve => resolve())
    }
  })
}, 500)

const setupPage = (chart: ChartObj, resetPageInfo?: boolean) => {
  const customAttr = chart.customAttr
  if (!PAGE_CHARTS.includes(chart.type) || customAttr.basicStyle.tablePageMode !== 'page') {
    state.showPage = false
    return
  }
  const pageInfo = state.pageInfo
  state.pageStyle = customAttr.basicStyle.tablePageStyle
  if (state.pageStyle !== 'general') {
    pageInfo.pageSize = customAttr.basicStyle.tablePageSize ?? 20
  }
  if (
    state.countPending ||
    state.summaryFailed ||
    state.totalItems > state.pageInfo.pageSize ||
    state.pageStyle === 'general'
  ) {
    pageInfo.total = state.totalItems
    state.showPage = true
  } else {
    state.showPage = false
  }
  if (resetPageInfo) {
    state.pageInfo.currentPage = 1
  }
  chartRuntime.pageInfo = state.pageInfo
  if (chartRuntime.publishToStore) dvMainStore.setViewPageInfo(chart.id, state.pageInfo)
}

const mouseMove = () => {
  if (scrollTimer) {
    clearTimeout(scrollTimer)
  }
  stopFacetTimer(myChart?.facet)
}

const mouseLeave = (event: MouseEvent) => {
  // 移入表格浮层时继续保留菜单，并保持自动滚动暂停
  if (
    event.relatedTarget instanceof Node &&
    myChart?.tooltip?.container?.contains(event.relatedTarget)
  ) {
    return
  }
  const interaction = myChart?.interaction
  // 定位高亮独立于 tooltip，离开时取消延迟聚焦并仅清除悬浮态，保留点击选中态
  interaction?.clearHoverTimer()
  if (interaction?.isHoverState() || interaction?.isHoverFocusState()) {
    interaction.clearState()
  }
  // S2 在 CSS 缩放下可能无法通过 canvas mouseout 隐藏 tooltip
  myChart?.hideTooltip()
  initScroll()
}

let scrollTimer: ReturnType<typeof setTimeout> | null = null
const initScroll = () => {
  if (mobileTable.value?.mode === 'table' && PAGE_CHARTS.includes(view.value.type)) {
    // S2 按当页实际行高计算，包含多层表头、冻结汇总行和边框。
    sheetHeight.value = Math.ceil(myChart?.facet?.getContentHeight() || 0)
  }
  if (scrollTimer) {
    clearTimeout(scrollTimer)
  }
  scrollTimer = setTimeout(() => {
    const senior = actualChart?.senior
    if (
      myChart &&
      senior?.scrollCfg?.open &&
      chartData.value.tableRow?.length &&
      PAGE_CHARTS.includes(props.view.type) &&
      !state.showPage
    ) {
      // 停止可能正在执行的滚动动画
      stopFacetTimer(myChart.facet)

      const containerDom = document.getElementById(containerId)
      if (!containerDom || !containerDom.offsetHeight) {
        return
      }

      // 获取 S2 真实的最大可滚动垂直偏移量
      const maxScrollY =
        (myChart.facet as any)?.getAdjustedScrollOffset?.({ scrollY: 99999999 })?.scrollY ?? 0

      // 内容未超出视口，无需滚动
      if (maxScrollY <= 0) {
        return
      }

      // 当前已滚动的距离
      let scrolledOffset =
        (myChart.facet as any)?.getScrollOffset?.()?.scrollY ?? myChart.store.get('scrollY') ?? 0

      // 触底判断（允许 2px 容差）：如果已到底部，重置回到顶部并等待下一次循环
      if (scrolledOffset >= maxScrollY - 2) {
        myChart.facet?.scrollImmediately?.({ offsetY: { value: 0 } })
        myChart.store.set('scrollY', 0)
        // 回到顶部后，延时开启下一次从头滚动
        initScroll()
        return
      }

      // 计算剩余需要滚动的距离
      const remainingOffset = maxScrollY - scrolledOffset
      // 计算每行平均高度以估算剩余行数和滚动时长
      const totalRendererHeight = (myChart.facet as any)?.getRendererHeight?.() || maxScrollY
      const totalRowCount = chartData.value.tableRow.length
      const avgRowHeight = totalRowCount > 0 ? totalRendererHeight / totalRowCount : 36
      const remainRows = remainingOffset / avgRowHeight

      const scrollRow = senior.scrollCfg.row || 1
      const scrollInterval = senior.scrollCfg.interval || 2000
      const duration = Math.max(200, (remainRows / scrollRow) * scrollInterval)

      // 平滑滚动到底部，并在滚动结束时回调触发 initScroll 进行触底重置
      myChart.facet.scrollWithAnimation(
        { offsetY: { value: maxScrollY, animate: false } },
        duration,
        initScroll
      )
    }
  }, 1500)
}

const showPage = computed(() => {
  if (cardMode.value || !PAGE_CHARTS.includes(view.value.type)) {
    return false
  }
  return state.showPage
})

const handleCurrentChange = pageNum => {
  if (state.countPending) return
  const extReq = { ...chartExtRequest.value, goPage: pageNum }
  const chart = { ...view.value, chartExtRequest: extReq }
  calcData(chart, null, false, true)
}

const handlePageSizeChange = pageSize => {
  if (state.countPending) return
  if (state.pageStyle === 'general') {
    state.currentPageSize = pageSize
    emitter.emit('set-page-size', pageSize)
  }
  const extReq = { ...chartExtRequest.value, pageSize: pageSize }
  const chart = { ...view.value, chartExtRequest: extReq }
  calcData(chart, null, false, true)
}

const pointClickTrans = () => {
  if (embeddedCallBack.value === 'yes') {
    trackClick('pointClick')
  }
}

const touchAction = callback => {
  if (!trackMenu.value.length) {
    callback?.()
  }
}

const action = param => {
  state.pointParam = param
  state.curActionId = param.data.name
  state.curTrackMenu = trackMenuCalc(state.curActionId)
  // 点击
  pointClickTrans()
  // 下钻 联动 跳转
  if (trackMenu.value.length < 2) {
    if (view.value.drillFields.length > 0 && trackMenu.value.length === 0) {
      // 存在下钻时，只有点击当前下钻层级的字段才提示已到最后一层，点击其他字段不提示
      const currentDrillField = view.value.drillFields[drillLength.value]
      if (currentDrillField?.id !== state.curActionId) {
        return
      }
      ElMessage.error(t('chart.last_layer'))
      return
    }
    // 只有一个事件直接调用
    trackClick(trackMenu.value[0])
  } else {
    let pointX = param.x
    let pointY = param.y
    if (!isDashboard() && showPosition.value === 'canvas') {
      pointX = pointX / dvMainStore.canvasStyleData.tScale
      pointY = pointY / dvMainStore.canvasStyleData.tScale
    }
    // 图表关联多个事件
    const barStyleTemp = {
      left: pointX - 50,
      top: pointY + 10
    }
    trackBarStyleCheck(props.element, barStyleTemp, props.scale, trackMenu.value.length)
    if (dataVMobile) {
      state.trackBarStyle.left = barStyleTemp.left + 40 + 'px'
      state.trackBarStyle.top = barStyleTemp.top + 70 + 'px'
    } else {
      state.trackBarStyle.left = barStyleTemp.left + 'px'
      state.trackBarStyle.top = barStyleTemp.top + 'px'
    }

    viewTrack.value.trackButtonClick(view.value.id)
  }
}
const appStore = useAppStoreWithOut()

const trackClick = trackAction => {
  const param = state.pointParam
  if (!param?.data?.dimensionList) {
    return
  }
  const linkageParam = {
    option: 'linkage',
    name: state.pointParam.data.name,
    viewId: view.value.id,
    dimensionList: state.pointParam.data.dimensionList,
    quotaList: state.pointParam.data.quotaList
  }
  // 明细表联动使用点击列的原始值，汇总表点击指标时仍按该行维度联动。
  if (['table-info', 'table-normal'].includes(view.value.type)) {
    linkageParam.quotaList = []
    const clickedFieldId = param.data.name
    const dimensionIds = []
    const quotaIds = []
    view.value.xAxis.forEach(xd => {
      if (xd.groupType === 'd') {
        dimensionIds.push(xd.id)
      } else {
        quotaIds.push(xd.id)
      }
    })
    view.value.yAxis.forEach(xd => {
      if (xd.groupType === 'd') {
        dimensionIds.push(xd.id)
      } else {
        quotaIds.push(xd.id)
      }
    })
    if (
      dimensionIds.includes(clickedFieldId) ||
      (view.value.type === 'table-info' && quotaIds.includes(clickedFieldId))
    ) {
      linkageParam.dimensionList = linkageParam.dimensionList.filter(
        dimension => dimension.id === clickedFieldId
      )
    } else if (quotaIds.includes(clickedFieldId)) {
      linkageParam.dimensionList = linkageParam.dimensionList.filter(dimension =>
        dimensionIds.includes(dimension.id)
      )
    }
  }
  const jumpParam = {
    option: 'jump',
    name: state.pointParam.data.name,
    viewId: view.value.id,
    dimensionList: state.pointParam.data.dimensionList,
    quotaList: state.pointParam.data.quotaList,
    sourceType: state.pointParam.data.sourceType
  }

  const clickParams = {
    option: 'pointClick',
    name: state.pointParam.data.name,
    viewId: view.value.id,
    dimensionList: state.pointParam.data.dimensionList,
    quotaList: state.pointParam.data.quotaList
  }

  switch (trackAction) {
    case 'pointClick':
      emit('onPointClick', clickParams)
      break
    case 'linkageAndDrill':
      dvMainStore.addViewTrackFilter(linkageParam, chartRuntime.data)
      emit('onChartClick', param)
      break
    case 'drill':
      emit('onChartClick', param)
      break
    case 'linkage':
      dvMainStore.addViewTrackFilter(linkageParam, chartRuntime.data)
      break
    case 'jump':
      if (mobileInPc.value && !inMobile.value) return
      emit('onJumpClick', jumpParam)
      break
    case 'enlarge':
      if (PAGE_CHARTS.includes(view.value.type)) {
        param.data.dimensionList?.forEach(d => {
          if (d.id === state.curActionId) {
            state.imgSrc = tableImageUrl(d.value) || TABLE_IMAGE_PLACEHOLDER
            state.imgEnlarge = true
          }
        })
      }
      break
    default:
      break
  }
}

const trackMenu = computed(() => {
  if (['table-info', 'table-normal'].includes(view.value.type) && state.curActionId) {
    return trackMenuCalc(state.curActionId)
  } else {
    return trackMenuCmp.value
  }
})

const trackMenuCmp = computed(() => {
  let trackMenuInfo = []
  if (showPosition.value === 'viewDialog') {
    return trackMenuInfo
  }
  let linkageCount = 0
  let jumpCount = 0
  chartData.value?.fields?.forEach(item => {
    const sourceInfo = view.value.id + '#' + item.id
    if (nowPanelTrackInfo.value[sourceInfo]) {
      linkageCount++
    }
    if (nowPanelJumpInfo.value[sourceInfo]) {
      jumpCount++
    }
  })
  jumpCount &&
    view.value?.jumpActive &&
    (!mobileInPc.value || inMobile.value) &&
    trackMenuInfo.push('jump')
  linkageCount && view.value?.linkageActive && trackMenuInfo.push('linkage')
  view.value.drillFields.length && trackMenuInfo.push('drill')
  // 如果同时配置jump linkage drill 切配置联动时同时下钻 在实际只显示两个 '跳转' '联动和下钻'
  if (trackMenuInfo.length === 3 && props.element.actionSelection.linkageActive === 'auto') {
    trackMenuInfo = ['jump', 'linkageAndDrill']
  } else if (
    trackMenuInfo.length === 2 &&
    props.element.actionSelection.linkageActive === 'auto' &&
    !trackMenuInfo.includes('jump')
  ) {
    trackMenuInfo = ['linkageAndDrill']
  }
  return trackMenuInfo
})

const trackMenuCalc = itemId => {
  let trackMenuInfo = []
  if (showPosition.value === 'viewDialog') {
    return trackMenuInfo
  }
  let linkageCount = 0
  let jumpCount = 0
  let drillCount = 0
  const sourceInfo = view.value.id + '#' + itemId
  if (nowPanelTrackInfo.value[sourceInfo]) {
    linkageCount++
  }
  if (nowPanelJumpInfo.value[sourceInfo]) {
    jumpCount++
  }
  jumpCount &&
    view.value?.jumpActive &&
    (!mobileInPc.value || inMobile.value) &&
    trackMenuInfo.push('jump')
  linkageCount && view.value?.linkageActive && trackMenuInfo.push('linkage')
  // 判断是否有下钻 同时判断下钻到第几层
  if (view.value.drillFields.length && view.value.drillFields[drillLength.value].id === itemId) {
    drillCount++
  }
  drillCount && trackMenuInfo.push('drill')
  // 如果同时配置jump linkage drill 切配置联动时同时下钻 在实际只显示两个 '跳转' '联动和下钻'
  if (trackMenuInfo.length === 3 && props.element.actionSelection.linkageActive === 'auto') {
    trackMenuInfo = ['jump', 'linkageAndDrill']
  } else if (
    trackMenuInfo.length === 2 &&
    props.element.actionSelection.linkageActive === 'auto' &&
    !trackMenuInfo.includes('jump')
  ) {
    trackMenuInfo = ['linkageAndDrill']
  }
  // URL 下钻字段也提供放大选项，与已有动作共同触发浮窗选择。
  if (PAGE_CHARTS.includes(view.value.type)) {
    const fields = [...(view.value.xAxis ?? []), ...(view.value.drillFields ?? [])]
    const isImageField = fields.some(field => field.id === itemId && field.deType === 7)
    // 按当前点击单元格的值判断，空 URL 不提供放大入口。
    const imageValue = state.pointParam?.data?.dimensionList?.find(
      item => item.id === itemId
    )?.value
    if (isImageField && typeof imageValue === 'string' && imageValue.trim()) {
      trackMenuInfo.push('enlarge')
    }
  }
  return trackMenuInfo
}

const resizeAction = resizeColumn => {
  // 从头开始滚动
  if (stopFacetTimer(myChart?.facet)) {
    nextTick(initScroll)
  }
  if (showPosition.value !== 'canvas') {
    return
  }
  const fieldId: string = resizeColumn.info.meta.field
  const { basicStyle } = view.value.customAttr
  const containerWidth = document.getElementById(containerId).offsetWidth
  const column = basicStyle.tableFieldWidth?.find(i => i.fieldId === fieldId)
  let tableWidth: ChartBasicStyle['tableFieldWidth']
  const width = parseFloat(((resizeColumn.info.resizedWidth / containerWidth) * 100).toFixed(2))
  if (column) {
    column.width = width
    tableWidth = [...basicStyle.tableFieldWidth]
  } else {
    const tmp = { fieldId, width }
    tableWidth = basicStyle.tableFieldWidth?.length ? [...basicStyle.tableFieldWidth, tmp] : [tmp]
  }
  emitter.emit('set-table-column-width', tableWidth)
}
defineExpose({
  invalidateQuery,
  calcData,
  renderChart,
  renderChartFromDialog,
  trackMenu
})

let timer
let resizeGeneration = 0
const resize = (width, height) => {
  const resizeVersion = ++resizeGeneration
  if (timer) {
    clearTimeout(timer)
    timer = null
  }
  // 全屏切换会将原编辑画布短暂隐藏，零尺寸不能写入 S2 实例
  if (
    chartComponentUnmounted ||
    (cardMode.value && showPosition.value === 'preview' && !chartRuntime.publishToStore) ||
    width <= 1 ||
    height <= 1
  ) {
    return
  }
  timer = setTimeout(() => {
    timer = null
    if (
      chartComponentUnmounted ||
      (cardMode.value && showPosition.value === 'preview' && !chartRuntime.publishToStore)
    ) {
      return
    }
    const version = chartRenderVersion
    void sheetRenderQueue
      .run(async () => {
        if (
          chartComponentUnmounted ||
          version !== chartRenderVersion ||
          resizeVersion !== resizeGeneration ||
          (cardMode.value && showPosition.value === 'preview' && !chartRuntime.publishToStore)
        ) {
          return
        }
        const sheet = myChart
        if (!sheet?.facet) {
          debounceRender()
          return
        }
        sheetRenderPending = true
        try {
          stopFacetTimer(sheet.facet)
          sheet.changeSheetSize(width, height)
          await sheet.render()
          if (
            chartComponentUnmounted ||
            version !== chartRenderVersion ||
            resizeVersion !== resizeGeneration ||
            sheet !== myChart
          )
            return
          chartRuntime.instance = sheet
          if (chartRuntime.publishToStore) dvMainStore.setViewInstanceInfo(actualChart.id, sheet)
          initScroll()
        } finally {
          if (sheet === myChart) sheetRenderPending = false
        }
      })
      .catch(error => {
        if (!chartComponentUnmounted && version === chartRenderVersion)
          console.warn('S2 resize failed', error)
      })
  }, 500)
}
const preSize = [0, 0]
const TOLERANCE = 1
let resizeObserver: ResizeObserver
onMounted(() => {
  resizeObserver = new ResizeObserver(([entry] = []) => {
    const [size] = entry.borderBoxSize || []
    // 拖动的时候宽高重新计算，误差范围内不重绘，误差先设置为1
    if (!(preSize[0] || preSize[1])) {
      preSize[0] = size.inlineSize
      preSize[1] = size.blockSize
    }
    const widthOffset = Math.abs(size.inlineSize - preSize[0])
    const heightOffset = Math.abs(size.blockSize - preSize[1])
    if (widthOffset < TOLERANCE && heightOffset < TOLERANCE) {
      return
    }
    preSize[0] = size.inlineSize
    preSize[1] = size.blockSize
    resize(size.inlineSize, Math.round(size.blockSize))
  })

  resizeObserver.observe(document.getElementById(containerId))
})
onBeforeUnmount(() => {
  try {
    chartComponentUnmounted = true
    invalidateQuery()
    timer && clearTimeout(timer)
    scrollTimer && clearTimeout(scrollTimer)
    debounceRender.cancel()
    resolveRenderChart()
    const sheet = myChart
    myChart = null
    chartRuntime.instance = undefined
    if (
      sheet &&
      actualChart &&
      chartRuntime.publishToStore &&
      toRaw(dvMainStore.getViewInstanceInfo(actualChart.id)) === toRaw(sheet)
    )
      dvMainStore.setViewInstanceInfo(actualChart.id, undefined)
    resizeObserver?.disconnect()
    // Do not destroy the sheet while its asynchronous render or resize is in
    // progress. Detach it immediately, then serialize physical cleanup.
    void sheetRenderQueue
      .run(async () => {
        stopFacetTimer(sheet?.facet)
        sheet?.facet?.cancelScrollFrame()
        sheet?.destroy()
      })
      .catch(error => console.warn('S2 unmount cleanup failed', error))
  } catch (e) {
    console.warn(e)
  }
})

const autoStyle = computed(() => {
  const adaptorScale =
    (scale.value * (canvasStyleData.value.component.seniorStyleSetting?.pagerSize || 14)) / 14
  if (isISOMobile()) {
    return {
      height: 20 * adaptorScale + 8 + 'px',
      width: 100 / adaptorScale + '%!important',
      left: 50 * (1 - 1 / adaptorScale) + '%', // 放大余量 除以 2
      transform: 'scale(' + adaptorScale + ') translateZ(0)'
    } as CSSProperties
  } else {
    return { zoom: adaptorScale }
  }
})

const autoHeightStyle = computed(() => {
  return {
    height: 20 * scale.value + 8 + 'px'
  }
})

const tabStyle = computed(() => [
  { '--de-pager-color': canvasStyleData.value.component.seniorStyleSetting?.pagerColor }
])

const tablePageClass = computed(() => {
  // 大屏分页器始终保持透明背景，不能由字体颜色决定。
  if (!isDashboard()) {
    return 'table-page-info_dark'
  }
  return (
    ['#ffffff', '#ffffffff', '#a6a6a6ff'].includes(
      canvasStyleData.value.component.seniorStyleSetting?.pagerColor.toLowerCase()
    ) && 'table-page-info_dark'
  )
})
</script>

<template>
  <div class="canvas-area">
    <view-track-bar
      ref="viewTrack"
      :track-menu="trackMenu"
      :font-family="fontFamily"
      class="track-bar"
      :style="state.trackBarStyle"
      @trackClick="trackClick"
      :is-data-v-mobile="dataVMobile"
      @mousemove="mouseMove"
    />
    <div
      v-if="!isError"
      class="canvas-content"
      :class="{ 's2-svg-crisp-background': useSvgCrispBackground }"
    >
      <div v-if="cardMode" class="mobile-table-cards" @scroll="extendCards">
        <div ref="metricBody" class="mobile-metric-body">
          <div v-if="mobileTable.mode === 'empty'" class="mobile-card-empty" role="status">
            {{ t('data_set.no_data') }}
          </div>
          <template v-else-if="mobileTable.mode === 'ranking-list'">
            <button
              v-for="(row, index) in mobileTable.rows"
              :key="index"
              type="button"
              class="mobile-ranking-card"
              @click="cardClick($event, row, mobileTable.dimensions[0] || mobileTable.rank)"
            >
              <span>{{ formatCardValue(row, mobileTable.rank) }}</span>
              <span class="mobile-ranking-title">{{
                mobileTable.dimensions[0] ? formatCardValue(row, mobileTable.dimensions[0]) : ''
              }}</span>
              <strong>{{ formatCardValue(row, mobileTable.measures[0]) }}</strong>
              <span class="mobile-ranking-track"
                ><span :style="{ width: rankWidth(row, mobileTable.measures[0]) }"
              /></span>
            </button>
          </template>
          <MobileMetricRows
            v-else
            :rows="cardRows"
            :summary="citySummary"
            :table="mobileTable"
            :settings="canvasStyleData.mobileSetting"
            :chart-id="view.id"
            :format-value="formatCardValue"
            @select="cardClick"
          >
            <div
              v-if="moreCards || cardRows.length > 1"
              class="card-progress"
              :aria-busy="loadingCards"
              aria-live="polite"
            >
              <button v-if="cardLoadFailed" type="button" @click="loadCards">
                {{ t('visualization.mobile_cards_retry') }}
              </button>
              <span v-else-if="moreCards" ref="cardTail">
                {{ t('visualization.mobile_cards_loading') }}
              </span>
              <span v-else>{{
                t('visualization.mobile_cards_complete', { count: cardRows.length })
              }}</span>
            </div>
          </MobileMetricRows>
        </div>
      </div>
      <div
        :class="{ 'mobile-table-s2-hidden': cardMode }"
        :aria-hidden="cardMode ? true : undefined"
        ref="sheetContainer"
        :id="containerId"
        style="position: relative; height: 100%"
        @mousemove="mouseMove"
        @mouseleave="mouseLeave"
      ></div>
    </div>
    <el-row :style="autoStyle" v-if="showPage && !isError">
      <div
        class="table-page-info"
        :class="tablePageClass"
        :style="tabStyle"
        @keydown.stop
        @keyup.stop
      >
        <div v-if="state.countPending" style="white-space: nowrap">
          {{ state.countFailed ? '总记录数获取失败' : '正在统计总记录数…' }}
          <el-button v-if="state.countFailed" text type="primary" @click="retryCount?.()"
            >重试</el-button
          >
        </div>
        <el-button
          v-else-if="state.summaryFailed"
          text
          type="primary"
          @click="handleCurrentChange(state.pageInfo.currentPage)"
        >
          {{ t('chart.summary_retry') }}
        </el-button>
        <div v-else style="white-space: nowrap">共{{ state.pageInfo.total }}条</div>
        <el-pagination
          v-if="!state.countPending && state.pageStyle !== 'general'"
          class="table-page-content"
          layout="prev, pager, next"
          v-model:page-size="state.pageInfo.pageSize"
          v-model:current-page="state.pageInfo.currentPage"
          :pager-count="5"
          :total="state.pageInfo.total"
          @update:current-page="handleCurrentChange"
        />
        <el-pagination
          v-else-if="!state.countPending"
          class="table-page-content"
          layout="prev, pager, next, sizes, jumper"
          v-model:page-size="state.pageInfo.pageSize"
          v-model:current-page="state.pageInfo.currentPage"
          :pager-count="5"
          :total="state.pageInfo.total"
          @update:current-page="handleCurrentChange"
          @update:page-size="handlePageSizeChange"
        />
      </div>
    </el-row>
    <chart-error
      v-if="isError"
      :err-msg="errMsg"
      :chart-title="view?.title"
      :query-id="failedId"
      @retry="retryChart?.()"
    />
  </div>
  <!-- 移动端仅通过关闭按钮退出，避免 touchend 打开后补发的 click 误关弹层。 -->
  <el-dialog
    v-model="state.imgEnlarge"
    append-to-body
    class="image-dialog"
    :class="{ 'image-dialog--mobile': mobileImagePreview }"
    :fullscreen="mobileImagePreview"
  >
    <div
      class="enlarge-image"
      @touchstart="mobileImagePreview && $event.stopPropagation()"
      @touchend="mobileImagePreview && $event.stopPropagation()"
    >
      <img
        :src="state.imgSrc"
        referrerpolicy="no-referrer"
        crossorigin="anonymous"
        style="width: 100%; height: 100%; object-fit: contain"
        @error="state.imgSrc = TABLE_IMAGE_PLACEHOLDER"
      />
    </div>
  </el-dialog>
</template>

<style lang="less" scoped>
.canvas-area {
  z-index: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  position: relative;
  width: 100%;
  height: 100%;
  .canvas-content {
    flex: 1;
    width: 100%;
    overflow: hidden;
    position: relative;
  }
}

.mobile-table-s2-hidden {
  position: absolute !important;
  inset: 0;
  visibility: hidden;
  pointer-events: none;
}

// Card content stays within the configured chart area; the original chart
// container remains mounted for resize observation and switching back to S2.
.mobile-table-cards {
  box-sizing: border-box;
  height: 100%;
  overflow: auto;
  padding: 0 env(safe-area-inset-right) 0 env(safe-area-inset-left);
  scrollbar-width: none;
  &::-webkit-scrollbar {
    display: none;
  }
  overflow-wrap: anywhere;
  color: #1f2329;
  container-type: inline-size;
  button {
    text-align: left;
    color: inherit;
    font: inherit;
    cursor: pointer;
  }
  .mobile-metric-body {
    display: flow-root;
  }
  .mobile-card-empty {
    padding: 16px 0;
    text-align: center;
    line-height: 22px;
    color: var(--N600, #646a73);
  }
  .card-progress {
    padding: 6px 0;
    text-align: center;
    font-size: 12px;
    color: #646a73;
    button {
      border: 0;
      background: transparent;
      color: #276aff;
      min-height: 36px;
    }
  }
  .mobile-ranking-card {
    display: grid;
    grid-template-columns: auto minmax(0, 1fr) auto;
    gap: 8px;
    align-items: center;
    width: 100%;
    padding: 10px;
    margin-bottom: 8px;
    border: 1px solid #e7e9ed;
    border-radius: 8px;
    background: white;
  }
  .mobile-ranking-title {
    overflow-wrap: anywhere;
  }
  .mobile-ranking-track {
    grid-column: 2 / -1;
    height: 4px;
    background: #edf0f3;
    border-radius: 2px;
    > span {
      display: block;
      background: #3370ff;
      height: 100%;
      border-radius: inherit;
    }
  }
}
.canvas-content.s2-svg-crisp-background {
  // 仅调整单元格背景的抗锯齿方式，避免 SVG 在大屏缩放时出现拼接细缝。
  :deep(.de-s2-cell-background) {
    shape-rendering: crispEdges;
  }
}

.table-page-info_dark {
  --ed-fill-color-blank: #00000000;
}

.table-page-info {
  --ed-text-color-regular: var(--de-pager-color);
  position: relative;
  padding-left: 4px;
  margin: 4px;
  height: 20px;
  display: flex;
  width: 100%;
  font-size: 14px;
  color: var(--de-pager-color);
  :deep(.table-page-content) {
    button,
    button[disabled] {
      color: var(--de-pager-color);
      background: transparent !important;
    }
    ul li {
      &:not(.is-active) {
        color: var(--de-pager-color);
      }
      background: transparent !important;
    }
  }
}
</style>
<style lang="less">
.image-dialog {
  height: 100%;
  .ed-dialog__body {
    height: calc(100% - 24px);
    width: 100%;
  }
  .show-close {
    padding-bottom: 24px;
  }
}
.enlarge-image {
  display: flex;
  width: 100%;
  height: 100%;
  overflow: hidden;
  flex-direction: row;
  justify-content: center;
}
.image-dialog.image-dialog--mobile {
  height: 100%;
  height: 100dvh;
  margin: 0;
  padding: 0;
  overflow: hidden;
  background: #141414;

  .ed-dialog__header {
    padding: 0;
  }

  .ed-dialog__headerbtn {
    // 覆盖全局弹窗按钮的固定偏移和圆角，避免刘海屏遮挡关闭入口。
    top: calc(8px + env(safe-area-inset-top, 0px)) !important;
    right: calc(8px + env(safe-area-inset-right, 0px));
    z-index: 1;
    width: 44px;
    height: 44px;
    border-radius: 50% !important;
    background: rgba(255, 255, 255, 0.12);

    .ed-dialog__close {
      color: #fff;
    }
  }

  .ed-dialog__body {
    height: 100%;
    padding: 0;
  }

  .enlarge-image {
    // 对称预留关闭按钮和安全区空间，横图、长竖图均保持完整居中。
    box-sizing: border-box;
    padding: calc(60px + env(safe-area-inset-top, 0px)) calc(16px + env(safe-area-inset-right, 0px))
      calc(60px + env(safe-area-inset-bottom, 0px)) calc(16px + env(safe-area-inset-left, 0px));
  }
}
.antv-s2-tooltip-container {
  max-width: 400px;
  min-width: 80px;
}

// 编辑画布会隐藏后代元素的滚动条，提示框需要覆盖这条规则。
.antv-s2-tooltip-container [data-table-tooltip-cell] {
  &::-webkit-scrollbar {
    display: block !important;
    width: 8px !important;
  }

  &::-webkit-scrollbar-thumb {
    background-color: color-mix(in srgb, currentColor 45%, transparent);
    border-radius: 4px;
  }
}
</style>
