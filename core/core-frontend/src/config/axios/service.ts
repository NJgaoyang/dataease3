import { reloadPage } from '@/utils/pageReload'
import { embeddedErrorMessage } from './embeddedError'
import {
  isCanvasPublicationAck,
  observePolicyRevision,
  observeCanvasPublication,
  policyRuntimeBlocked
} from './policyRuntime'
import { registerPolicyService } from './policyService'
import axios, {
  AxiosInstance,
  AxiosRequestHeaders,
  InternalAxiosRequestConfig,
  AxiosResponse,
  AxiosError,
  AxiosRequestConfig,
  AxiosHeaders
} from 'axios'
import { tryShowLoading, tryHideLoading } from '@/utils/loading'
import { isErrorToastRecentlyShown, markErrorToastShown } from '@/utils/errorToastDedupe'
import qs from 'qs'
import { usePermissionStoreWithOut } from '@/store/modules/permission'
import { useUserStoreWithOut } from '@/store/modules/user'
import { useEmbedded } from '@/store/modules/embedded'
import { useLinkStoreWithOut } from '@/store/modules/link'
import { config } from './config'
import { configHandler } from './refresh'
import { isMobileClient, getLocale, isLink } from '@/utils/utils'
import { requestLanguageTag } from '@/utils/locale'
import { useI18n } from '@/hooks/web/useI18n'
// 注意：不得在模块顶层 const { t } = useI18n() —— 本模块求值早于 setupI18n，
// 顶层捕获会永久得到降级透传 t（永远返回 key）。必须在函数体内实时调用 useI18n()。
import { useRequestStoreWithOut } from '@/store/modules/request'
import { clearCache } from '@/utils/cacheUtil'
import { isMobileReportRoute, recoverMobileReportSession } from '@/utils/miniProgramNavigation'
import { securityConfig } from './hmac'
import { getHmacFailure } from './hmacError'
import { getHmacMessage } from './hmacMessage'
import { DataEaseError, errorBody, toDataEaseError, markErrorContractResponse } from './error'

type AxiosErrorWidthLoading<T> = T & {
  config: {
    loading?: boolean
    handleErrorLocally?: boolean | ((error: DataEaseError) => boolean)
    queryRequest?: QueryRequest
    releaseCancellation?: () => void
    loadingPath?: string
  }
}

type InternalAxiosRequestConfigWidthLoading<T> = T & {
  loading?: boolean
  queryRequest?: QueryRequest
  releaseCancellation?: () => void
  shareRoute?: string | null
  loadingPath?: string
}

import { ElMessage, ElMessageBox } from 'element-plus-secondary'
import router from '@/router'
import { type QueryRequest } from './queryScope'
import {
  cancelMap,
  cancelRequestBatch,
  cancelAllRequest,
  registerLegacyCancellation
} from './legacyCancellation'

const { result_code } = config
import { useCache } from '@/hooks/web/useCache'
const { wsCache } = useCache()
// Discard the old /dekey response, which contained the deployment storage AES key.
const cachedDekey = wsCache.get('DataEaseKey')
if (cachedDekey && (typeof cachedDekey !== 'string' || !/^MI[A-Za-z0-9+/=]+$/.test(cachedDekey))) {
  wsCache.delete('DataEaseKey')
}
const requestStore = useRequestStoreWithOut()
const embeddedStore = useEmbedded()
const basePath = import.meta.env.VITE_API_BASEPATH

const embeddedBasePath =
  basePath.startsWith('./') && basePath.length > 2 ? basePath.substring(2) : basePath
export const PATH_URL = embeddedStore.baseUrl ? embeddedStore?.baseUrl + embeddedBasePath : basePath

export interface AxiosInstanceWithLoading extends AxiosInstance {
  <T = any, R = AxiosResponse<T>, D = any>(
    config: AxiosRequestConfig<D> & {
      loading?: boolean
      handleErrorLocally?: boolean | ((error: DataEaseError) => boolean)
      queryRequest?: QueryRequest
    }
  ): Promise<R>
}

// Use the previous fallback immediately; load the deployment setting without blocking
// module evaluation, locale initialization or the first route.
const time = 100
window._de_get_time_out = time
const service: AxiosInstanceWithLoading = axios.create({
  baseURL: PATH_URL,
  timeout: time * 1000
})

const loadRequestTimeout = () => {
  const xhr = new XMLHttpRequest()
  xhr.onload = () => {
    if (xhr.status !== 200) return
    try {
      const response = JSON.parse(xhr.responseText)
      const seconds = Number(response.data)
      if (response.code === 0 && Number.isFinite(seconds) && seconds > 0) {
        window._de_get_time_out = seconds
        service.defaults.timeout = seconds * 1000
      }
    } catch {
      // Keep the existing fallback when the public setting is unavailable.
    }
  }
  try {
    xhr.open('get', PATH_URL + '/sysParameter/requestTimeOut', true)
    xhr.timeout = 10000
    xhr.send()
  } catch {
    // A failed configuration request must not prevent the application from starting.
  }
}
loadRequestTimeout()

const permissionStore = usePermissionStoreWithOut()
const linkStore = useLinkStoreWithOut()
let reloadingLink = false

// The first-login dialog owns a restricted credential in memory, not in the user cache.
let pendingPasswordToken: string | undefined
export const registerPendingPasswordToken = (token: string) => {
  pendingPasswordToken = token
}
export const clearPendingPasswordToken = (token: string) => {
  if (pendingPasswordToken === token) pendingPasswordToken = undefined
}

// An authenticated response is valid only for the session that sent it.
const obsoleteUserRequest = (requestConfig?: { headers?: any; url?: string; method?: string }) => {
  const token = AxiosHeaders.from(requestConfig?.headers).get('X-DE-TOKEN')
  const current = wsCache.get('user.token')
  if (
    pendingPasswordToken &&
    token === pendingPasswordToken &&
    !current &&
    requestConfig?.method?.toLowerCase() === 'post' &&
    /^\/?login\/modifyInvalidPwd(?:\?|$)/.test(requestConfig.url || '')
  ) {
    return false
  }
  return typeof token === 'string' && token.length > 0 && token !== current
}

const revalidateLink = (requestConfig: InternalAxiosRequestConfig) => {
  if (!isLink() || !requestConfig.headers?.['X-DE-LINK-TOKEN']) {
    return false
  }
  // 分享鉴权失效后重新走 proxyInfo，由分享页显示过期、删除或密码变更等状态。
  // 保留当前 URL 和用户登录缓存，并合并并发图表请求触发的刷新。
  if (!reloadingLink) {
    reloadingLink = true
    reloadPage('share-authorization')
  }
  return true
}

// request拦截器
service.interceptors.request.use(
  async (c: InternalAxiosRequestConfigWidthLoading<InternalAxiosRequestConfig>) => {
    const shareRoute = isLink() ? window.location.hash : null
    let config = configHandler(c)
    if (config instanceof Promise) {
      config = await config
    }
    ;(config as InternalAxiosRequestConfigWidthLoading<InternalAxiosRequestConfig>).shareRoute =
      shareRoute
    if (embeddedStore.baseUrl) {
      config.baseURL = PATH_URL
    }
    // A coordinated capability declaration; old external consumers send no header.
    config.headers.set('X-DE-Error-Contract', '2')
    config.headers.set(
      'X-DE-Request-ID',
      Array.from(crypto.getRandomValues(new Uint8Array(16)), value =>
        value.toString(16).padStart(2, '0')
      ).join('')
    )
    await securityConfig(config, service.getUri(config))
    if (
      config.method === 'post' &&
      (config.headers as AxiosRequestHeaders)['Content-Type'] ===
        'application/x-www-form-urlencoded'
    ) {
      config.data = qs.stringify(config.data)
    }

    if (isMobileClient()) {
      ;(config.headers as AxiosRequestHeaders)['X-DE-MOBILE'] = true
    }
    if (shareRoute !== (isLink() ? window.location.hash : null)) {
      throw new axios.CanceledError('Obsolete share scope', config)
    }
    if (!shareRoute) {
      config.headers.delete('X-DE-LINK-TOKEN')
      if (linkStore.getLinkToken) linkStore.$reset()
    }
    if (shareRoute && linkStore.getLinkToken) {
      ;(config.headers as AxiosRequestHeaders)['X-DE-LINK-TOKEN'] = linkStore.getLinkToken
    } else if (embeddedStore.token) {
      ;(config.headers as AxiosRequestHeaders)['X-EMBEDDED-TOKEN'] = embeddedStore.token
    }
    const storedProxyInfo = wsCache.get('user.proxyInfo')
    if (storedProxyInfo?.proxy && storedProxyInfo?.proxySecret) {
      ;(config.headers as AxiosRequestHeaders)['X-DE-ADMIN-PROXY'] = storedProxyInfo.proxySecret
    }
    const locale = getLocale()
    if (locale) {
      ;(config.headers as AxiosRequestHeaders)['Accept-Language'] = requestLanguageTag(locale)
    }

    if (config.method === 'get' && config.params) {
      let url = config.url as string
      url += '?'
      const keys = Object.keys(config.params)
      for (const key of keys) {
        if (config.params[key] !== void 0 && config.params[key] !== null) {
          url += `${key}=${encodeURIComponent(config.params[key])}&`
        }
      }
      url = url.substring(0, url.length - 1)
      config.params = {}
      config.url = url
    }

    if (obsoleteUserRequest(config)) {
      throw new axios.CanceledError('Obsolete authentication session', config)
    }
    if (config.queryRequest) {
      if (!config.queryRequest.isCurrent()) {
        throw new axios.CanceledError('Obsolete query', config)
      }
      const signal = config.queryRequest.signal
      config.signal = signal
      const requestId = String(config.headers.get('X-DE-Request-ID'))
      // Only authenticated local query scopes may cancel JDBC work. Old
      // responses are still discarded even if the driver cannot cancel.
      if (!shareRoute && !embeddedStore.token && !storedProxyInfo?.proxy) {
        const cancel = () => {
          if (obsoleteUserRequest(config)) return
          void service({
            method: 'post',
            url: '/community/query-policy/cancel?requestId=' + encodeURIComponent(requestId),
            timeout: 3000,
            handleErrorLocally: true
          }).catch(() => {
            // Cancellation is best-effort; obsolete responses are still discarded.
          })
        }
        signal.addEventListener('abort', cancel, { once: true })
        config.releaseCancellation = () => signal.removeEventListener('abort', cancel)
      }
    } else {
      config.releaseCancellation = registerLegacyCancellation(config)
    }

    config.loadingPath = permissionStore.getCurrentPath
    config.loading && tryShowLoading(config.loadingPath)
    return config
  },
  (error: AxiosErrorWidthLoading<AxiosError<unknown>>) => {
    return Promise.reject(error)
  }
)

// response 拦截器
service.interceptors.response.use(
  (
    response: AxiosResponse<any> & {
      config: InternalAxiosRequestConfigWidthLoading<InternalAxiosRequestConfig>
    }
  ) => {
    response.config.releaseCancellation?.()
    response.config.queryRequest?.finish()
    response.config.loading && tryHideLoading(response.config.loadingPath)
    if (response.config.shareRoute !== (isLink() ? window.location.hash : null)) {
      return Promise.reject(new axios.CanceledError('Obsolete share scope', response.config))
    }
    if (obsoleteUserRequest(response.config)) {
      return Promise.reject(
        new axios.CanceledError('Obsolete authentication session', response.config)
      )
    }
    if (response.config.queryRequest && !response.config.queryRequest.isCurrent()) {
      return Promise.reject(new axios.CanceledError('Obsolete query', response.config))
    }
    const publicationAck =
      !response.config.shareRoute &&
      !response.config.queryRequest &&
      typeof AxiosHeaders.from(response.config.headers).get('X-DE-TOKEN') === 'string' &&
      isCanvasPublicationAck(
        response.config.method,
        response.config.url,
        response.status,
        response.data
      )
    const revision = response.headers['x-de-data-policy-revision']
    const deletionHeader = response.headers['x-de-data-policy-deletion-revision']
    const deletion = typeof deletionHeader === 'string' ? deletionHeader : undefined
    if (
      !publicationAck &&
      typeof revision === 'string' &&
      !response.config.url?.includes('/community/query-policy/') &&
      !/^\/?(?:menu\/query|dataVisualization\/interactiveTree|user\/info)(?:\?|$)/.test(
        response.config.url || ''
      )
    ) {
      const scope = response.headers['x-de-data-policy-scope']
      if (
        !observePolicyRevision(revision, typeof scope === 'string' ? scope : undefined, deletion)
      ) {
        return Promise.reject(
          new axios.CanceledError('Obsolete data permission revision', response.config)
        )
      }
    }
    const publicationRevision = response.headers['x-de-canvas-publication-revision']
    if (
      response.config.url === '/dataVisualization/findById' &&
      response.data?.code === result_code &&
      typeof publicationRevision === 'string' &&
      !observeCanvasPublication(
        publicationRevision,
        typeof revision === 'string' ? revision : undefined,
        deletion
      )
    ) {
      return Promise.reject(new axios.CanceledError('Obsolete canvas publication', response.config))
    }
    // A quarantined data response must not render, but the refresh that allows
    // a heartbeat to complete must never be rejected by the data guard itself.
    if (
      policyRuntimeBlocked() &&
      !publicationAck &&
      !/^\/community\/query-policy\/(?:scoped-revision|revision)$/.test(
        response.config.url || ''
      ) &&
      !/^\/?login\/refresh(?:\?|$)/.test(response.config.url || '')
    ) {
      return Promise.reject(new axios.CanceledError('Data permissions changed', response.config))
    }
    if (response.headers['x-de-error-contract'] === '2') markErrorContractResponse(response.data)
    executeVersionHandler(response)
    if (response.config.shareRoute && response.headers['x-de-link-token']) {
      linkStore.setLinkToken(response.headers['x-de-link-token'])
    }

    if (
      response.config.url === '/chartData/getData/batch/stream' &&
      response.config.responseType === 'stream'
    ) {
      if (
        String(response.headers['content-type']).startsWith('application/x-ndjson') &&
        typeof response.data?.getReader === 'function'
      )
        return response
      void response.data?.cancel?.().catch(() => undefined)
      return Promise.reject(new Error('Invalid chart stream response'))
    }
    if (response.config.responseType === 'blob') {
      // Successful binary responses keep their original shape. JSON errors are handled below.
      if (!(response.data instanceof Blob) || !response.data.type.includes('json')) return response
      return response.data.text().then(text => {
        if (obsoleteUserRequest(response.config)) {
          throw new axios.CanceledError('Obsolete authentication session', response.config)
        }
        let body: unknown
        try {
          body = JSON.parse(text)
        } catch {
          return response
        }
        if (!errorBody(body).code) return response
        return rejectBusinessResponse({ ...response, data: body })
      })
    } else if (response.data.code === result_code || response.data.code === 50002) {
      if (publicationAck) {
        return {
          ...response.data,
          canvasPolicyUnchanged: response.headers['x-de-canvas-policy-impact'] === 'unchanged'
        }
      }
      return response.data
    } else if (response.config.url.match(/^\/map|geo\/\d{3}\/\d+\.json$/)) {
      //   TODO 处理静态文件
      return response
    } else if (response.config.url.includes('/i18n/custom_')) {
      return response
    } else if (response.config.url.startsWith('/xpackComponent/pluginStaticInfo/extensions-')) {
      return response
    } else {
      return rejectBusinessResponse(response)
    }
  },
  async (error: AxiosErrorWidthLoading<AxiosError<unknown>>) => {
    return rejectHttpResponse(error)
  }
)

const rejectBusinessResponse = async (
  response: AxiosResponse & {
    config: InternalAxiosRequestConfig & {
      handleErrorLocally?: boolean | ((error: DataEaseError) => boolean)
    }
  }
) => {
  const failure = new DataEaseError(response)
  const syncOperation = /^\/sync\/(?:task|datasource)(?:\/|$)/.test(response.config?.url || '')
  const legacySessionFailure = response.data.code === 80001 && !response.data.category
  if (legacySessionFailure && revalidateLink(response.config)) {
    return Promise.reject(failure)
  }
  if (
    !response?.config?.url.startsWith('/xpackComponent/contentPlugin/') &&
    response?.data?.code !== 60003
  ) {
    let errMsg = syncOperation ? failure.message : response.data.msg
    if (errMsg?.includes('rsa info has been changed')) {
      wsCache.delete('DataEaseKey')
      errMsg = useI18n().t('common.secret_changed_tips')
    }
    const local = response.config.handleErrorLocally
    if (!(typeof local === 'function' ? local(failure) : local)) {
      const toastKey = failure.toastKey || errMsg
      if (!isErrorToastRecentlyShown(toastKey)) {
        ElMessage({
          type: 'error',
          message: errMsg,
          showClose: true,
          grouping: true,
          customClass: syncOperation ? 'sync-task-error-message' : undefined
        })
        markErrorToastShown(toastKey)
      }
      failure.presented = true
    }
    if (legacySessionFailure) {
      const { preserveEditorDraft } = await import('@/utils/preserveEditorDraft')
      if (!(await preserveEditorDraft())) return Promise.reject(failure)
      if (obsoleteUserRequest(response.config)) return Promise.reject(failure)
      clearCache()
      useUserStoreWithOut().clear()
      if (recoverMobileReportSession()) return Promise.reject(failure)
      let queryRedirectPath = '/workbranch/index'
      if (router.currentRoute.value.fullPath) {
        queryRedirectPath = router.currentRoute.value.fullPath as string
      }
      router.push(`/login?redirect=${queryRedirectPath}`)
    }
  } else if (response?.config?.url.startsWith('/xpackComponent/contentPlugin/')) {
    console.error(
      "never mind this error about '/xpackComponent/contentPlugin/', just a reminder to support the official license"
    )
  }

  return Promise.reject(failure)
}

const rejectHttpResponse = async (error: AxiosErrorWidthLoading<AxiosError<unknown>>) => {
  error.config?.releaseCancellation?.()
  error.config?.queryRequest?.finish()
  error.config?.loading && tryHideLoading(error.config.loadingPath)
  if (obsoleteUserRequest(error.config)) {
    return Promise.reject(new axios.CanceledError('Obsolete authentication session', error.config))
  }
  if (
    axios.isCancel(error) ||
    (error.config?.queryRequest && !error.config.queryRequest.isCurrent())
  ) {
    return Promise.reject(error)
  }
  // Image failures belong to the image loader, as with native <img> requests. Preserve
  // the rejection so denied/missing images cannot become successful exports or trigger a login loop.
  if (error.response?.data instanceof Blob && error.response.data.type.includes('json')) {
    try {
      error.response.data = JSON.parse(await error.response.data.text())
    } catch {
      /* Non-JSON proxy failures retain their original response. */
    }
  }
  if (obsoleteUserRequest(error.config)) {
    return Promise.reject(new axios.CanceledError('Obsolete authentication session', error.config))
  }
  const normalized = toDataEaseError(error)
  const syncOperation = /^\/sync\/(?:task|datasource)(?:\/|$)/.test(error.config?.url || '')
  const local = error.config?.handleErrorLocally
  if (typeof local === 'function' ? local(normalized) : local) return Promise.reject(normalized)
  if (error.message?.includes('timeout of')) {
    normalized.presented = true
    requestStore.resetLoadingMap()
    ElMessage({
      type: 'error',
      message: useI18n().t('common.timeout_tips'),
      showClose: true
    })
  }

  if (!error?.response) {
    if (syncOperation && !normalized.presented) {
      ElMessage({
        type: 'error',
        message: normalized.message,
        showClose: true,
        grouping: true,
        customClass: 'sync-task-error-message'
      })
      normalized.presented = true
    }
    return Promise.reject(normalized)
  }

  const hmacFailure = getHmacFailure(error)
  if (hmacFailure) {
    ElMessage({
      type: 'error',
      message: await getHmacMessage(hmacFailure),
      showClose: true,
      grouping: true,
      duration: 0
    })
    // A rejected signature must not become an undefined successful response or a login redirect.
    normalized.presented = true
    return Promise.reject(normalized)
  }

  if (error?.response.status === 413) {
    ElMessage({
      type: 'error',
      message: useI18n().t('common.file_size_exceed_tips'),
      showClose: true
    })
    normalized.presented = true
    return Promise.reject(normalized)
  }
  const header = AxiosHeaders.from(error.response?.headers as AxiosHeaders)
  const reason = header.get('X-DE-Error-Reason') || normalized.category
  if (
    normalized.messageKey === 'i18n_error_key_changed' ||
    reason === 'KEY_CHANGED' ||
    normalized.message.includes('rsa info has been changed')
  ) {
    wsCache.delete('DataEaseKey')
    normalized.message = useI18n().t('common.secret_changed_tips')
  }
  if (!syncOperation && normalized.code === 50005 && normalized.httpStatus === 409) {
    return Promise.reject(normalized)
  }
  // A rejected session rotation must recover even when a gateway omits the error contract.
  const refreshFailure =
    normalized.httpStatus === 401 && /^\/?login\/refresh(?:\?|$)/.test(error.config?.url || '')
  const gatewayFailure =
    refreshFailure ||
    header.has('DE-GATEWAY-FLAG') ||
    reason === 'UNAUTHENTICATED' ||
    (normalized.httpStatus === 401 && isMobileReportRoute())
  const embeddedRequest = AxiosHeaders.from(error.config?.headers).has('X-EMBEDDED-TOKEN')
  if (embeddedRequest && (gatewayFailure || normalized.httpStatus === 401)) {
    ElMessage({
      type: 'error',
      message: embeddedErrorMessage(normalized.messageKey),
      showClose: true,
      grouping: true
    })
    normalized.presented = true
    return Promise.reject(normalized)
  }
  const forbiddenFailure =
    header.has('DE-FORBIDDEN-FLAG') || header.get('X-DE-Error-Reason') === 'FORBIDDEN'
  if (
    !error.config.url.startsWith('/xpackComponent/contentPlugin/') &&
    normalized.code !== 60003 &&
    !forbiddenFailure &&
    !gatewayFailure
  ) {
    const toastKey = normalized.toastKey || normalized.message
    if (!isErrorToastRecentlyShown(toastKey)) {
      ElMessage({
        type: 'error',
        message: normalized.message,
        showClose: true,
        grouping: true,
        customClass: syncOperation ? 'sync-task-error-message' : undefined
      })
      markErrorToastShown(toastKey)
    }
  } else if (error?.config?.url.startsWith('/xpackComponent/contentPlugin/')) {
    console.error(
      "never mind this error about '/xpackComponent/contentPlugin/', just a reminder to support the official license"
    )
  }

  if (gatewayFailure) {
    if (revalidateLink(error.config)) {
      return Promise.reject(normalized)
    }
    const userToken = wsCache.get('user.token')
    const inPlatformClient = !!wsCache.get('de-platform-client')
    const { preserveEditorDraft } = await import('@/utils/preserveEditorDraft')
    if (!(await preserveEditorDraft())) return Promise.reject(normalized)
    if (obsoleteUserRequest(error.config)) return Promise.reject(normalized)
    clearCache()
    useUserStoreWithOut().clear()
    if (recoverMobileReportSession()) return Promise.reject(normalized)
    if (!(userToken && inPlatformClient)) {
      const flag = header.get('DE-GATEWAY-FLAG') || 'Invalid%20token'
      localStorage.setItem('DE-GATEWAY-FLAG', flag.toString())
    }
    let queryRedirectPath = '/workbranch/index'
    if (router.currentRoute.value.fullPath) {
      queryRedirectPath = router.currentRoute.value.fullPath as string
    }
    if (refreshFailure) {
      // Discard in-memory user and dynamic route state as well as persisted credentials.
      // A fresh login must not depend on the rejected navigation's initialization promises.
      wsCache.delete('user.proxyInfo')
      wsCache.delete('user.systemAdmin')
      wsCache.delete('user.orgAdmin')
      const login = router.resolve({
        path: '/login',
        query: {
          redirect: queryRedirectPath.startsWith('/login') ? '/workbranch/index' : queryRedirectPath
        }
      })
      window.history.replaceState(null, '', login.href)
      reloadPage('session-refresh-rejected')
    } else {
      router.push(`/login?redirect=${queryRedirectPath}`)
    }
  }
  if (forbiddenFailure) {
    if (!isLink() && wsCache.get('user.token')) {
      window.dispatchEvent(new Event('de-permission-invalidated'))
    }
    if (header.get('DE-FORBIDDEN-FLAG') === 'Resource not exist' || reason === 'NOT_FOUND') {
      // 资源不存在（已删除）：直接错误提示，不弹权限框
      ElMessage({
        type: 'error',
        message: useI18n().t('common.resource_not_exist_tips'),
        showClose: true
      })
    } else {
      showMsg(useI18n().t('common.permission_denied_tips'), '-changed-')
    }
  }
  normalized.presented = true
  return Promise.reject(normalized)
}

const showMsg = (msg: string, id: string) => {
  if (window['cross-permission-' + id]) {
    return
  }
  window['cross-permission-' + id] = ElMessageBox.confirm(msg, {
    confirmButtonType: 'primary',
    type: 'warning',
    confirmButtonText: useI18n().t('common.refresh'),
    cancelButtonText: useI18n().t('common.cancel'),
    autofocus: false,
    showClose: false
  })
    .then(async () => {
      const { preserveEditorDraft } = await import('@/utils/preserveEditorDraft')
      if (!(await preserveEditorDraft())) {
        ElMessage.error('本地草稿保存失败，当前编辑内容仍保留，请重试。')
        return
      }
      window.location.reload()
    })
    .catch(() => {
      window['cross-permission-' + id] = null
    })
}

const executeVersionHandler = (response: AxiosResponse) => {
  const key = 'x-de-execute-version'
  const executeVersion = response.headers[key]
  const cacheVal = wsCache.get(key)
  if (!cacheVal) {
    wsCache.set(key, executeVersion)
    return
  }
  if (executeVersion && executeVersion !== cacheVal) {
    wsCache.set(key, executeVersion)
    showMsg(useI18n().t('common.system_upgrade_tips'), '-sys-upgrade-')
  }
}

registerPolicyService(service)

export { service, cancelMap, cancelRequestBatch, cancelAllRequest }
