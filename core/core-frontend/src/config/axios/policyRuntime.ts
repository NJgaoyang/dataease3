// Shared by mounted built-in chart runtimes, not by persisted draft data.
const listeners = new Set<() => void>()
let revision: string | undefined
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
  }
  // Never navigate from a timer or a query response. Keep stale data hidden
  // until the user explicitly revalidates, preserving the in-memory editor.
}

export const observePolicyRevision = (value: string) => {
  if (!listeners.size || blocked || !/^[0-9]+$/.test(value)) return
  if (revision !== undefined && revision !== value) {
    invalidate()
    return
  }
  revision = value
}

const poll = async () => {
  if (!listeners.size || pendingGeneration === generation || blocked) return
  const started = generation
  pendingGeneration = started
  try {
    const { service } = await import('./service')
    if (started !== generation || !listeners.size || blocked) return
    const response = await service<{ data: { revision: string } }, { data: { revision: string } }>({
      url: '/community/query-policy/revision',
      method: 'get',
      timeout: 8000,
      handleErrorLocally: true
    })
    if (started === generation && listeners.size) {
      const value = response.data?.revision
      if (typeof value !== 'string' || !/^[0-9]+$/.test(value))
        throw new Error('Invalid policy revision')
      observePolicyRevision(value)
    }
  } catch (error) {
    // This standalone distribution ships the heartbeat with the frontend.
    // Even the first failed verification cannot establish authorization.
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
    if (timer !== undefined) clearInterval(timer)
    timer = undefined
    document.removeEventListener('visibilitychange', onVisibility)
    window.removeEventListener('focus', onVisibility)
    window.removeEventListener('pageshow', onPageShow)
  }
}
