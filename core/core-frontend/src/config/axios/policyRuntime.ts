import { useCache } from '@/hooks/web/useCache'
import { getPolicyService } from './policyService'
import { reloadPage } from '@/utils/pageReload'

// Shared by mounted built-in chart runtimes, not by persisted draft data.
const listeners = new Set<() => void>()
const previewRecovery = new Map<() => void, () => boolean>()
let revision: string | undefined
let broadRevision: string | undefined
let unscoped = false
const datasets = new Map<string, string>()
const publications = new Map<string, string>()
let publicationRoute: string | undefined
let publicationIdentity: unknown[] | undefined
let publicationSecurity: string | undefined
let publicationDeletion: string | undefined
let deletionRevision: string | undefined

const validRevision = (value: unknown): value is string =>
  typeof value === 'string' && /^(0|[1-9][0-9]*)$/.test(value)
const older = (a: string, b: string) => a.length < b.length || (a.length === b.length && a < b)
const heartbeatPath = '/community/query-policy/'
let blocked = false
let timer: ReturnType<typeof setInterval> | undefined
let pendingGeneration: number | undefined
let generation = 0
let retryTimer: ReturnType<typeof setTimeout> | undefined
let retryCount = 0

const cancelFastRetry = () => {
  if (retryTimer !== undefined) clearTimeout(retryTimer)
  retryTimer = undefined
}
const retryableHeartbeat = (error: unknown) => {
  const failure = error as
    | {
        httpStatus?: number
        code?: unknown
        transportCode?: string
      }
    | undefined
  if (!failure) return false
  return (
    (failure.httpStatus === 409 && String(failure.code) === '50005') ||
    [502, 503, 504].includes(failure.httpStatus ?? 0) ||
    ['ERR_NETWORK', 'ECONNABORTED', 'ETIMEDOUT'].includes(
      failure.transportCode || String(failure.code || '')
    )
  )
}
const scheduleFastRetry = () => {
  if (blocked || !suspended || retryTimer !== undefined || retryCount >= 2) return
  const started = generation
  const delay = retryCount++ === 0 ? 250 : 750
  const handle = setTimeout(() => {
    if (retryTimer !== handle) return
    retryTimer = undefined
    if (started === generation && listeners.size && suspended && !blocked) void poll()
  }, delay)
  retryTimer = handle
}

let suspended = false
let suspendedIdentity: unknown[] | undefined
let runtimeIdentity: unknown[] | undefined
let notice: HTMLDivElement | undefined
let noticeMessage: HTMLParagraphElement | undefined
let noticeTitle: HTMLHeadingElement | undefined
let noticeActions: HTMLDivElement | undefined
let blockedReason = ''
let publication: { current: () => boolean } | undefined
let retryButton: HTMLButtonElement | undefined
let hiddenObserver: MutationObserver | undefined
const hidden = new Map<HTMLElement | SVGElement, { display: string; inert?: boolean }>()

const identity = () => {
  const { wsCache } = useCache()
  return [wsCache.get('user.uid'), wsCache.get('user.oid'), wsCache.get('user.token')]
}
const sameIdentity = (before: unknown[] | undefined, current = identity()) =>
  !!before && !!before[2] && before.every((value, index) => value === current[index])

// Only the successful, owned refresh flight may advance the tracked credential.
// A new login, organization switch or token from another tab is not a refresh.
export const onPolicyTokenRotated = (previous: string, next: string) => {
  const current = identity()
  const advance = (tracked: unknown[] | undefined) =>
    tracked?.[2] === previous &&
    current[2] === next &&
    tracked[0] === current[0] &&
    tracked[1] === current[1]
      ? current
      : tracked
  runtimeIdentity = advance(runtimeIdentity)
  suspendedIdentity = advance(suspendedIdentity)
  publicationIdentity = advance(publicationIdentity)
}

export const policyRuntimeBlocked = () => blocked || suspended
export const hasPolicyRuntime = () => listeners.size > 0

const mobileReportPreview = () =>
  typeof window !== 'undefined' &&
  window.location?.pathname?.endsWith('/mobile.html') &&
  /^#\/panel\/mobile(?:\?|$)/.test(window.location.hash)

const hideRenderedData = () => {
  if (!document.body || notice) return
  const body = document.body
  const cover = document.createElement('div')
  notice = cover
  cover.style.cssText =
    'position:fixed;inset:0;z-index:2147483647;background:#f5f7fa;color:#303133;display:grid;place-items:center;visibility:visible;pointer-events:auto;font-family:inherit'
  const panel = document.createElement('div')
  panel.style.cssText =
    'box-sizing:border-box;width:min(460px,calc(100vw - 32px));padding:32px;background:#fff;border:1px solid #e4e7ed;border-radius:12px;box-shadow:0 8px 32px #172b4d12;text-align:left'
  const title = document.createElement('h2')
  noticeTitle = title
  title.textContent = '权限与会话验证'
  title.style.cssText = 'font-size:18px;font-weight:600;margin:0 0 12px'
  noticeMessage = document.createElement('p')
  noticeMessage.setAttribute('role', 'status')
  noticeMessage.style.cssText = 'font-size:14px;line-height:1.7;color:#606266;margin:0 0 24px'
  const actions = document.createElement('div')
  noticeActions = actions
  actions.style.cssText = 'display:flex;flex-wrap:wrap;gap:12px'
  const buttonStyle =
    'padding:9px 16px;border:1px solid #dcdfe6;border-radius:6px;font-size:14px;cursor:pointer'
  retryButton = document.createElement('button')
  retryButton.textContent = '立即重试'
  retryButton.style.cssText = buttonStyle + ';background:#fff;color:#303133'
  retryButton.onclick = () => void poll()
  const reload = document.createElement('button')
  reload.textContent = mobileReportPreview() ? '重新验证' : '保存草稿并重新验证'
  reload.style.cssText = buttonStyle + ';background:#3370ff;border-color:#3370ff;color:#fff'
  reload.onclick = async () => {
    reload.disabled = true
    try {
      if (mobileReportPreview()) {
        window.location.reload()
        return
      }
      const { preserveEditorDraft } = await import('@/utils/preserveEditorDraft')
      if (!(await preserveEditorDraft())) {
        if (noticeMessage)
          noticeMessage.textContent = '本地草稿尚未写入成功，请重试，当前编辑内容仍保留在内存中。'
        return
      }
      window.location.reload()
    } finally {
      reload.disabled = false
    }
  }
  actions.append(retryButton, reload)
  panel.append(title, noticeMessage, actions)
  cover.append(panel)
  const conceal = () => {
    for (const child of Array.from(body.children)) {
      if (child === cover || !(child instanceof HTMLElement || child instanceof SVGElement))
        continue
      if (!hidden.has(child)) {
        hidden.set(child, {
          display: child.style.display,
          inert: child instanceof HTMLElement ? child.inert : undefined
        })
      }
      child.style.display = 'none'
      if (child instanceof HTMLElement) child.inert = true
    }
  }
  conceal()
  body.append(cover)
  hiddenObserver = new MutationObserver(conceal)
  hiddenObserver.observe(body, { childList: true })
}

const resumeEditor = () => {
  if (blocked || !suspended) return
  hiddenObserver?.disconnect()
  hiddenObserver = undefined
  hidden.forEach((state, child) => {
    child.style.display = state.display
    if (child instanceof HTMLElement && state.inert !== undefined) child.inert = state.inert
  })
  hidden.clear()
  notice?.remove()
  notice = undefined
  noticeMessage = undefined
  noticeTitle = undefined
  noticeActions = undefined
  retryButton = undefined
  suspended = false
  suspendedIdentity = undefined
}

const checkpoint = () => {
  void import('@/utils/preserveEditorDraft')
    .then(({ preserveEditorDraft }) => preserveEditorDraft())
    .catch(() => {
      // Explicit recovery retries draft persistence before any navigation.
    })
}

const publicationVersionChange = (reason: string) =>
  [
    '资源或数据集权限版本变化',
    '全局安全版本变化',
    '心跳检测到资源或数据集权限变化',
    '心跳检测到全局安全版本变化',
    '报表发布后正在重新验证权限',
    '当前报表发布版本变化'
  ].includes(reason)

const showPublicationProgress = (enabled: boolean) => {
  if (noticeTitle) noticeTitle.textContent = enabled ? '正在同步发布结果' : '权限与会话验证'
  if (noticeActions) noticeActions.style.display = enabled ? 'none' : 'flex'
  if (noticeMessage) {
    noticeMessage.textContent = enabled
      ? '正在保存编辑状态并重新加载报表，请稍候。'
      : mobileReportPreview()
      ? '权限或会话需要重新验证，请重新验证或返回小程序。'
      : '权限或会话需要重新验证（' +
        blockedReason +
        '）。编辑内容仍保留，确认草稿写入后可安全刷新。'
  }
}

// This intent only controls the presentation of the fail-closed cover. It
// never advances a policy revision or allows any blocked data to render.
export const beginPublicationRecovery = (current: () => boolean) => {
  const intent = { current }
  publication = intent
  const timer = setTimeout(() => {
    if (publication !== intent) return
    publication = undefined
    if (blocked) showPublicationProgress(false)
  }, 15000)
  return (reloading = false) => {
    clearTimeout(timer)
    if (publication !== intent) return
    publication = undefined
    if (blocked && !reloading && noticeTitle?.textContent === '正在同步发布结果')
      showPublicationProgress(false)
  }
}

// A previously opened read-only URL may safely reload and authorize from
// scratch. Never adopt the new generation or expose data from the old one.
const reservePreviewRecovery = (value: string | undefined, reason: string) => {
  if (!validRevision(value) || !window.location?.hash || !listeners.size) return false
  try {
    if (![...listeners].every(clear => previewRecovery.get(clear)?.())) return false
    // Do not discard unsent AI text, an open configuration dialog or an
    // embedded caller's in-memory state when navigating an older report.
    if (
      window.top !== window ||
      [...document.querySelectorAll('[role="dialog"]')].some(
        element => element.getClientRects().length > 0
      )
    )
      return false
  } catch {
    return false
  }
  const hash = window.location.hash
  const [path, query] = hash.split('?')
  const params = new URLSearchParams(query)
  const share = /^#\/(?:pc\/)?de-link\/[^/]+$/.test(path)
  const published =
    [
      '#/preview',
      '#/panel/mobile',
      '#/panel/index',
      '#/screen/index',
      '#/dashboardPreview',
      '#/previewShow'
    ].includes(path) &&
    /^[1-9][0-9]{0,18}$/.test(params.get('dvId') || '') &&
    params.get('editPreview') !== 'true'
  if (!share && !published) return false
  const current = identity()
  if (
    current[2]
      ? !sameIdentity(runtimeIdentity, current)
      : !share || !runtimeIdentity?.every((entry, index) => entry === current[index])
  )
    return false
  try {
    // At most one automatic navigation for the same route and security revision.
    // No token or share credential is copied into the recovery marker.
    const storage = window.sessionStorage
    const key = 'de-policy-preview-recovery'
    const marker = JSON.stringify([
      share ? 'share' : path,
      share ? '' : params.get('dvId'),
      current[0],
      current[1],
      value,
      ...(reason === '当前报表发布版本变化' ? ['publication'] : [])
    ])
    if (storage.getItem(key) === marker) return false
    storage.setItem(key, marker)
    return true
  } catch {
    return false
  }
}

const invalidate = (reason = 'unknown', persist = true, observedRevision?: string) => {
  if (blocked) return
  const reloadPreview =
    publicationVersionChange(reason) && reservePreviewRecovery(observedRevision, reason)
  blocked = true
  cancelFastRetry()
  blockedReason = reason
  console.warn('[DataEase policy] verification blocked:', reason)
  suspended = false
  for (const clear of listeners) {
    try {
      clear()
    } catch {
      /* one chart must not prevent clearing the others */
    }
  }
  hideRenderedData()
  if (retryButton) retryButton.hidden = true
  if (reloadPreview) {
    if (noticeTitle) noticeTitle.textContent = '正在重新加载报表'
    if (noticeMessage) noticeMessage.textContent = '正在重新验证当前报表的访问权限。'
    if (noticeActions) noticeActions.style.display = 'none'
    reloadPage(reason === '当前报表发布版本变化' ? 'report-publication' : 'policy-generation')
    return
  }
  showPublicationProgress(!!publication?.current() && publicationVersionChange(reason))
  if (persist && !mobileReportPreview()) checkpoint()
}

// A publication acknowledgement carries no chart data. Do not adopt its revision
// or unquarantine existing results; only let the owning editor finish recovery.
export const isCanvasPublicationAck = (
  method: string | undefined,
  url: string | undefined,
  status: number,
  body: { code?: unknown; data?: unknown } | undefined
) =>
  method === 'post' &&
  url === '/dataVisualization/updatePublishStatus' &&
  status === 200 &&
  body?.code === 0 &&
  body.data == null

// Called only after a confirmed publication in the same editor/auth session.
export const revalidateAfterPublication = async (isCurrent: () => boolean) => {
  if (!isCurrent() || (blocked && !publicationVersionChange(blockedReason))) return false
  invalidate('报表发布后正在重新验证权限', false)
  try {
    const { preserveEditorDraft } = await import('@/utils/preserveEditorDraft')
    if (isCurrent() && (await preserveEditorDraft()) && isCurrent()) {
      reloadPage('publication-recovery')
      return true
    }
  } catch {
    // Keep the existing recovery UI if draft persistence cannot be guaranteed.
  }
  showPublicationProgress(false)
  if (noticeMessage)
    noticeMessage.textContent = '报表已发布或取消发布。请确认草稿保存成功后重新验证。'
  return false
}

// Failed verification is not evidence of a policy change. Hide old data and
// reject in-flight responses until the SAME session and policy are verified.
const suspendEditor = () => {
  if (blocked || suspended) return
  const current = identity()
  // A missing initial heartbeat is not a permission change. Keep the data
  // quarantined and retry instead of permanently blocking a healthy login.
  if (!current[2] || (runtimeIdentity?.[2] && !sameIdentity(runtimeIdentity, current))) {
    invalidate('会话身份变化')
    return
  }
  suspendedIdentity = current
  suspended = true
  hideRenderedData()
  if (noticeMessage)
    noticeMessage.textContent =
      '暂时无法验证权限，数据已隐藏。系统会自动重试；权限未变化时将原地恢复，无需刷新页面。'
  if (!mobileReportPreview()) checkpoint()
}

// Only a signed-in read-only report with the actual URL's authorized scope
// can ignore independent resource deletion. All editors, AI tools, shares,
// unknown routes and mixed runtimes retain conservative invalidation.
const isolatedDeletionPreview = () => {
  try {
    const [path, query] = (window.location?.hash || '').split('?')
    const params = new URLSearchParams(query)
    const id = params.get('dvId')
    return (
      !!id &&
      publications.has(id) &&
      !!runtimeIdentity?.[2] &&
      sameIdentity(runtimeIdentity) &&
      window.top === window &&
      [
        '#/preview',
        '#/panel/mobile',
        '#/panel/index',
        '#/screen/index',
        '#/dashboardPreview',
        '#/previewShow'
      ].includes(path) &&
      params.get('editPreview') !== 'true' &&
      [...listeners].every(clear => previewRecovery.get(clear)?.())
    )
  } catch {
    return false
  }
}

const observeDeletion = (value: string | undefined, heartbeat = false): boolean => {
  if (value === undefined) return true // compatibility with older servers
  if (!validRevision(value)) {
    invalidate('资源删除版本格式异常')
    return false
  }
  if (deletionRevision !== undefined && older(value, deletionRevision)) return false
  if (deletionRevision !== undefined && value !== deletionRevision) {
    if (!isolatedDeletionPreview()) {
      invalidate('资源删除后需要重新验证', true, value)
      return false
    }
    // Only the successful scoped heartbeat adopts a new deletion baseline.
    // A data response still underwent its own server-side authorization.
    if (!heartbeat) {
      void poll()
      return true
    }
  }
  deletionRevision = value
  return true
}

// Return false for obsolete responses; a delayed response must never reset a
// newer observation or resurrect previously authorized data.
export const observePolicyRevision = (
  value: string,
  scope?: string,
  deletion?: string
): boolean => {
  if (policyRuntimeBlocked()) return false
  if (!listeners.size || !validRevision(value)) return true
  if (runtimeIdentity?.[2] && !sameIdentity(runtimeIdentity)) {
    invalidate('会话身份变化')
    return false
  }
  if (revision !== undefined && older(value, revision)) return false
  if (!observeDeletion(deletion)) return false
  if (scope) {
    const [broad, encoded, ...extra] = scope.split(';')
    const entries = encoded?.split(',').map(item => item.split(':')) || []
    if (
      !validRevision(broad) ||
      extra.length ||
      !entries.length ||
      entries.some(
        ([id, version, ...rest]) =>
          !validRevision(id) || id === '0' || !validRevision(version) || rest.length
      )
    ) {
      invalidate('权限范围格式异常')
      return false
    }
    if (
      (broadRevision !== undefined && broadRevision !== broad) ||
      entries.some(([id, version]) => datasets.has(id) && datasets.get(id) !== version) ||
      (unscoped && revision !== undefined && revision !== value)
    ) {
      invalidate('资源或数据集权限版本变化', true, value)
      return false
    }
    broadRevision = broad
    entries.forEach(([id, version]) => datasets.set(id, version))
    if (datasets.size > 256) unscoped = true
  } else {
    // Unknown data dependencies (legacy APIs, links, previews) retain the global guard.
    if ((unscoped || datasets.size > 0) && revision !== undefined && revision !== value) {
      invalidate('全局安全版本变化', true, value)
      return false
    }
    unscoped = true
  }
  revision = value
  return true
}

// Metadata responses establish the publication baseline before charts mount.
export const observeCanvasPublication = (
  scope: string,
  security?: string,
  deletion?: string
): boolean => {
  if (policyRuntimeBlocked()) return false
  const [id, value, ...extra] = scope.split(':')
  if (!validRevision(id) || id === '0' || !validRevision(value) || extra.length) {
    if (listeners.size) invalidate('报表发布版本格式异常')
    return false
  }
  const route = window.location?.hash
  const current = identity()
  if (
    !listeners.size &&
    (publicationRoute !== route ||
      !publicationIdentity?.every((entry, index) => entry === current[index]))
  ) {
    publications.clear()
    publicationSecurity = undefined
    publicationDeletion = undefined
  }
  publicationRoute = route
  publicationIdentity = current
  if (validRevision(security)) publicationSecurity = security
  if (validRevision(deletion)) publicationDeletion = deletion
  const previous = publications.get(id)
  if (previous !== undefined && older(value, previous)) return false
  if (listeners.size && previous !== undefined && previous !== value) {
    invalidate('当前报表发布版本变化', true, value)
    return false
  }
  if (!publications.has(id) && publications.size >= 64) {
    if (listeners.size) invalidate('报表发布范围过大')
    return false
  }
  publications.set(id, value)
  return true
}

const poll = async () => {
  if (!listeners.size || pendingGeneration === generation || blocked) return
  cancelFastRetry()
  const started = generation
  const requestIdentity = identity()
  let retryRotatedSession = false
  pendingGeneration = started
  try {
    const service = await getPolicyService()
    if (started !== generation || !listeners.size || blocked) return
    const ids = [...datasets.keys()]
    const scoped = !unscoped && ids.length > 0 && ids.length <= 256
    const canvasIds = [...publications.keys()]
    type Heartbeat = {
      revision: string
      broad?: string
      datasets?: Record<string, string>
      publications?: string
      deletions?: string
      catalog?: string
    }
    const response = await service<{ data: Heartbeat }, { data: Heartbeat }>({
      url: heartbeatPath + (scoped ? 'scoped-revision' : 'revision'),
      method: scoped ? 'post' : 'get',
      ...(scoped ? { data: ids } : {}),
      headers: {
        'X-DE-Canvas-Policy-Protocol': '3',
        ...(canvasIds.length ? { 'X-DE-Canvas-Publication-Scope': canvasIds.join(',') } : {})
      },
      timeout: 8000,
      handleErrorLocally: true
    })
    if (started !== generation || !listeners.size || blocked) return
    const value = response.data?.revision
    if (!validRevision(value)) throw new Error('Invalid policy revision')
    if (revision !== undefined && older(value, revision)) return
    if (
      (runtimeIdentity?.[2] && !sameIdentity(runtimeIdentity)) ||
      (suspended && !sameIdentity(suspendedIdentity))
    ) {
      invalidate('会话身份变化')
      return
    }
    if (!scoped && !unscoped && datasets.size > 0) {
      // A chart response established a narrower baseline while the first
      // global heartbeat was in flight; verify those scopes on the next poll.
      return
    }
    if (scoped && !unscoped) {
      const broad = response.data?.broad
      const versions = response.data?.datasets
      if (!validRevision(broad) || !versions || ids.some(id => !validRevision(versions[id])))
        throw new Error('Invalid scoped policy revision')
      if (broadRevision !== broad || ids.some(id => datasets.get(id) !== versions[id])) {
        invalidate('心跳检测到资源或数据集权限变化', true, value)
        return
      }
      // A scope added while the heartbeat was in flight was validated by its
      // own response. Never replace or discard its observation here.
      revision = value
    } else if ((unscoped || datasets.size > 0) && revision !== undefined && revision !== value) {
      // Only previously observed data can become stale. A heartbeat baseline alone
      // must not block an empty/new chart editor when another user changes a resource.
      invalidate('心跳检测到全局安全版本变化', true, value)
    } else {
      revision = value
    }
    if (!blocked && canvasIds.length) {
      const observed = new Map(
        (response.data?.publications || '')
          .split(',')
          .filter(Boolean)
          .map(entry => {
            const [id, version, ...extra] = entry.split(':')
            if (!validRevision(id) || !validRevision(version) || extra.length)
              throw new Error('Invalid publication revision')
            return [id, version] as const
          })
      )
      if (observed.size !== canvasIds.length || canvasIds.some(id => !observed.has(id)))
        throw new Error('Missing publication revision')
      for (const id of canvasIds) {
        const next = observed.get(id)!
        const previous = publications.get(id)
        if (previous !== undefined && previous !== next) {
          if (older(next, previous)) return
          invalidate('当前报表发布版本变化', true, next)
          return
        }
      }
    }
    if (deletionRevision !== undefined && !validRevision(response.data?.deletions))
      throw new Error('Missing deletion revision')
    if (blocked || !observeDeletion(response.data?.deletions, true)) return
    retryCount = 0
    if (suspended) resumeEditor()
    // Let the navigation/menus consume the same authenticated heartbeat.
    // Older servers without a broad version still work, but cannot share it.
    const catalog = response.data?.catalog ?? response.data?.broad
    if (!blocked && validRevision(catalog) && typeof CustomEvent !== 'undefined') {
      window.dispatchEvent(new CustomEvent('de-policy-heartbeat', { detail: catalog }))
    }
  } catch (error) {
    if (started !== generation || !listeners.size || blocked) return
    const current = identity()
    // A heartbeat sent with a consumed token can be canceled by the response
    // interceptor. A verified same-session rotation just needs a fresh poll.
    if (
      requestIdentity[2] &&
      requestIdentity[2] !== current[2] &&
      requestIdentity[0] === current[0] &&
      requestIdentity[1] === current[1] &&
      sameIdentity(runtimeIdentity, current)
    ) {
      retryRotatedSession = true
    } else {
      const failure = error as { httpStatus?: number; category?: string } | undefined
      if (
        failure?.httpStatus === 401 ||
        failure?.httpStatus === 403 ||
        failure?.httpStatus === 404 ||
        failure?.category === 'NOT_FOUND' ||
        failure?.category === 'UNAUTHENTICATED' ||
        failure?.category === 'FORBIDDEN'
      ) {
        invalidate('服务端拒绝会话或权限验证')
      } else {
        suspendEditor()
        if (retryableHeartbeat(error)) scheduleFastRetry()
      }
    }
  } finally {
    if (pendingGeneration === started) pendingGeneration = undefined
    if (retryRotatedSession) void poll()
  }
}

const onVisibility = () => {
  if (!document.hidden) void poll()
}
// A restored browser history entry may contain data authorized before logout.
const onPageShow = (event: PageTransitionEvent) => {
  if (event.persisted && listeners.size) invalidate('浏览器恢复历史页面')
}

export const retainPolicyRuntime = (clear: () => void, readOnlyPreview?: () => boolean) => {
  listeners.add(clear)
  if (readOnlyPreview) previewRecovery.set(clear, readOnlyPreview)
  if (blocked) clear()
  if (listeners.size === 1) {
    runtimeIdentity = identity()
    if (
      publicationRoute !== window.location?.hash ||
      !publicationIdentity?.every((entry, index) => entry === runtimeIdentity?.[index])
    ) {
      publications.clear()
      publicationIdentity = undefined
      publicationRoute = undefined
      publicationSecurity = undefined
      publicationDeletion = undefined
    } else if (publicationSecurity !== undefined && publications.size) {
      // Published metadata can arrive before its first component mounts.
      // Keep its authorization baseline for static-only previews as well.
      revision = publicationSecurity
      deletionRevision = publicationDeletion
      unscoped = true
    }
    generation++
    timer = setInterval(() => {
      void poll()
    }, 10000)
    document.addEventListener('visibilitychange', onVisibility)
    window.addEventListener('focus', onVisibility)
    window.addEventListener('pageshow', onPageShow)
    void poll()
  }
  return () => {
    listeners.delete(clear)
    previewRecovery.delete(clear)
    if (listeners.size) return
    // Losing every runtime while data is quarantined cannot establish a
    // trustworthy new baseline. Keep the fail-closed recovery screen.
    if (suspended) invalidate('验证期间图表已卸载')
    generation++
    cancelFastRetry()
    retryCount = 0
    revision = undefined
    runtimeIdentity = undefined
    broadRevision = undefined
    unscoped = false
    datasets.clear()
    publications.clear()
    publicationRoute = undefined
    publicationIdentity = undefined
    publicationSecurity = undefined
    publicationDeletion = undefined
    deletionRevision = undefined
    if (timer !== undefined) clearInterval(timer)
    timer = undefined
    document.removeEventListener('visibilitychange', onVisibility)
    window.removeEventListener('focus', onVisibility)
    window.removeEventListener('pageshow', onPageShow)
  }
}
