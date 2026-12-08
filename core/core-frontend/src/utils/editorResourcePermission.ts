import request from '@/config/axios'
import { captureAuthScope } from '@/utils/authSessionScope'

export type EditorAccess = 'allowed' | 'denied' | 'unavailable'

// checkCanvasChange authorizes MANAGE through VisualizationResourceGuard before
// comparing content IDs. Both version outcomes confirm permission, not freshness.
export const probeEditorAccess = async (id: string): Promise<EditorAccess> => {
  try {
    const result = await request.post({
      url: '/dataVisualization/checkCanvasChange',
      data: { id, contentId: 'permission-check' },
      handleErrorLocally: true
    })
    return ['Success', 'Repeat'].includes(result?.data) ? 'allowed' : 'unavailable'
  } catch (error) {
    const failure = error as {
      httpStatus?: number
      category?: string
      code?: string | number
    }
    if (
      [401, 403].includes(failure?.httpStatus) ||
      ['FORBIDDEN', 'UNAUTHENTICATED'].includes(failure?.category) ||
      String(failure?.code) === '70001'
    )
      return 'denied'
    return 'unavailable'
  }
}

interface EditorTarget {
  id: string
  opt?: string
}

// Cross-window caches are hints only. In particular, another window can clear
// the resource tree before loading its next snapshot; that is not revocation.
export const watchEditorAccess = (
  key: 'panel-weight' | 'screen-weight',
  currentTarget: () => EditorTarget | undefined,
  onDenied: (id: string) => void,
  probe = probeEditorAccess,
  scope = captureAuthScope()
) => {
  let stopped = false
  let timer: ReturnType<typeof setTimeout> | undefined
  let running = false
  let dirty = false
  const run = async () => {
    if (stopped || running) return
    const target = currentTarget()
    if (!target?.id) return
    if (!scope()) {
      onDenied(target.id)
      return
    }
    running = true
    dirty = false
    try {
      const result = await probe(target.id)
      const current = currentTarget()
      if (
        !stopped &&
        current?.id === target.id &&
        current?.opt === target.opt &&
        (!scope() || result === 'denied')
      )
        onDenied(target.id)
    } finally {
      running = false
      if (!stopped && dirty) schedule()
    }
  }
  const schedule = () => {
    if (stopped) return
    dirty = true
    if (running) return
    clearTimeout(timer)
    timer = setTimeout(() => void run(), 120)
  }
  const storage = (event: StorageEvent) => {
    if (
      event.key === null ||
      (event.key === key && event.oldValue !== event.newValue) ||
      /user\.(token|uid|oid)$/.test(event.key || '')
    )
      schedule()
  }
  window.addEventListener('storage', storage)
  window.addEventListener('de-permission-invalidated', schedule)
  // Also covers genuine server-side revocation when no tree cache is refreshed.
  const interval = setInterval(schedule, 15000)
  return () => {
    stopped = true
    clearTimeout(timer)
    clearInterval(interval)
    window.removeEventListener('storage', storage)
    window.removeEventListener('de-permission-invalidated', schedule)
  }
}
