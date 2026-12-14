import { useCache } from '@/hooks/web/useCache'
import { captureAuthScope } from '@/utils/authSessionScope'

type EditorWindow = { window: Window; current: () => boolean; pendingUntil: number }
const editors = new Map<string, EditorWindow>()

// Keep a handle in this application instance. Do not navigate a live editor
// to the same URL: even a same-URL navigation can discard unsaved state.
export const openReportEditor = (
  url: string,
  type: unknown,
  resourceId: unknown,
  openType: string
) => {
  const id =
    typeof resourceId === 'string'
      ? resourceId
      : typeof resourceId === 'number' && Number.isSafeInteger(resourceId)
      ? String(resourceId)
      : ''
  if (
    openType !== '_blank' ||
    (type !== 'dashboard' && type !== 'dataV') ||
    !/^[1-9][0-9]{0,18}$/.test(id)
  ) {
    return window.open(url, openType)
  }
  const { wsCache } = useCache()
  const uid = wsCache.get('user.uid')
  const oid = wsCache.get('user.oid')
  if (!uid || !oid || !wsCache.get('user.token')) return window.open(url, openType)
  const target = new URL(url, window.location.href)
  const route = type === 'dataV' ? '#/dvCanvas' : '#/dashboard'
  const param = type === 'dataV' ? 'dvId' : 'resourceId'
  const matches = (candidate: URL) => {
    const [path, query] = candidate.hash.split('?')
    return (
      candidate.origin === target.origin &&
      candidate.pathname === target.pathname &&
      path === route &&
      new URLSearchParams(query).get(param) === id
    )
  }
  if (target.origin !== window.location.origin || !matches(target))
    return window.open(url, openType)

  if (matches(new URL(window.location.href))) return window

  // Clean up abandoned handles; never reuse after login or organization changes.
  for (const [key, editor] of editors) {
    if (editor.window.closed || !editor.current()) editors.delete(key)
  }
  const key = JSON.stringify([uid, oid, type, id])
  const existing = editors.get(key)
  if (existing) {
    try {
      const href = existing.window.location.href
      // A newly opened window may still be on about:blank during a rapid double-click.
      if (
        matches(new URL(href)) ||
        (href === 'about:blank' && Date.now() < existing.pendingUntil)
      ) {
        if (href !== 'about:blank') existing.pendingUntil = 0
        try {
          existing.window.focus()
        } catch {
          // Browsers can decline focus; that must not create another editor.
        }
        return existing.window
      }
    } catch {
      // The user navigated to a different origin; do not take over that tab.
    }
    editors.delete(key)
  }
  const opened = window.open(target.href, '_blank')
  if (opened)
    editors.set(key, {
      window: opened,
      current: captureAuthScope(),
      pendingUntil: Date.now() + 5000
    })
  return opened
}
