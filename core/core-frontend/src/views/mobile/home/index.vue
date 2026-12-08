<script setup lang="ts">
import { computed, nextTick, onMounted, onBeforeUnmount, ref } from 'vue'
import { useRouter } from 'vue-router_2'
import { useAppearanceStoreWithOut } from '@/store/modules/appearance'
import { useUserStoreWithOut } from '@/store/modules/user'
import { useCache } from '@/hooks/web/useCache'
import { captureAuthScope } from '@/utils/authSessionScope'
import { listMobileDashboards, type MobileDashboard } from '@/api/mobile/report'
import { openMiniProgramDashboard, showMiniProgramExpired } from '@/utils/miniProgramNavigation'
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
let generation = 0
let lastScope: (() => boolean) | undefined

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
  loading.value = true
  if (!wsCache.get('user.token')) {
    loading.value = false
    if (!showMiniProgramExpired()) await router.replace('/login')
    return
  }
  const scope = captureAuthScope()
  lastScope = scope
  try {
    const result = await listMobileDashboards()
    if (current !== generation || !scope()) return
    if (
      !Array.isArray(result.data) ||
      result.data.some(
        report =>
          typeof report?.id !== 'string' ||
          !/^[1-9][0-9]{0,18}$/.test(report.id) ||
          typeof report.name !== 'string'
      )
    )
      throw new Error('Invalid dashboard list')
    reports.value = result.data
    await nextTick()
    if (current === generation && scope() && scrollArea.value)
      scrollArea.value.scrollTop = Math.max(0, position)
  } catch {
    if (current === generation && scope()) {
      reports.value = []
      error.value = '加载失败，点击重试'
    }
  } finally {
    if (current === generation) loading.value = false
  }
}

const open = async (report: MobileDashboard) => {
  if (opening.value || loading.value || !lastScope?.()) return
  opening.value = true
  error.value = ''
  sessionStorage.setItem(positionKey(), String(scrollArea.value?.scrollTop || 0))
  const scope = lastScope
  let checkingNative = true
  try {
    const opened = await openMiniProgramDashboard(report.id)
    checkingNative = false
    if (!opened && scope?.()) {
      await router.push({ path: '/panel/mobile', query: { dvId: report.id } })
    }
  } catch {
    if (scope?.())
      error.value = checkingNative
        ? '小程序预览跳转失败，请检查微信环境或预览页配置'
        : '无法打开仪表板，请重试'
  } finally {
    opening.value = false
  }
}

const revalidate = () => {
  if (document.hidden) {
    if (reports.value.length)
      sessionStorage.setItem(positionKey(), String(scrollArea.value?.scrollTop || 0))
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
    if (!document.hidden && !loading.value && !opening.value) void load(true)
  }, 15000)
  document.addEventListener('visibilitychange', revalidate)
  window.addEventListener('pageshow', onPageShow)
  window.addEventListener('de-permission-invalidated', invalidate)
  window.addEventListener('storage', onStorage)
})
onBeforeUnmount(() => {
  generation++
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
    <div ref="scrollArea" class="report-scroll">
      <div v-if="loading && !reports.length" class="report-state" role="status">加载中…</div>
      <div v-else-if="!reports.length && !error" class="report-state" role="status">
        暂无可查看的仪表板
      </div>
      <div v-if="error" class="report-state" role="alert">
        <button type="button" class="report-retry" @click="load()">{{ error }}</button>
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
  height: 100vh;
  height: 100dvh;
  width: 100%;
  display: flex;
  flex-direction: column;
  background: #f3f4f6;
  overflow: hidden;
}
.report-brand {
  flex: 0 0 48px;
  display: flex;
  align-items: center;
  justify-content: center;
  background: linear-gradient(110deg, #1677f5, #579af5);
  color: #fff;
  font-size: 20px;
  font-weight: 600;
  padding: 0 12px;
  overflow-wrap: anywhere;
}
.report-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overflow-x: hidden;
  overscroll-behavior: contain;
}
.report-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  padding: 12px;
  padding-bottom: calc(12px + env(safe-area-inset-bottom));
  box-sizing: border-box;
  max-width: 1200px;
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
  color: #646a73;
  font-size: 14px;
  padding: 40px 12px;
  text-align: center;
}
.report-retry {
  border: 0;
  background: transparent;
  color: #1677ff;
  font: inherit;
  padding: 12px;
}
</style>
