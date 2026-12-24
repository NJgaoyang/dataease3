<script setup lang="ts">
import { computed, nextTick, onMounted, onBeforeUnmount, ref } from 'vue'
import { useRouter } from 'vue-router_2'
import { useAppearanceStoreWithOut } from '@/store/modules/appearance'
import { useUserStoreWithOut } from '@/store/modules/user'
import { useCache } from '@/hooks/web/useCache'
import { captureAuthScope } from '@/utils/authSessionScope'
import { mobileCatalog, type MobileDashboard } from '@/api/mobile/report'
import { openMiniProgramDashboard, showMiniProgramExpired } from '@/utils/miniProgramNavigation'
import { markReportClick, scheduleMobileReportWarmup } from '@/utils/mobileReportLoader'
import ReportCard from '../components/ReportCard.vue'

const router = useRouter()
const appearance = useAppearanceStoreWithOut()
const user = useUserStoreWithOut()
const { wsCache } = useCache()
const brand = computed(() => {
  const name = appearance.getName?.trim()
  return name && name !== 'DataEase' ? name : '宜租乐BI'
})
const reports = ref<MobileDashboard[]>([])
const loading = ref(true)
const error = ref('')
const opening = ref(false)
const scrollArea = ref<HTMLElement>()
const positionKey = () => 'de-mobile-report-scroll:' + user.getUid + ':' + wsCache.get('user.oid')
let revision = ''
let cancelWarmup: (() => void) | undefined
let refreshing = false
let generation = 0
let lastScope: (() => boolean) | undefined

const rememberPosition = () => {
  try {
    sessionStorage.setItem(positionKey(), String(scrollArea.value?.scrollTop || 0))
  } catch {
    // A full WebView storage quota must not block navigation.
  }
}

const load = async (background = false) => {
  if (lastScope && !lastScope()) {
    window.location.reload()
    return
  }
  const current = ++generation
  // Never leave stale metadata on screen while rechecking a changed identity or grant.
  const position = reports.value.length
    ? scrollArea.value?.scrollTop || 0
    : Number(sessionStorage.getItem(positionKey()) || 0)
  if (!background) reports.value = []
  error.value = ''
  loading.value = !background
  refreshing = true
  if (!wsCache.get('user.token')) {
    loading.value = false
    refreshing = false
    if (!showMiniProgramExpired()) await router.replace('/login')
    return
  }
  const scope = captureAuthScope()
  lastScope = scope
  try {
    const result = await mobileCatalog(background ? revision : undefined)
    if (current !== generation || !scope()) return
    const { items, revision: next } = result.data
    if (background && next && next === revision && items == null) return
    if (
      !next ||
      !Array.isArray(items) ||
      items.some(
        report =>
          typeof report?.id !== 'string' ||
          !/^[1-9][0-9]{0,18}$/.test(report.id) ||
          typeof report.name !== 'string'
      )
    )
      throw new Error('Invalid dashboard list')
    revision = next
    reports.value = items
    await nextTick()
    if (current !== generation || !scope()) return
    if (scrollArea.value) scrollArea.value.scrollTop = Math.max(0, position)
    cancelWarmup?.()
    if (items.length) {
      cancelWarmup = scheduleMobileReportWarmup(
        () => scope() && reports.value.length > 0 && !opening.value && !loading.value
      )
    }
  } catch {
    if (current === generation && scope()) {
      revision = ''
      reports.value = []
      error.value = '加载失败，点击重试'
    }
  } finally {
    if (current === generation) {
      refreshing = false
      loading.value = false
    }
  }
}

const open = async (report: MobileDashboard) => {
  if (opening.value || loading.value) return
  if (!lastScope?.()) {
    invalidate()
    return
  }
  if (!reports.value.some(item => item.id === report.id)) return
  const clearClick = markReportClick(report.id)
  opening.value = true
  error.value = ''
  const scope = lastScope
  let checkingNative = true
  try {
    rememberPosition()
    const opened = await openMiniProgramDashboard(report.id)
    checkingNative = false
    if (!opened && scope?.()) {
      if (!reports.value.some(item => item.id === report.id)) return
      const failure = await router.push({ path: '/panel/mobile', query: { dvId: report.id } })
      if (failure && scope()) error.value = '无法打开仪表板，请重试'
    }
  } catch {
    if (scope?.())
      error.value = checkingNative
        ? '小程序预览跳转失败，请检查微信环境或预览页配置'
        : '无法打开仪表板，请重试'
  } finally {
    clearClick()
    opening.value = false
  }
}

const revalidate = () => {
  if (document.hidden) {
    if (reports.value.length) rememberPosition()
    reports.value = []
    generation++
    loading.value = true
    return
  }
  if (lastScope && !lastScope()) {
    window.location.reload()
    return
  }
  void load()
}
const invalidate = () => {
  revision = ''
  refreshing = false
  reports.value = []
  generation++
  loading.value = false
  error.value = '权限或会话需要重新验证，点击重试'
}
const onStorage = (event: StorageEvent) => {
  if (
    event.key === null ||
    event.key.includes('user.token') ||
    event.key.includes('user.uid') ||
    event.key.includes('user.oid')
  ) {
    if (lastScope?.()) return
    reports.value = []
    generation++
    // Reload the actual identity rather than reuse a stale Pinia user from another WebView.
    if (!document.hidden && !lastScope?.()) window.location.reload()
  }
}
const onPageShow = (event: PageTransitionEvent) => {
  if (event.persisted) revalidate()
}
let timer: ReturnType<typeof setInterval>
onMounted(() => {
  void load()
  timer = setInterval(() => {
    if (!document.hidden && !refreshing && !loading.value && !opening.value) void load(true)
  }, 15000)
  document.addEventListener('visibilitychange', revalidate)
  window.addEventListener('pageshow', onPageShow)
  window.addEventListener('de-permission-invalidated', invalidate)
  window.addEventListener('storage', onStorage)
})
onBeforeUnmount(() => {
  generation++
  cancelWarmup?.()
  clearInterval(timer)
  document.removeEventListener('visibilitychange', revalidate)
  window.removeEventListener('pageshow', onPageShow)
  window.removeEventListener('de-permission-invalidated', invalidate)
  window.removeEventListener('storage', onStorage)
})
</script>

<template>
  <main class="mobile-report-page">
    <header class="report-brand">{{ brand }}</header>
    <div v-if="error" class="report-state" role="alert">
      <button type="button" class="report-retry" @click="load()">{{ error }}</button>
    </div>
    <div ref="scrollArea" class="report-scroll">
      <div v-if="loading && !reports.length" class="report-state" role="status">加载中…</div>
      <div v-else-if="!reports.length && !error" class="report-state" role="status">
        暂无可查看的仪表板
      </div>
      <div v-if="reports.length" class="report-grid">
        <ReportCard
          v-for="report in reports"
          :key="report.id"
          :report="report"
          :disabled="opening"
          @open="open(report)"
        />
      </div>
    </div>
  </main>
</template>

<style scoped>
.mobile-report-page {
  display: flex;
  width: 100%;
  height: 100vh;
  height: 100dvh;
  overflow: hidden;
  background: #f3f4f6;
  flex-direction: column;
}

.report-brand {
  display: flex;
  padding: 0 12px;
  font-size: 20px;
  font-weight: 600;
  color: #fff;
  background: linear-gradient(110deg, #1677f5, #579af5);
  flex: 0 0 48px;
  align-items: center;
  justify-content: center;
  overflow-wrap: anywhere;
}

.report-scroll {
  min-height: 0;
  overflow: hidden auto;
  flex: 1;
  overscroll-behavior: contain;
}

.report-grid {
  display: grid;
  max-width: 1200px;
  padding: 12px;
  padding-bottom: calc(12px + env(safe-area-inset-bottom));
  box-sizing: border-box;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  margin-inline: auto;
}

@media (min-width: 600px) {
  .report-grid {
    grid-template-columns: repeat(4, minmax(0, 1fr));
  }
}

@media (min-width: 768px) {
  .report-grid {
    grid-template-columns: repeat(5, minmax(0, 1fr));
  }
}

@media (min-width: 1024px) {
  .report-grid {
    grid-template-columns: repeat(6, minmax(0, 1fr));
  }
}

.report-state {
  padding: 40px 12px;
  font-size: 14px;
  color: #646a73;
  text-align: center;
}

.report-retry {
  padding: 12px;
  font: inherit;
  color: #1677ff;
  background: transparent;
  border: 0;
}
</style>
