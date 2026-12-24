type MiniProgramApi = {
  getEnv: (callback: (result: { miniprogram: boolean }) => void) => void
  navigateTo: (options: { url: string; success: () => void; fail: () => void }) => void
}
type MiniWindow = Window & {
  __wxjs_environment?: string
  wx?: { miniProgram?: MiniProgramApi }
}

const miniWindow = () => window as MiniWindow
const marker = 'de-mini-program-view'
const pathKey = 'de-mini-program-preview-path'
const mobilePage = () => window.location.pathname.endsWith('/mobile.html')

export const isMiniProgramEnvironment = () =>
  miniWindow().__wxjs_environment === 'miniprogram' || /miniProgram/i.test(navigator.userAgent)

export const isMiniProgramView = () =>
  mobilePage() && (isMiniProgramEnvironment() || sessionStorage.getItem(marker) === '1')

export const validMiniProgramPath = (value: unknown): value is string =>
  typeof value === 'string' &&
  value.length <= 180 &&
  /^\/(?:[A-Za-z0-9_-]+\/)+[A-Za-z0-9_-]+$/.test(value)

export const hasNativeReportPage = () => {
  try {
    return validMiniProgramPath(sessionStorage.getItem(pathKey))
  } catch {
    return false
  }
}

// The signed SSO redirect can choose the host application's registered preview page.
// This flag changes UI/navigation only; it never grants a resource permission.
const redirectQuery = (redirect: unknown) =>
  new URLSearchParams(typeof redirect === 'string' ? redirect.split('?')[1] || '' : '')

export const isMiniProgramLogin = (redirect: unknown) =>
  isMiniProgramEnvironment() || redirectQuery(redirect).get('miniProgram') === '1'

export const configureMiniProgramView = (redirect: unknown, mobileTarget = mobilePage()) => {
  sessionStorage.removeItem(marker)
  sessionStorage.removeItem(pathKey)
  if (!mobileTarget) return
  const query = redirectQuery(redirect)
  const mini = isMiniProgramLogin(redirect)
  if (!mini) return
  sessionStorage.setItem(marker, '1')
  const path = query.get('miniProgramPreviewPath')
  if (validMiniProgramPath(path)) sessionStorage.setItem(pathKey, path)
}

export const miniProgramPreviewUrl = (path: string, id: string) => {
  if (!validMiniProgramPath(path) || !/^[1-9][0-9]{0,18}$/.test(id))
    throw new Error('Invalid mini program preview destination')
  return path + '?dvId=' + encodeURIComponent(id)
}

let sdkFlight: Promise<MiniProgramApi> | undefined

const loadMiniProgramApi = (): Promise<MiniProgramApi> => {
  const existing = miniWindow().wx?.miniProgram
  if (existing?.getEnv && existing?.navigateTo) return Promise.resolve(existing)
  if (sdkFlight) return sdkFlight
  sdkFlight = new Promise<MiniProgramApi>((resolve, reject) => {
    const script = document.createElement('script')
    // Official WeChat SDK, loaded only on an explicit mini-program navigation.
    script.src = 'https://res.wx.qq.com/open/js/jweixin-1.6.0.js'
    script.async = true
    script.referrerPolicy = 'no-referrer'
    const timeout = window.setTimeout(() => {
      script.remove()
      reject(new Error('WeChat bridge unavailable'))
    }, 5000)
    script.onload = () => {
      clearTimeout(timeout)
      const api = miniWindow().wx?.miniProgram
      if (api?.getEnv && api?.navigateTo) resolve(api)
      else reject(new Error('WeChat bridge unavailable'))
    }
    script.onerror = () => {
      clearTimeout(timeout)
      script.remove()
      reject(new Error('WeChat bridge unavailable'))
    }
    document.head.appendChild(script)
  }).catch(error => {
    sdkFlight = undefined
    throw error
  })
  return sdkFlight
}

// Never pass JWTs, tickets or the external application's secret to the native page.
export const openMiniProgramDashboard = async (id: string): Promise<boolean> => {
  // A WebView can host the list and detail on its own. Only a signed redirect
  // specifying a registered host page opts into native navigation.
  const path = sessionStorage.getItem(pathKey)
  if (!validMiniProgramPath(path)) return false
  // The signed presentation flag is not proof of a native WeChat environment.
  // In an ordinary browser do not load the SDK or attempt native navigation.
  const environment = isMiniProgramEnvironment()
  const existing = miniWindow().wx?.miniProgram
  if (!environment && !(existing?.getEnv && existing?.navigateTo)) return false
  const api = await loadMiniProgramApi()
  const url = miniProgramPreviewUrl(path, id)
  return new Promise<boolean>((resolve, reject) => {
    let settled = false
    const finish = (error?: Error, opened = true) => {
      if (settled) return
      settled = true
      clearTimeout(timer)
      if (error) reject(error)
      else resolve(opened)
    }
    const timer = window.setTimeout(() => finish(new Error('WeChat navigation timed out')), 5000)
    api.getEnv(result => {
      if (settled) return
      if (!result.miniprogram) {
        if (environment) finish(new Error('Not a mini program'))
        else finish(undefined, false)
        return
      }
      api.navigateTo({
        url,
        success: () => finish(),
        fail: () => finish(new Error('Mini program preview page unavailable'))
      })
    })
  })
}

export const showMiniProgramExpired = () => {
  if (!isMiniProgramView()) return false
  window.history.replaceState(null, '', window.location.pathname + '#/session-expired')
  window.location.reload()
  return true
}

// Restrict this recovery to the authenticated mobile report routes; shared-link and
// PC flows keep their original recovery paths.
export const isMobileReportRoute = () =>
  mobilePage() && /^#\/(?:index|panel\/mobile)(?:\?|$)/.test(window.location.hash)

export const recoverMobileReportSession = () => {
  if (!isMobileReportRoute()) return false
  if (showMiniProgramExpired()) return true
  window.history.replaceState(null, '', window.location.pathname + '#/login')
  window.location.reload()
  return true
}
