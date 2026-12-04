// Shared by mounted built-in chart runtimes, not by persisted draft data.
const listeners = new Set<() => void>()
let revision: string | undefined
let broadRevision: string | undefined
let unscoped = false
const datasets = new Map<string, string>()

const validRevision = (value: unknown): value is string =>
  typeof value === 'string' && /^(0|[1-9][0-9]*)$/.test(value)
const older = (a: string, b: string) =>
  a.length < b.length || (a.length === b.length && a < b)
const heartbeatPath = '/community/query-policy/'
let blocked = false
let timer: ReturnType<typeof setInterval> | undefined
let pendingGeneration: number | undefined
let generation = 0

export const policyRuntimeBlocked = () => blocked

const invalidate = () => {
  if (blocked) return
  blocked = true
  for (const clear of listeners) {
    try {
      clear()
    } catch {
      /* one chart must not prevent clearing the others */
    }
  }
  // Hide rendered data before navigating, including legacy DOM or canvas snapshots.
  // A canceled beforeunload must not reveal the previously authorized data again.
  const body = document.body
  if (body) {
    for (const child of Array.from(body.children)) {
      if (child instanceof HTMLElement || child instanceof SVGElement) child.style.display = 'none'
      if (child instanceof HTMLElement) child.inert = true
    }
    const notice = document.createElement('div')
    notice.style.cssText =
      'position:fixed;inset:0;z-index:2147483647;background:white;color:#303133;display:grid;place-content:center;text-align:center;visibility:visible;pointer-events:auto'
    const message = document.createElement('p')
    message.textContent = '权限或会话需要重新验证。编辑内容仍保留，确认草稿写入后可安全刷新。'
    const reload = document.createElement('button')
    reload.textContent = '保存本地草稿并重新验证'
    reload.onclick = async () => {
      reload.disabled = true
      try {
        const { preserveEditorDraft } = await import('@/utils/preserveEditorDraft')
        if (!(await preserveEditorDraft())) {
          message.textContent = '本地草稿尚未写入成功，请重试，当前编辑内容仍保留在内存中。'
          return
        }
        window.location.reload()
      } finally {
        reload.disabled = false
      }
    }
    notice.append(message, reload)
    body.append(notice)
    // Persist independently of navigation; the user can retry a failed write.
    void import('@/utils/preserveEditorDraft')
      .then(({ preserveEditorDraft }) => preserveEditorDraft())
      .catch(() => {})
  }
  // Never navigate from a timer or a query response. Keep stale data hidden
  // until the user explicitly revalidates, preserving the in-memory editor.
}

// Return false for obsolete responses; a delayed response must never reset a
// newer observation or resurrect previously authorized data.
export const observePolicyRevision = (value: string, scope?: string): boolean => {
  if (blocked) return false
  if (!listeners.size || !validRevision(value)) return true
  if (revision !== undefined && older(value, revision)) return false
  if (scope) {
    const [broad, encoded, ...extra] = scope.split(';')
    const entries = encoded?.split(',').map(item => item.split(':')) || []
    if (
      !validRevision(broad) ||
      extra.length ||
      !entries.length ||
      entries.some(([id, version, ...rest]) => !validRevision(id) || id === '0' || !validRevision(version) || rest.length)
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
    if (scoped && !unscoped) {
      const broad = response.data?.broad
      const versions = response.data?.datasets
      if (!validRevision(broad) || !versions || ids.some(id => !validRevision(versions[id])))
        throw new Error('Invalid scoped policy revision')
      if (
        broadRevision !== broad ||
        ids.some(id => datasets.get(id) !== versions[id])
      ) {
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
  } catch {
    if (started === generation && listeners.size) invalidate()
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
