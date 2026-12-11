import router from './router'
import { useUserStoreWithOut } from '@/store/modules/user'
import { useAppStoreWithOut } from '@/store/modules/app'
import { isNavigationFailure, NavigationFailureType, type RouteRecordRaw } from 'vue-router_2'
import {
  startupFailed,
  startupReady,
  startupIsReady,
  retryStartupRead,
  optionalStartupConfig
} from '@/utils/startupRecovery'
import { getCachedDefaultSettings } from '@/api/common'
import { useNProgress } from '@/hooks/web/useNProgress'
import { usePermissionStoreWithOut, pathValid, getFirstAuthMenu } from '@/store/modules/permission'
import { usePageLoading } from '@/hooks/web/usePageLoading'
import { useCache } from '@/hooks/web/useCache'
import { isMobile, checkPlatform, isLarkPlatform, isPlatformClient } from '@/utils/utils'
import { isResponsiveReportEntry, useDesktopReportLayout } from '@/utils/mobileReportLayout'
import { isMiniProgramEnvironment } from '@/utils/miniProgramNavigation'
import { interactiveStoreWithOut } from '@/store/modules/interactive'
import { useAppearanceStoreWithOut } from '@/store/modules/appearance'
import { useEmbedded } from '@/store/modules/embedded'
import { useLoading } from '@/hooks/web/useLoading'
import { ElMessage, ElMessageBox } from 'element-plus-secondary'
import { captureAuthScope } from '@/utils/authSessionScope'
import { presentError } from '@/config/axios/errorPresenter'
import { hasPolicyRuntime, policyRuntimeBlocked } from '@/config/axios/policyRuntime'
import {
  preparePermissionBootstrap,
  permissionRouteSnapshot,
  isCatalogOnlyRefresh,
  recoverColdPermissionSession,
  readPermissionBootstrap,
  readPermissionRevision,
  type PermissionBootstrap
} from '@/api/permissionBootstrap'
const { wsCache } = useCache()
const permissionStore = usePermissionStoreWithOut()
const interactiveStore = interactiveStoreWithOut()
const userStore = useUserStoreWithOut()
const appStore = useAppStoreWithOut()

const { start, done } = useNProgress()
const { open } = useLoading()
const { loadStart, loadDone } = usePageLoading()

const whiteList = ['/login', '/de-link', '/chart-view', '/admin-login', '/401'] // 不重定向白名单
const embeddedWindowWhiteList = ['/dvCanvas', '/dashboard', '/preview', '/dataset-embedded-form']
const embeddedRouteWhiteList = ['/dataset-embedded', '/dataset-form', '/dataset-embedded-form']

let routeDisposers: (() => void)[] = []
let permissionScope: (() => boolean) | undefined
let permissionRevision: string | undefined
let installedRouteSnapshot: string | undefined
let installedPolicySnapshot: PermissionBootstrap | undefined
let permissionGeneration = 0
let lastPermissionCheck = 0
let permissionFlight: Promise<boolean> | undefined
let permissionFailure: unknown

const clearPermissionState = () => {
  installedRouteSnapshot = undefined
  installedPolicySnapshot = undefined
  routeDisposers.forEach(remove => remove())
  routeDisposers = []
  const path = permissionStore.getCurrentPath
  permissionStore.clear()
  permissionStore.setCurrentPath(path)
  interactiveStore.clear()
  userStore.clearRoleFlags()
}

const invalidatePermissions = () => {
  permissionGeneration++
  permissionFlight = undefined
  permissionScope = undefined
  permissionRevision = undefined
  permissionFailure = undefined
  lastPermissionCheck = 0
  clearPermissionState()
}

const refreshPermissions = (
  isDesktop: boolean,
  force = false,
  initialBootstrap?: PermissionBootstrap
): Promise<boolean> => {
  if (!permissionScope?.()) {
    invalidatePermissions()
    permissionScope = captureAuthScope()
  }
  if (permissionFlight) return permissionFlight
  if (!force && permissionStore.getIsAddRouters && Date.now() - lastPermissionCheck < 10000)
    return Promise.resolve(true)
  const generation = permissionGeneration
  const scope = permissionScope
  const isCurrent = () => generation === permissionGeneration && scope()
  const promise = (async () => {
    try {
      permissionFailure = undefined
      if (permissionStore.getIsAddRouters) {
        const revision = await readPermissionRevision()
        if (!isCurrent()) return false
        if (permissionRevision === revision) {
          lastPermissionCheck = Date.now()
          return true
        }
      }
      const bootstrap = initialBootstrap ?? (await readPermissionBootstrap())
      if (!isCurrent()) return false
      const revision = bootstrap.broad
      const snapshot = permissionRouteSnapshot(bootstrap, isDesktop)
      const keepRoutes = permissionStore.getIsAddRouters && installedRouteSnapshot === snapshot
      const catalogOnly = keepRoutes && isCatalogOnlyRefresh(installedPolicySnapshot, bootstrap)
      if (!keepRoutes) clearPermissionState()
      else if (!catalogOnly) {
        // Invalidate old resource data and pending reads, without unregistering
        // the verified menu routes. Existing tree watchers reload when ready.
        permissionStore.setIsAddRouters(false)
        interactiveStore.clear()
      }
      // Always refresh verified identity flags and resource trees. Only the
      // identical authorized menu definitions may retain their mounted routes.
      await userStore.refreshRoleFlags(isCurrent, bootstrap.user)
      if (!isCurrent()) return false
      if (!keepRoutes) {
        const routers = bootstrap.menus.filter(item => !isDesktop || item.name !== 'system')
        routers.forEach(item => {
          item['top'] = true
        })
        await permissionStore.generateRoutes(routers)
        if (!isCurrent()) return false
        routeDisposers = permissionStore.getAddRouters.map(route =>
          router.addRoute(route as unknown as RouteRecordRaw)
        )
      }
      await interactiveStore.initInteractive(true, isCurrent)
      if (!isCurrent()) return false
      if ((await readPermissionRevision()) !== revision) {
        throw { httpStatus: 409, code: 50005 }
      }
      if (!isCurrent()) return false
      if (catalogOnly) {
        // Recheck all security generations before preserving the mounted view.
        const verified = await readPermissionBootstrap()
        if (!isCurrent()) return false
        if (
          verified.broad !== revision ||
          verified.security !== bootstrap.security ||
          verified.policyBroad !== bootstrap.policyBroad ||
          verified.deletions !== bootstrap.deletions ||
          permissionRouteSnapshot(verified, isDesktop) !== snapshot
        ) {
          throw { httpStatus: 409, code: 50005 }
        }
      }
      installedRouteSnapshot = snapshot
      installedPolicySnapshot = bootstrap
      permissionRevision = revision
      lastPermissionCheck = Date.now()
      permissionStore.setIsAddRouters(true)
      if (catalogOnly) interactiveStore.notifyCatalogChanged()
      return true
    } catch (error) {
      if (isCurrent()) {
        permissionFailure = error
        clearPermissionState()
        permissionRevision = undefined
      }
      return false
    }
  })()
  permissionFlight = promise
  void promise.finally(() => {
    if (permissionFlight === promise) permissionFlight = undefined
  })
  return promise
}

let backgroundPermissionFlight: Promise<void> | undefined
const refreshBackgroundPermissions = () => {
  if (backgroundPermissionFlight || !startupIsReady()) return
  const isCurrent = captureAuthScope()
  const flight = retryStartupRead(async () => {
    if (!(await refreshPermissions(!!appStore.getDesktop, true))) {
      throw permissionFailure ?? new Error('Permission initialization incomplete')
    }
  }, isCurrent)
    .catch(() => {
      if (isCurrent() && !policyRuntimeBlocked()) startupFailed('permission', true)
    })
    .finally(() => {
      if (backgroundPermissionFlight === flight) backgroundPermissionFlight = undefined
    })
  backgroundPermissionFlight = flight
}
window.addEventListener('de-permission-invalidated', invalidatePermissions)
window.addEventListener('de-policy-heartbeat', event => {
  const broad = (event as CustomEvent<string>).detail
  if (
    !wsCache.get('user.token') ||
    router.currentRoute.value.path.startsWith('/de-link/') ||
    policyRuntimeBlocked()
  )
    return
  if (permissionScope?.() && permissionRevision === broad && permissionStore.getIsAddRouters) {
    lastPermissionCheck = Date.now()
    return
  }
  refreshBackgroundPermissions()
})
const refreshVisiblePermissions = () => {
  if (
    document.hidden ||
    !wsCache.get('user.token') ||
    router.currentRoute.value.path.startsWith('/de-link/') ||
    !userStore.getUid ||
    hasPolicyRuntime() ||
    policyRuntimeBlocked()
  )
    return
  refreshBackgroundPermissions()
}
window.addEventListener('focus', refreshVisiblePermissions)
window.addEventListener('online', refreshVisiblePermissions)
document.addEventListener('visibilitychange', refreshVisiblePermissions)
window.setInterval(refreshVisiblePermissions, 10000)

router.beforeEach(async (to, from, next) => {
  const appearanceStore = useAppearanceStoreWithOut()
  if (['/chart-view'].includes(to.path) || to.path.startsWith('/de-link/')) {
    open()
  }
  start()
  loadStart()
  // The public one-time ticket exchange must not initialize the old session or discard the hash.
  if (to.path === '/authorization') {
    if (!useDesktopReportLayout() || isMiniProgramEnvironment()) {
      const base = window.location.pathname.replace(/index\.html$/, '').replace(/\/$/, '')
      window.location.replace(base + '/mobile.html#' + to.fullPath)
      return
    }
    next()
    return
  }
  // 分页组件内嵌的 tab（TabScreenPreview 的 iframe）会带 embeddedTab=true，
  // 标识当前 SPA 运行在分页组件的内嵌 iframe 中，用于导出等场景下的差异化处理
  if (to.query.embeddedTab === 'true') {
    appStore.setEmbeddedTab(true)
  }
  const platform = checkPlatform()
  let isDesktop = wsCache.get('app.desktop')
  if (isDesktop === null) {
    await appStore.setAppModel()
    isDesktop = appStore.getDesktop
  }
  const responsiveEntry = isResponsiveReportEntry(to.path)
  const reportEntry = responsiveEntry
    ? !useDesktopReportLayout() || isMiniProgramEnvironment()
    : isMobile()
  if (reportEntry && !['/chart-view'].includes(to.path)) {
    done()
    loadDone()
    if (to.name === 'link') {
      let linkQuery = ''
      if (Object.keys(to.query)) {
        const tempQuery = Object.keys(to.query)
          .map(key => key + '=' + to.query[key])
          .join('&')
        if (tempQuery) {
          linkQuery = '?' + tempQuery
        }
      }
      let pathname = window.location.pathname
      pathname = pathname.replace('casbi/', '')
      pathname = pathname.replace('oidc/', '')
      pathname = pathname.substring(0, pathname.length - 1)
      const prefix = window.origin + pathname
      let toPath = to.fullPath
      if (toPath.includes('?')) {
        toPath = to.fullPath.substring(0, to.fullPath.lastIndexOf('?'))
      }
      window.location.href = (prefix + '/mobile.html#' + toPath + linkQuery).replace(/\+/g, '%2B')
    } else if (
      wsCache.get('user.token') ||
      isDesktop ||
      (!isPlatformClient() && !isLarkPlatform())
    ) {
      const pathname = window.location.pathname.replace(/index\.html$/, '').replace(/\/$/, '')
      let url = window.origin + pathname + '/mobile.html#/index'
      if (location.hash?.startsWith('#/preview')) {
        url = window.origin + pathname + '/mobile.html' + location.hash
      }
      if (window.location.search) {
        // 新窗口认证信息位于 search，重定向后仍须放在 hash 前，不能混入跳转参数。
        const hashIndex = url.indexOf('#')
        url = `${url.slice(0, hashIndex)}${window.location.search}${url.slice(hashIndex)}`
      }
      window.location.href = url
      return
    }
  }
  // The landing page and login do not render custom chart fonts. Keep font
  // initialization on actual visual/editor routes to avoid changing canvas timing.
  const needsFontList = !/^(\/workbranch(?:\/|$)|\/login$|\/admin-login$|\/401$)/.test(to.path)
  const [, , , defaultSort] = await Promise.all([
    optionalStartupConfig(() => appearanceStore.setAppearance(), undefined),
    needsFontList
      ? optionalStartupConfig(() => appearanceStore.setFontList(), undefined)
      : Promise.resolve(),
    appStore.setCommunityCapabilities(),
    optionalStartupConfig(() => getCachedDefaultSettings(), {})
  ])
  wsCache.set('TreeSort-backend', defaultSort['basic.defaultSort'] ?? '1')
  wsCache.set('open-backend', defaultSort['basic.defaultOpen'] ?? '0')
  wsCache.set('embeddedExportMode-backend', defaultSort['basic.embeddedExportMode'] ?? 'sync')
  if ((wsCache.get('user.token') || isDesktop) && !to.path.startsWith('/de-link/')) {
    let initialBootstrap: PermissionBootstrap | undefined
    if (!userStore.getUid) {
      const isCurrent = captureAuthScope()
      try {
        if (!isDesktop && to.path !== '/login') {
          // Profile hydration changes the session scope; retry only the
          // server read before hydration, not the identity write.
          const bootstrap = await retryStartupRead(readPermissionBootstrap, isCurrent)
          initialBootstrap = await preparePermissionBootstrap(
            isCurrent,
            user => userStore.setUser(user),
            bootstrap
          )
          if (!initialBootstrap) {
            done()
            loadDone()
            next(false)
            return
          }
        } else if (!(await userStore.setUser())) {
          done()
          loadDone()
          next(false)
          return
        }
      } catch (error) {
        done()
        loadDone()
        if (!isCurrent()) {
          next(false)
          return
        }
        if (
          !from.matched.length &&
          recoverColdPermissionSession(error, isCurrent, () => userStore.clear())
        ) {
          next({ path: '/login', query: { redirect: to.fullPath }, replace: true })
          return
        }
        presentError(error)
        if (!startupIsReady()) startupFailed('permission')
        next(false)
        return
      }
    }
    if (to.path === '/login') {
      next({ path: '/workbranch/index' })
    } else {
      permissionStore.setCurrentPath(to.path)
      const initialized = permissionStore.getIsAddRouters
      const isCurrent = captureAuthScope()
      let firstAttempt = true
      try {
        await retryStartupRead(async () => {
          const initial = firstAttempt
          firstAttempt = false
          if (
            !(await refreshPermissions(
              !!isDesktop,
              !initial,
              initial ? initialBootstrap : undefined
            ))
          ) {
            throw permissionFailure ?? new Error('Permission initialization incomplete')
          }
        }, isCurrent)
      } catch (error) {
        done()
        loadDone()
        if (!isCurrent()) {
          next(false)
          return
        }
        if (
          !from.matched.length &&
          recoverColdPermissionSession(error, isCurrent, () => userStore.clear())
        ) {
          next({ path: '/login', query: { redirect: to.fullPath }, replace: true })
          return
        }
        if (!policyRuntimeBlocked()) startupFailed('permission', true)
        next(false)
        return
      }
      const resolved = router.resolve(to.fullPath)
      if (
        initialized &&
        resolved.matched.length === to.matched.length &&
        resolved.matched.every((record, index) => record === to.matched[index])
      ) {
        let str = ''
        if (((from.query.redirect as string) || '?').split('?')[0] === to.path) {
          str = ((window.location.hash as string) || '?').split('?').reverse()[0]
          if (str.includes('redirect=')) {
            str = ''
          }
        }
        if (str) {
          to.fullPath += '?' + str
          to.query = str.split('&').reduce((pre, itx) => {
            const [key, val] = itx.split('=')
            pre[key] = val
            return pre
          }, {})
        }
        if (!pathValid(to.path) && to.path !== '/404' && !to.path.startsWith('/de-link')) {
          if (to.path.startsWith('/sys-setting')) {
            await noAdminPermission()
          }
          const firstPath = getFirstAuthMenu()
          next({ path: firstPath || '/404' })
          return
        }
        if (to.path.startsWith('/system') && !noOrgPermission(to)) {
          next({ path: '/workbranch/index' })
          return
        }
        next()
        return
      }
      const redirectPath = from.query.redirect || to.path
      const redirect = decodeURIComponent(redirectPath as string)
      // Resolve by path rather than reusing the old catch-all route name after
      // unregistering and rebuilding dynamic routes.
      const nextData =
        to.path === redirect
          ? { path: to.path, query: to.query, hash: to.hash, replace: true }
          : { path: redirect, replace: true }

      if (!pathValid(to.path) && to.path !== '/404' && !to.path.startsWith('/de-link')) {
        if (to.path.startsWith('/sys-setting')) {
          await noAdminPermission()
        }
        const firstPath = getFirstAuthMenu()
        next({ path: firstPath || '/404' })
        return
      }
      if (to.path.startsWith('/system') && !noOrgPermission(to)) {
        next({ path: '/workbranch/index' })
        return
      }
      next(nextData)
    }
  } else {
    if (permissionScope && !permissionScope()) invalidatePermissions()
    const embeddedStore = useEmbedded()
    if (
      embeddedStore.getToken &&
      appStore.getIsIframe &&
      embeddedRouteWhiteList.includes(to.path)
    ) {
      if (to.path.includes('/dataset-form')) {
        next({ path: '/dataset-embedded-form', query: to.query })
        return
      }
      permissionStore.setCurrentPath(to.path)
      next()
    } else if (
      (!platform && embeddedWindowWhiteList.includes(to.path)) ||
      whiteList.includes(to.path) ||
      to.path.startsWith('/de-link/')
    ) {
      if (needsFontList) await optionalStartupConfig(() => appearanceStore.setFontList(), undefined)
      permissionStore.setCurrentPath(to.path)
      next()
    } else {
      next(`/login?redirect=${to.fullPath || to.path}`) // 否则全部重定向到登录页
    }
  }
})
const noOrgPermission = (to: any) => {
  const oid = userStore.oid
  const proxyOid = userStore.proxyInfo?.proxyOid
  if (!oid && !proxyOid) {
    ElMessage.error('缺失关联组织，禁止访问组织管理中心')
    return false
  }
  return true
}
const noAdminPermission = async () => {
  const promise = new Promise<void>((resolve, reject) => {
    ElMessageBox.confirm('当前页面仅对 admin 开放, 即将跳转首页', {
      confirmButtonType: 'primary',
      type: 'warning',
      confirmButtonText: '确定',
      cancelButtonText: '',
      autofocus: false,
      showCancelButton: false,
      showClose: false
    })
      .then(() => {
        resolve()
      })
      .catch(() => {
        reject()
      })
  })
  return Promise.race([
    promise,
    new Promise<void>(resolve => {
      setTimeout(() => {
        ElMessageBox.close()
        resolve()
      }, 3000)
    })
  ])
}
router.afterEach((to, _from, failure) => {
  done()
  loadDone()
  if (!failure && to.matched.length) startupReady()
  else if (!startupIsReady() && isNavigationFailure(failure, NavigationFailureType.aborted))
    startupFailed('permission')
})
router.onError(() => {
  done()
  loadDone()
  startupFailed('navigation')
  if (startupIsReady()) ElMessage.error('页面加载失败，请重试；未保存的编辑内容不会自动刷新。')
})
