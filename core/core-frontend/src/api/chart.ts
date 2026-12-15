import type { QueryRequest } from '@/config/axios/queryScope'
import request from '@/config/axios'
import type { DataEaseError } from '@/config/axios/error'
import { AxiosHeaders, CanceledError } from 'axios'
import { createChartRequestScheduler } from '@/utils/chartRequestScheduler'
import { createChartBatcher, type ChartBatchResponse } from '@/utils/chartBatcher'
import {
  createChartProgressiveTransport,
  type ChartBatchHandle
} from '@/utils/chartProgressiveTransport'
import { observePolicyRevision, policyRuntimeBlocked } from '@/config/axios/policyRuntime'
import { createChartStreamTransport } from '@/utils/chartStreamTransport'
import { chartClock, recordChartTiming } from '@/utils/chartPerformance'
import { copyChartQueryAxes } from '@/utils/chartRequestSnapshot'
import {
  reportTrace,
  chartRequestStarted,
  chartRequestDispatched,
  chartResponseReceived,
  chartResponseDecoded,
  chartMonitorTrace,
  chartMonitorFirst,
  preferDirectFirst
} from '@/utils/reportPerformance'
import { captureAuthScope } from '@/utils/authSessionScope'
import { useCache } from '@/hooks/web/useCache'
import { useEmbedded } from '@/store/modules/embedded'
import { useAppStoreWithOut } from '@/store/modules/app'
import { isLink, isMobile } from '@/utils/utils'
import { originNameHandleWithArr, originNameHandleBackWithArr } from '@/utils/CalculateFields'
import { cloneDeep } from 'lodash-es'
import { Base64 } from 'js-base64'
import { ElMessage } from 'element-plus-secondary'
export interface Field {
  variableName?: string
  id: number | string
  datasourceId: number | string
  datasetTableId: number | string
  datasetGroupId: number | string
  originName: string
  name: string
  dataeaseName: string
  groupType: string
  type: string
  deType: number
  deExtractType: number
  extField: number
  checked: boolean
  fieldShortName: string
  desensitized: boolean
  chartId?: number | string
  agg?: boolean
  params?: unknown[]
}

export interface ComponentInfo {
  id: string
  name: string
  deType: number
  type: string
  datasetId: string
  chartId?: number | string
}

export interface ChartCalcFieldValidationRequest {
  datasetId: string
  chartId: string
  originName: string
  params?: Array<{ id: string; name: string; value: number | string }>
}

export const validateCalcField = async (data: ChartCalcFieldValidationRequest): Promise<void> => {
  const copyData = cloneDeep(data)
  copyData.originName = Base64.encode(copyData.originName)
  const res = await request.post<Promise<IResponse<void>>>({
    url: '/chartData/validateCalcField',
    data: copyData
  })
  // 拦截器会放行图表错误码，公式校验仅将正常响应判定为成功。
  if (res.code !== 0) {
    ElMessage.error(res.msg)
    throw new Error(res.msg)
  }
}

export const getFieldByDQ = async (
  id,
  chartId,
  data
): Promise<{ dimensionList: Field[]; quotaList: Field[] }> => {
  return request.post({ url: `/chart/listByDQ/${id}/${chartId}`, data: data }).then(res => {
    originNameHandleBackWithArr(res?.data, ['dimensionList', 'quotaList'])
    return res?.data
  })
}

export const copyChartField = async (id, chartId): Promise<IResponse> => {
  return request.post({ url: `/chart/copyField/${id}/${chartId}`, data: {} }).then(res => {
    return res?.data
  })
}

export const deleteChartField = async (id): Promise<IResponse> => {
  return request.post({ url: `/chart/deleteField/${id}`, data: {} }).then(res => {
    return res?.data
  })
}

// 通过图表对象获取数据
const chartRequests = createChartRequestScheduler(() => (isMobile() ? 4 : 6))
// A fork shares the page request's signal, including retries. A fresh query has a new one.
const directCounts = new WeakSet<AbortSignal>()
const streamCharts = createChartStreamTransport(async (items, signal) => {
  const response = await request.post({
    url: '/chartData/getData/batch/stream',
    data: items,
    adapter: 'fetch',
    responseType: 'stream',
    signal,
    headers: { Accept: 'application/x-ndjson' }
  })
  return response.data
}, observePolicyRevision)

const chartBatcher = createChartBatcher({
  batchSize: () =>
    isMobile() ? 2 : useAppStoreWithOut().communityCapabilities.chartQueryStream === true ? 8 : 4,
  inFlightLimit: () => (isMobile() ? 4 : 8),
  nextId: () =>
    Array.from(crypto.getRandomValues(new Uint8Array(16)), value =>
      value.toString(16).padStart(2, '0')
    ).join(''),
  send: async items => {
    const response = await request.post({
      url: '/chartData/getData/batch',
      data: items
    })
    return response.data as ChartBatchResponse
  },
  progressiveEnabled: () =>
    useAppStoreWithOut().communityCapabilities.chartQueryProgressive === true,
  progressive: async (items, publish, current, sameSession) => {
    if (
      !isMobile() &&
      useAppStoreWithOut().communityCapabilities.chartQueryStream === true &&
      typeof ReadableStream !== 'undefined' &&
      typeof fetch === 'function'
    ) {
      const result = await streamCharts(items, publish, current)
      if (result.available) return result
    }
    return createChartProgressiveTransport({
      start: async items => {
        const response = await request.post({
          url: '/chartData/getData/batch/start',
          params: { waitMs: 900 },
          data: items
        })
        return response.data as ChartBatchHandle
      },
      poll: async batchId => {
        const response = await request.post({
          url: '/chartData/getData/batch/poll',
          data: { batchId }
        })
        return response.data as ChartBatchHandle
      },
      close: batchId =>
        request.post({
          url: '/chartData/getData/batch/close',
          data: { batchId },
          handleErrorLocally: true
        })
    })(items, publish, current, sameSession)
  },
  cancel: requestId =>
    request.post({
      url: '/community/query-policy/cancel?requestId=' + encodeURIComponent(requestId),
      handleErrorLocally: true
    })
})

export const getData = async (
  data,
  queryRequest?: QueryRequest,
  schedule = false,
  prepared = false
): Promise<
  Partial<IResponse> &
    Partial<Pick<Chart, 'render' | 'type' | 'totalItems' | 'drill' | 'drillFilters'>> & {
      totalPage?: number
      paginationCountPending?: boolean
      chartExtRequest?: { linkageFilters?: unknown[] }
    }
> => {
  // Never retain result rows in request snapshots or mutate the caller's chart.
  const query = { ...data }
  delete query.data
  // Native renderers pass a private JSON snapshot; other callers retain defensive copying.
  const copyData = prepared ? query : cloneDeep(query)
  const monitorId = copyData.monitorQueryId
  chartRequestStarted(monitorId)
  delete copyData.monitorTraceId
  delete copyData.monitorServerMs
  const trace = chartMonitorTrace(monitorId) || reportTrace(copyData.sceneId)
  if (trace && !isLink()) copyData.monitorTraceId = trace
  const fields = [
    'xAxis',
    'xAxisExt',
    'yAxis',
    'yAxisExt',
    'extBubble',
    'extLabel',
    'extStack',
    'extTooltip',
    'extColor'
  ]
  if (prepared) copyChartQueryAxes(copyData, fields)
  // K线图查询时先按横轴降序取最新数据，渲染阶段再恢复升序
  if (copyData.type === 'stock-line' && copyData.xAxis?.length) {
    copyData.xAxis[0].sort = 'desc'
  }
  const dataFields = ['fields', 'sourceFields']
  originNameHandleWithArr(copyData, fields)
  let chartError: DataEaseError | undefined
  const execute = () => {
    chartRequestDispatched(monitorId)
    return request
      .post({
        url: '/chartData/getData',
        data: copyData,
        queryRequest,
        handleErrorLocally: (error: DataEaseError) => {
          const headers = AxiosHeaders.from(error.response?.headers)
          const reason = headers.get('X-DE-Error-Reason') || error.category
          // 此处只处理 /chartData/getData 的错误响应，40001/50002 在图表内展示
          // 错误码不代表具体根因，认证、资源权限标记及其他错误保留全局处理
          if (
            !error.response ||
            (error.code !== 40001 && error.code !== 50002) ||
            error.httpStatus === 401 ||
            headers.has('DE-GATEWAY-FLAG') ||
            headers.has('DE-FORBIDDEN-FLAG') ||
            (reason && reason !== 'INTERNAL') ||
            error.messageKey === 'i18n_error_key_changed' ||
            error.message.includes('rsa info has been changed')
          ) {
            return false
          }
          chartError = error
          return true
        }
      })
      .catch(error => {
        if (!chartError || error !== chartError) throw error
        // 复用图表已有的非零业务码展示分支，兼容非 2xx 错误响应
        return { code: chartError.code, msg: chartError.message }
      })
  }
  const decode = res => {
    chartResponseReceived(
      monitorId,
      res?.data?.monitorQueryId,
      res?.code === 0,
      res?.data?.monitorServerMs
    )
    if (res?.data && typeof res.data === 'object') {
      delete res.data.monitorQueryId
      delete res.data.monitorServerMs
    }
    if (res.code === 0) {
      originNameHandleBackWithArr(res?.data, fields)
      // 动态计算字段在数据中，也需要转码
      originNameHandleWithArr(res?.data?.data, dataFields)
      originNameHandleBackWithArr(res?.data?.data, dataFields)
      originNameHandleBackWithArr(res?.data?.data?.left, ['fields'])
      originNameHandleBackWithArr(res?.data?.data?.right, ['fields'])
      return res?.data
    } else {
      originNameHandleBackWithArr(res, fields)
      originNameHandleBackWithArr(res?.data, dataFields)
      originNameHandleBackWithArr(res?.data?.left, ['fields'])
      originNameHandleBackWithArr(res?.data?.right, ['fields'])
      return res
    }
  }
  const decoded = res => {
    const value = decode(res)
    chartResponseDecoded(monitorId)
    return value
  }
  const started = chartClock()
  try {
    if (!schedule || !queryRequest) return decoded(await execute())
    const { wsCache } = useCache()
    const embedded = useEmbedded()
    // Special access modes retain the existing direct request path.
    const localSession = () =>
      !isLink() &&
      !embedded.token &&
      !embedded.baseUrl &&
      !wsCache.get('user.proxyInfo')?.proxy &&
      !!wsCache.get('user.token') &&
      !wsCache.get('app.desktop')
    if (!localSession()) return decoded(await execute())
    const sameSession = captureAuthScope()
    const route = window.location.hash
    const current = () =>
      queryRequest.isCurrent() &&
      sameSession() &&
      localSession() &&
      route === window.location.hash &&
      !policyRuntimeBlocked()
    const single = () =>
      chartRequests.run(queryRequest.signal, () => {
        if (!current()) throw new CanceledError('Obsolete queued chart query')
        recordChartTiming('request-queue', copyData.id, started)
        return execute()
      })
    const positiveId = (id: unknown) => /^[1-9][0-9]{0,18}$/.test(String(id))
    const capabilities = useAppStoreWithOut().communityCapabilities
    const ordinary =
      positiveId(copyData.id) &&
      positiveId(copyData.sceneId) &&
      positiveId(copyData.tableId) &&
      !copyData.isPlugin &&
      !copyData.isExcelExport &&
      String(copyData.dataFrom).toLowerCase() !== 'template'
    const directFirst =
      ordinary &&
      capabilities.chartQueryProgressive === true &&
      capabilities.chartQueryStream !== true &&
      preferDirectFirst(monitorId, copyData.sceneId, copyData.id) &&
      !isMobile()
    if (
      directFirst &&
      copyData.type === 'table-normal' &&
      copyData.paginationCountMode === 'defer'
    ) {
      copyData.paginationCountMode = 'defer-first'
      directCounts.add(queryRequest.signal)
    }
    const directCount =
      copyData.paginationCountMode === 'only' &&
      queryRequest.purpose === 'chart-page-count' &&
      directCounts.has(queryRequest.signal)
    const batchable =
      capabilities.chartQueryBatch === true && ordinary && !directFirst && !directCount
    const response = batchable
      ? await chartBatcher.run(
          copyData,
          queryRequest,
          route,
          current,
          sameSession,
          single,
          () => chartRequestDispatched(monitorId),
          chartMonitorFirst(monitorId)
        )
      : await single()
    if (!current()) throw new CanceledError('Obsolete chart response')
    return decoded(response)
  } catch (error) {
    chartResponseReceived(monitorId, undefined, false)
    throw error
  } finally {
    recordChartTiming('request-to-decoded-response', copyData.id, started)
    queryRequest?.finish()
  }
}

export const innerExportDetails = async (data): Promise<IResponse> => {
  return request.post({
    url: '/chartData/innerExportDetails',
    method: 'post',
    data: data,
    loading: true,
    responseType: 'blob'
  })
}

export const innerExportDataSetDetails = async (data): Promise<IResponse> => {
  return request.post({
    url: '/chartData/innerExportDataSetDetails',
    method: 'post',
    data: data,
    loading: true,
    responseType: 'blob'
  })
}

// 通过图表id获取数据
export const getChart = async (id): Promise<IResponse> => {
  return request.post({ url: `/chart/getChart/${id}`, data: {} }).then(res => {
    return res?.data
  })
}

// 获取单个字段枚举值
export const getFieldData = async ({ fieldId, fieldType, data }): Promise<IResponse> => {
  const query = { ...data }
  delete query.data
  return request
    .post({ url: `/chartData/getFieldData/${fieldId}/${fieldType}`, data: query })
    .then(res => {
      return res
    })
}

// 获取下钻字段枚举值
export const getDrillFieldData = async ({ fieldId, data }): Promise<IResponse> => {
  const query = { ...data }
  delete query.data
  return request.post({ url: `/chartData/getDrillFieldData/${fieldId}`, data: query }).then(res => {
    return res
  })
}

export const checkSameDataSet = async (viewIdSource, viewIdTarget) =>
  request.get({ url: '/chart/checkSameDataSet/' + viewIdSource + '/' + viewIdTarget })
