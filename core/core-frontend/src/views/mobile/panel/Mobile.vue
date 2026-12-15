<script setup lang="ts">
import { useLatestQuery } from '@/hooks/web/useQueryScope'
import { reactive, ref, nextTick, onMounted, onBeforeUnmount, watch } from 'vue'
import { useRoute } from 'vue-router_2'
import { initCanvasData, initCanvasDataMobile } from '@/utils/canvasUtils'
import { observeReportLayout, useDesktopReportLayout } from '@/utils/mobileReportLayout'
import { captureAuthScope } from '@/utils/authSessionScope'
import { checkMobileDashboard } from '@/api/mobile/report'
import DePreview from '@/components/data-visualization/canvas/DePreview.vue'
import { dvMainStoreWithOut } from '@/store/modules/data-visualization/dvMain'
import { downloadCanvas2 } from '@/utils/imgUtils'
import { useEmitt } from '@/hooks/web/useEmitt'
import MobileReportHeader from './MobileReportHeader.vue'
import CanvasOptBar from '@/components/visualization/CanvasOptBar.vue'
import { retainPolicyRuntime } from '@/config/axios/policyRuntime'

const canvasQuery = useLatestQuery('canvas-load')
const dvMainStore = dvMainStoreWithOut()
const route = useRoute()
// Change canvas only at the 768px boundary; each change rechecks published-resource access.
const desktopLayout = ref(useDesktopReportLayout())
const state = reactive({
  canvasDataPreview: null,
  canvasStylePreview: null,
  canvasViewInfoPreview: null,
  dvInfo: null,
  filtersApplied: false,
  curPreviewGap: 0
})
const loading = ref(true)
const error = ref('')
const dashboardPreview = ref(null)
const previewCanvasContainer = ref(null)
const downloadStatus = ref(false)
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
  state.filtersApplied = false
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
  const query = canvasQuery.start()
  const isCurrent = () => current === generation && auth()
  error.value = ''
  loading.value = true
  try {
    // Unmount the previous canvas before changing its global presentation flags.
    await nextTick()
    if (!isCurrent()) return
    dvMainStore.setMobileInPc(!selectedDesktop)
    dvMainStore.setInMobile(!selectedDesktop)
    if (typeof id !== 'string' || !/^[1-9][0-9]{0,18}$/.test(id)) throw new Error('Invalid ID')
    await checkMobileDashboard(id, query.fork('authorize'))
    if (!isCurrent()) return
    dvMainStore.setNowPanelTrackInfo({})
    dvMainStore.setNowPanelJumpInfoInner({})
    const initPreview = selectedDesktop ? initCanvasData : initCanvasDataMobile
    await initPreview(
      id,
      {
        busiFlag: 'dashboard',
        resourceTable: 'core',
        mobileReportPreview: true,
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
        if (!selectedDesktop && !dvInfo.mobileLayout) {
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
  useEmitt({
    name: 'canvasDownload',
    callback: () => {
      if (!state.dvInfo || !scope?.()) return
      downloadStatus.value = true
      nextTick(() => {
        const dom = previewCanvasContainer.value?.querySelector('.canvas-container')
        if (!dom) {
          downloadStatus.value = false
          return
        }
        downloadCanvas2('img', dom, state.dvInfo.name, () => {
          downloadStatus.value = false
        })
      })
    }
  })
})
watch(
  () => route.query.dvId,
  () => void load()
)
onBeforeUnmount(() => {
  releaseLayout?.()
  clear()
  dvMainStore.setMobileInPc(false)
  dvMainStore.setInMobile(false)
  releasePolicy?.()
  window.removeEventListener('de-permission-invalidated', invalidate)
  window.removeEventListener('storage', onStorage)
  document.removeEventListener('visibilitychange', onVisible)
})
</script>

<template>
  <div class="dv-common-layout-mobile" ref="previewCanvasContainer">
    <div v-if="loading" class="preview-state" role="status">加载中…</div>
    <div v-else-if="error" class="preview-state" role="alert">{{ error }}</div>
    <template v-else-if="state.canvasStylePreview">
      <mobile-report-header
        v-if="!desktopLayout"
        :name="state.dvInfo.name"
        :components="state.canvasDataPreview"
        :applied="state.filtersApplied"
      />
      <div class="report-body">
        <canvas-opt-bar
          style="top: 0"
          canvas-id="canvas-main"
          :canvas-style-data="state.canvasStylePreview || {}"
          :component-data="state.canvasDataPreview || []"
        />
        <de-preview
          ref="dashboardPreview"
          @filters-applied="state.filtersApplied = true"
          :dv-info="state.dvInfo"
          :cur-gap="state.curPreviewGap"
          :component-data="state.canvasDataPreview"
          :canvas-style-data="state.canvasStylePreview"
          :canvas-view-info="state.canvasViewInfoPreview"
          :download-status="downloadStatus"
          :show-linkage-button="false"
        />
      </div>
    </template>
  </div>
</template>

<style scoped lang="less">
.dv-common-layout-mobile {
  height: 100vh;
  height: 100dvh;
  width: 100%;
  display: flex;
  flex-direction: column;
  .report-body {
    flex: 1;
    min-height: 0;
    position: relative;
    overflow-y: auto;
  }
  :deep(#preview-canvas-main) {
    height: 100% !important;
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
