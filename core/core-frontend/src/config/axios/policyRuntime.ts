import { useCache } from '@/hooks/web/useCache'

// Shared by mounted built-in chart runtimes, not by persisted draft data.
const listeners = new Set<() => void>()
let revision: string | undefined
let broadRevision: string | undefined
let unscoped = false
const datasets = new Map<string, string>()

const validRevision = (value: unknown): value is string =>
  typeof value === 'string' && /^(0|[1-9][0-9]*)$/.test(value)
const older = (a: string, b: string) => a.length < b.length || (a.length === b.length && a < b)
const heartbeatPath = '/community/query-policy/'
let blocked = false
let timer: ReturnType<typeof setInterval> | undefined
let pendingGeneration: number | undefined
let generation = 0

let suspended = false
let suspendedIdentity: unknown[] | undefined
let notice: HTMLDivElement | undefined
let noticeMessage: HTMLParagraphElement | undefined
let retryButton: HTMLButtonElement | undefined
let hiddenObserver: MutationObserver | undefined
const hidden = new Map<HTMLElement | SVGElement, { display: string; inert?: boolean }>()

const identity = () => {
  const { wsCache } = useCache()
  return [wsCache.get('user.uid'), wsCache.get('user.oid'), wsCache.get('user.token')]
}
const sameIdentity = (before: unknown[] | undefined) =>
  !!before && !!before[2] && before.every((value, index) => value === identity()[index])

export const policyRuntimeBlocked = () => blocked || suspended

const hideRenderedData = () => {
  if (!document.body || notice) return
  const body = document.body
  const cover = document.createElement('div')
  notice = cover
  cover.style.cssText =
    'position:fixed;inset:0;z-index:2147483647;background:white;color:#303133;display:grid;place-content:center;text-align:center;visibility:visible;pointer-events:auto'
  noticeMessage = document.createElement('p')
  retryButton = document.createElement('button')
  retryButton.textContent = '重试权限验证'
  retryButton.onclick = () => void poll()
  const reload = document.createElement('button')
  reload.textContent = '保存本地草稿并重新验证'
  reload.onclick = async () => {
    reload.disabled = true
    try {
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
  cover.append(noticeMessage, retryButton, reload)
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

const invalidate = () => {
  if (blocked) return
  blocked = true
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
  if (noticeMessage)
    noticeMessage.textContent = '权限或会话需要重新验证。编辑内容仍保留，确认草稿写入后可安全刷新。'
  checkpoint()
}

// Failed verification is not evidence of a policy change. Hide old data and
// reject in-flight responses until the SAME session and policy are verified.
const suspendEditor = () => {
  if (blocked || suspended) return
  if (revision === undefined || !identity()[2]) {
    invalidate()
    return
  }
  suspendedIdentity = identity()
  suspended = true
  hideRenderedData()
  if (noticeMessage)
    noticeMessage.textContent =
      '暂时无法验证权限，数据已隐藏。验证成功且权限未变化时，将原地恢复编辑。'
  checkpoint()
}

// Return false for obsolete responses; a delayed response must never reset a
// newer observation or resurrect previously authorized data.
export const observePolicyRevision = (value: string, scope?: string): boolean => {
  if (policyRuntimeBlocked()) return false
  if (!listeners.size || !validRevision(value)) return true
  if (revision !== undefined && older(value, revision)) return false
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
      invalidate()
      return false
    }
    if (
      (broadRevision !== undefined && broadRevision !== broad) ||
      entries.some(([id, version]) => datasets.has(id) && datasets.get(id) !== version) ||
      (unscoped && revision !== undefined && revision !== value)
    ) {
      invalidate()
      return false
    }
    broadRevision = broad
    entries.forEach(([id, version]) => datasets.set(id, version))
    if (datasets.size > 256) unscoped = true
  } else {
    // Unknown data dependencies (legacy APIs, links, previews) retain the global guard.
    if (revision !== undefined && revision !== value) {
      invalidate()
      return false
    }
    unscoped = true
  }
  revision = value
  return true
}

const poll = async () => {
  if (!listeners.size || pendingGeneration === generation || blocked) return
  const started = generation
  pendingGeneration = started
  try {
    const { service } = await import('./service')
    if (started !== generation || !listeners.size || blocked) return
    const ids = [...datasets.keys()]
    const scoped = !unscoped && ids.length > 0 && ids.length <= 256
    type Heartbeat = { revision: string; broad?: string; datasets?: Record<string, string> }
    const response = await service<{ data: Heartbeat }, { data: Heartbeat }>({
      url: heartbeatPath + (scoped ? 'scoped-revision' : 'revision'),
      method: scoped ? 'post' : 'get',
      ...(scoped ? { data: ids } : {}),
      timeout: 8000,
      handleErrorLocally: true
    })
    if (started !== generation || !listeners.size || blocked) return
    const value = response.data?.revision
    if (!validRevision(value)) throw new Error('Invalid policy revision')
    if (revision !== undefined && older(value, revision)) return
    if (suspended && !sameIdentity(suspendedIdentity)) {
      invalidate()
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
        invalidate()
        return
      }
      // A scope added while the heartbeat was in flight was validated by its
      // own response. Never replace or discard its observation here.
      revision = value
    } else if (revision !== undefined && revision !== value) {
      // The first heartbeat is only a baseline, not an unscoped data response.
      invalidate()
    } else {
      revision = value
    }
    if (suspended) resumeEditor()
  } catch {
    if (started === generation && listeners.size) suspendEditor()
  } finally {
    if (pendingGeneration === started) pendingGeneration = undefined
  }
}

const onVisibility = () => {
  if (!document.hidden) void poll()
}
// A restored browser history entry may contain data authorized before logout.
const onPageShow = (event: PageTransitionEvent) => {
  if (event.persisted && listeners.size) invalidate()
}

export const retainPolicyRuntime = (clear: () => void) => {
  listeners.add(clear)
  if (blocked) clear()
  if (listeners.size === 1) {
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
    if (listeners.size) return
    // Losing every runtime while data is quarantined cannot establish a
    // trustworthy new baseline. Keep the fail-closed recovery screen.
    if (suspended) invalidate()
    generation++
    revision = undefined
    broadRevision = undefined
    unscoped = false
    datasets.clear()
    if (timer !== undefined) clearInterval(timer)
    timer = undefined
    document.removeEventListener('visibilitychange', onVisibility)
    window.removeEventListener('focus', onVisibility)
    window.removeEventListener('pageshow', onPageShow)
  }
}
