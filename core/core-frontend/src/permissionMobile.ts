import router from './router/mobile'
import { isNavigationFailure, NavigationFailureType } from 'vue-router_2'
import {
  startupFailed,
  startupReady,
  startupIsReady,
  retryStartupRead,
  optionalStartupConfig
} from '@/utils/startupRecovery'
import { useUserStoreWithOut } from '@/store/modules/user'
import { useNProgress } from '@/hooks/web/useNProgress'
import { usePageLoading } from '@/hooks/web/usePageLoading'
import { useCache } from '@/hooks/web/useCache'
import {
  preparePermissionBootstrap,
  recoverColdPermissionSession,
  readPermissionBootstrap,
  readPermissionRevision,
  type PermissionBootstrap
} from '@/api/permissionBootstrap'
import { usePermissionStoreWithOut } from '@/store/modules/permission'
import { interactiveStoreWithOut } from '@/store/modules/interactive'
import { useAppearanceStoreWithOut } from '@/store/modules/appearance'
import { useLinkStoreWithOut } from '@/store/modules/link'
import { useAppStoreWithOut } from '@/store/modules/app'
import { useLoading } from '@/hooks/web/useLoading'
import { h } from 'vue'
import { captureAuthScope } from '@/utils/authSessionScope'
import { presentError } from '@/config/axios/errorPresenter'
import { isMiniProgramView } from '@/utils/miniProgramNavigation'

const permissionStore = usePermissionStoreWithOut()
const { wsCache } = useCache()
const userStore = useUserStoreWithOut()
const linkStore = useLinkStoreWithOut()
const appStore = useAppStoreWithOut()
// 简化版骨架屏
const skeletonContent = h(
  'div',
  {
    style: {
      padding: '10px',
      width: '100%',
      height: '100%'
    }
  },
  [
    h(
      'style',
      {},
      `
    @keyframes shimmer {
      0% { background-position: -200% 0; }
      100% { background-position: 200% 0; }
    }
    .skeleton-bar {
      height: 16px;
      margin-bottom: 12px;
      border-radius: 6px;
      background: linear-gradient(90deg, #f0f0f0 25%, #e8e8e8 50%, #f0f0f0 75%);
      background-size: 200% 100%;
      animation: shimmer 1.5s infinite;
    }
  `
    ),
    h('div', { class: 'skeleton-bar', style: { width: '100%', height: '24%' } }),
    h('div', { class: 'skeleton-bar', style: { width: '100%', height: '24%' } }),
    h('div', { class: 'skeleton-bar', style: { width: '100%', height: '24%' } }),
    h('div', { class: 'skeleton-bar', style: { width: '100%', height: '24%' } })
  ]
)

const { open } = useLoading('skeleton-loading', skeletonContent as any)
const { start, done } = useNProgress()
const interactiveStore = interactiveStoreWithOut()

const { loadStart, loadDone } = usePageLoading()
const whiteList = ['/login', '/panel', '/DashboardEmpty', '/preview', '/spreadsheet-preview'] // 不重定向白名单

// 外观和独立功能能力在首次导航并行初始化
let appearanceLoaded = false

// 首次导航并发去重：同一登录会话内复用进行中的初始化 Promise；失败后清理以便重试
let initPermissionPromise: Promise<void> | undefined
// 会话代次：登出/登录失效时递增，使进行中的旧任务不再回写完成标志
let initGeneration = 0
let permissionScope: (() => boolean) | undefined
let permissionRevision: string | undefined
let lastPermissionCheck = 0

const initializePermissionState = async (
  generation: number,
  initialBootstrap?: PermissionBootstrap
) => {
  const scope = captureAuthScope()
  const isCurrent = () => generation === initGeneration && scope()
  if (permissionStore.getIsAddRouters) {
    const revision = await readPermissionRevision()
    if (!isCurrent()) return
    if (revision === permissionRevision) {
      lastPermissionCheck = Date.now()
      return
    }
    permissionStore.clear()
    interactiveStore.clear()
  }
  const bootstrap = initialBootstrap ?? (await readPermissionBootstrap())
  // 应用响应前校验会话：旧会话的响应不得覆盖新会话
  if (!isCurrent()) return
  await userStore.refreshRoleFlags(isCurrent, bootstrap.user)
  if (!isCurrent()) return
  const routers = bootstrap.menus
  routers.forEach(item => (item['top'] = true))
  await permissionStore.generateRoutes(routers as AppCustomRouteRecordRaw[])
  // 生成路由会写入 Store，之后再校验一次，避免为过期会话初始化交互状态
  if (!isCurrent()) return
  await interactiveStore.initInteractive(true, isCurrent)
  // 交互初始化完成后再校验，会话已变则不回写完成标志
  if (!isCurrent()) return
  if ((await readPermissionRevision()) !== bootstrap.broad) {
    throw { httpStatus: 409, code: 50005 }
  }
  if (!isCurrent()) return
  // 全部初始化成功后再置位，避免中途失败被误判为已完成
  permissionRevision = bootstrap.broad
  lastPermissionCheck = Date.now()
  permissionStore.setIsAddRouters(true)
}

const ensurePermissionInitialized = (initialBootstrap?: PermissionBootstrap): Promise<void> => {
  if (!permissionScope?.()) {
    invalidatePermissionInitialization()
    permissionScope = captureAuthScope()
  }
  if (initPermissionPromise) return initPermissionPromise
  if (permissionStore.getIsAddRouters && Date.now() - lastPermissionCheck < 10000)
    return Promise.resolve()
  const generation = initGeneration
  const settle = () => {
    // 仅当仍属于当前会话时清理共享 Promise，避免旧任务清掉新会话的进行中任务
    if (generation === initGeneration) initPermissionPromise = undefined
  }
  const promise = initializePermissionState(generation, initialBootstrap).then(
    () => settle(),
    error => {
      if (generation === initGeneration) {
        invalidatePermissionInitialization()
      } else {
        settle()
      }
      throw error
    }
  )
  initPermissionPromise = promise
  return promise
}

// 未认证导航（登出、登录失效或登录页）标志新会话边界：作废旧初始化状态与进行中的任务
const invalidatePermissionInitialization = () => {
  initGeneration++
  initPermissionPromise = undefined
  permissionScope = undefined
  permissionRevision = undefined
  lastPermissionCheck = 0
  permissionStore.clear()
  interactiveStore.clear()
}

window.addEventListener('de-permission-invalidated', invalidatePermissionInitialization)

router.beforeEach(async (to, from, next) => {
  if (to.path.startsWith('/de-link/')) {
    open()
  }
  start()
  loadStart()
  if (to.path === '/authorization') {
    next()
    return
  }
  if (to.path === '/session-expired') {
    next()
    return
  }
  const appearanceStore = useAppearanceStoreWithOut()
  if (!appearanceLoaded) {
    await Promise.all([
      optionalStartupConfig(() => appearanceStore.setAppearance(), undefined),
      appStore.setCommunityCapabilities()
    ])
    appearanceLoaded = appearanceStore.getLoaded
  } else if (!appStore.communityCapabilitiesLoaded) {
    await appStore.setCommunityCapabilities()
  }
  if (to.name === 'link') {
    next()
  } else if (wsCache.get('user.token')) {
    linkStore.setLinkToken('')
    let initialBootstrap: PermissionBootstrap | undefined
    if (!userStore.getUid) {
      const isCurrent = captureAuthScope()
      try {
        if (!['/login', '/index', '/panel/mobile'].includes(to.path)) {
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
          next(isMiniProgramView() ? '/session-expired' : { path: '/login', replace: true })
          return
        }
        presentError(error)
        if (!startupIsReady()) startupFailed('permission')
        next(false)
        return
      }
    }
    if (to.path === '/login') {
      next({ path: '/index' })
    } else if (to.path === '/index' || to.path === '/panel/mobile') {
      // Mobile report routes authorize directly through the server; no full resource tree.
      next()
    } else {
      const isCurrent = captureAuthScope()
      let firstAttempt = true
      try {
        await retryStartupRead(async () => {
          const bootstrap = firstAttempt ? initialBootstrap : undefined
          firstAttempt = false
          await ensurePermissionInitialized(bootstrap)
          if (!permissionStore.getIsAddRouters)
            throw new Error('Permission initialization incomplete')
        }, isCurrent)
        next()
      } catch (error) {
        if (recoverColdPermissionSession(error, isCurrent, () => userStore.clear())) {
          next(isMiniProgramView() ? '/session-expired' : { path: '/login', replace: true })
          return
        }
        if (isCurrent()) startupFailed('permission', true)
        next(false)
      }
    }
  } else {
    invalidatePermissionInitialization()
    if (to.path === '/login' && isMiniProgramView()) {
      next('/session-expired')
    } else if (whiteList.includes(to.path) || to.name === 'link') {
      next()
    } else {
      linkStore.setLinkToken('')
      next(isMiniProgramView() ? '/session-expired' : '/login')
    }
  }
})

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
})
