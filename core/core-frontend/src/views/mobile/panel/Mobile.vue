<script setup lang="ts">
import { useLatestQuery } from '@/hooks/web/useQueryScope'
import { reactive, ref, shallowRef, nextTick, onMounted, onBeforeUnmount, watch } from 'vue'
import { useRoute } from 'vue-router_2'
import { loadMobileReportRuntime, takeReportClick } from '@/utils/mobileReportLoader'
import { observeReportLayout, useDesktopReportLayout } from '@/utils/mobileReportLayout'
import { captureAuthScope } from '@/utils/authSessionScope'
import { checkMobileDashboard } from '@/api/mobile/report'
import { retainPolicyRuntime } from '@/config/axios/policyRuntime'

const canvasQuery = useLatestQuery('canvas-load')
type Runtime = Awaited<ReturnType<typeof loadMobileReportRuntime>>
const MobileReportCanvas = shallowRef<Runtime['MobileReportCanvas']>()
let dvMainStore: ReturnType<Runtime['dvMainStoreWithOut']>
const route = useRoute()
// Change canvas only at the 768px boundary; each change rechecks published-resource access.
const desktopLayout = ref(useDesktopReportLayout())
const state = reactive({
  canvasDataPreview: null,
  canvasStylePreview: null,
  canvasViewInfoPreview: null,
  dvInfo: null,
  curPreviewGap: 0
})
const loading = ref(true)
const error = ref('')
const dashboardPreview = ref(null)
let generation = 0
let scope: (() => boolean) | undefined
let releasePolicy: (() => void) | undefined
let releaseLayout: (() => void) | undefined
let accessInvalidated = false

const clear = () => {
  generation++
  canvasQuery.invalidate()
  state.canvasDataPreview = null
  state.canvasStylePreview = null
  state.canvasViewInfoPreview = null
  state.dvInfo = null
  loading.value = false
}
const invalidate = () => {
  accessInvalidated = true
  clear()
  error.value = '权限或会话已变化，请返回后重新打开仪表板。'
}

const load = async () => {
  // A resize must never reopen a preview whose permission/session was invalidated.
  if (accessInvalidated || (scope && !scope())) {
    invalidate()
    return
  }
  clear()
  const current = generation
  const auth = captureAuthScope()
  scope = auth
  const id = route.query.dvId
  const selectedDesktop = desktopLayout.value
  const clicked = takeReportClick(id)
  const query = canvasQuery.start()
  const isCurrent = () => current === generation && auth()
  error.value = ''
  loading.value = true
  try {
    // Unmount the previous canvas before changing its global presentation flags.
    await nextTick()
    if (!isCurrent()) return
    if (typeof id !== 'string' || !/^[1-9][0-9]{0,18}$/.test(id)) throw new Error('Invalid ID')
    const started = performance.now()
    const elapsed = () => Math.round(performance.now() - started)
    // Authorization and code loading are independent. Canvas data requires both.
    const [runtime, authMs] = await Promise.all([
      loadMobileReportRuntime().then(module => ({ module, readyMs: elapsed() })),
      Promise.resolve(checkMobileDashboard(id, query.fork('authorize'))).then(elapsed)
    ])
    if (!isCurrent()) return
    const { initCanvasData, initCanvasDataMobile, dvMainStoreWithOut } = runtime.module
    MobileReportCanvas.value = runtime.module.MobileReportCanvas
    dvMainStore = dvMainStoreWithOut()
    dvMainStore.setMobileInPc(!selectedDesktop)
    dvMainStore.setInMobile(!selectedDesktop)
    dvMainStore.setNowPanelTrackInfo({})
    dvMainStore.setNowPanelJumpInfoInner({})
    const initPreview = selectedDesktop ? initCanvasData : initCanvasDataMobile
    await initPreview(
      id,
      {
        busiFlag: 'dashboard',
        resourceTable: 'core',
        mobileReportPreview: true,
        mobileTiming: {
          start: clicked ?? started,
          stages: {
            ...(clicked == null ? {} : { queue: Math.round(started - clicked) }),
            prepare: runtime.readyMs,
            auth: authMs
          }
        },
        awaitLoad: true,
        queryRequest: query,
        isCurrent
      },
      ({ canvasDataResult, canvasStyleResult, dvInfo, canvasViewInfoPreview, curPreviewGap }) => {
        if (!isCurrent()) return
        if (dvInfo.type !== 'dashboard' || ![1, 2].includes(Number(dvInfo.status))) {
          error.value = '仪表板不可查看'
          return
        }
        if (dvInfo.mobileLayout !== true) {
          error.value = '仪表板未开启移动端布局，暂无法查看。'
          return
        }
        state.canvasDataPreview = canvasDataResult
        state.canvasStylePreview = canvasStyleResult
        state.canvasViewInfoPreview = canvasViewInfoPreview
        state.dvInfo = dvInfo
        state.curPreviewGap = curPreviewGap || 0
        nextTick(() => {
          if (isCurrent()) dashboardPreview.value?.restore()
        })
      }
    )
  } catch {
    if (isCurrent()) error.value = '仪表板加载失败或无查看权限，请返回后重试。'
  } finally {
    query.finish()
    if (current === generation) loading.value = false
  }
}

const onStorage = (event: StorageEvent) => {
  if (
    event.key === null ||
    event.key.includes('user.token') ||
    event.key.includes('user.uid') ||
    event.key.includes('user.oid')
  ) {
    if (scope && !scope()) invalidate()
  }
}
const onVisible = () => {
  if (!document.hidden && scope && !scope()) invalidate()
}
onMounted(() => {
  releaseLayout = observeReportLayout(desktop => {
    desktopLayout.value = desktop
    if (!accessInvalidated) void load()
  })
  releasePolicy = retainPolicyRuntime(invalidate, () => true)
  window.addEventListener('de-permission-invalidated', invalidate)
  window.addEventListener('storage', onStorage)
  document.addEventListener('visibilitychange', onVisible)
  void load()
})
watch(
  () => route.query.dvId,
  () => void load()
)
onBeforeUnmount(() => {
  releaseLayout?.()
  clear()
  dvMainStore?.setMobileInPc(false)
  dvMainStore?.setInMobile(false)
  releasePolicy?.()
  window.removeEventListener('de-permission-invalidated', invalidate)
  window.removeEventListener('storage', onStorage)
  document.removeEventListener('visibilitychange', onVisible)
})
</script>

<template>
  <div class="dv-common-layout-mobile">
    <div v-if="loading" class="report-skeleton" role="status" aria-busy="true">
      <span class="skeleton-label">{{ $t('auth.loading') }}</span>
      <div class="skeleton-header" aria-hidden="true"><i /><i /></div>
      <div class="skeleton-section" v-for="section in 2" :key="section" aria-hidden="true">
        <i class="skeleton-title" />
        <div class="skeleton-grid">
          <i v-for="card in 6" :key="card" />
        </div>
      </div>
    </div>
    <div v-else-if="error" class="preview-state" role="alert">{{ error }}</div>
    <mobile-report-canvas
      v-else-if="state.canvasStylePreview"
      ref="dashboardPreview"
      :desktop="desktopLayout"
      :dv-info="state.dvInfo"
      :component-data="state.canvasDataPreview"
      :canvas-style-data="state.canvasStylePreview"
      :canvas-view-info="state.canvasViewInfoPreview"
    />
  </div>
</template>

<style scoped lang="less">
.dv-common-layout-mobile {
  height: 100vh;
  height: 100dvh;
  width: 100%;
}
.report-skeleton {
  height: 100%;
  overflow: hidden;
  background: #f5f6f8;
  color: #646a73;
  .skeleton-label {
    position: absolute;
    width: 1px;
    height: 1px;
    overflow: hidden;
    clip-path: inset(50%);
  }
  i {
    display: block;
    background: #edf1f7;
    border-radius: 6px;
  }
  .skeleton-header,
  .skeleton-section {
    padding: 16px;
    background: white;
    margin-bottom: 8px;
  }
  .skeleton-header {
    display: flex;
    justify-content: space-between;
    i {
      width: 28%;
      height: 20px;
    }
  }
  .skeleton-title {
    height: 16px;
    width: 20%;
    margin-bottom: 16px;
  }
  .skeleton-grid {
    display: grid;
    gap: 8px;
    grid-template-columns: repeat(3, 1fr);
    i {
      height: 72px;
    }
  }
}
@media (prefers-reduced-motion: no-preference) {
  .report-skeleton i {
    animation: pulse 1.2s ease-in-out infinite alternate;
  }
}
@keyframes pulse {
  to {
    opacity: 0.45;
  }
}
.preview-state {
  min-height: 100%;
  display: grid;
  place-content: center;
  text-align: center;
  padding: 24px;
  color: #646a73;
  font-size: 14px;
}
</style>
