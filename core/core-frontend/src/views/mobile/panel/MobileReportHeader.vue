<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from '@/hooks/web/useI18n'
import { reportDateDisplay, type ReportComponent } from '@/utils/mobileReportDate'

const props = defineProps<{
  name: string
  components: ReportComponent[]
  applied: boolean
}>()
const { t } = useI18n()
const date = computed(() => {
  const value = reportDateDisplay(props.components, props.applied)
  return value.reference ? t('visualization.report_reference') + ' ' + value.text : value.text
})
</script>

<template>
  <header class="mobile-report-header">
    <h1 :title="name">{{ name }}</h1>
    <span class="report-date" aria-live="polite">
      <svg
        width="16"
        height="16"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="1.8"
        stroke-linecap="round"
        aria-hidden="true"
      >
        <rect x="3" y="5" width="18" height="16" rx="2" />
        <path d="M7 3v4m10-4v4M3 10h18M7 14h2m3 0h1m3 0h1M7 17h2m3 0h1" />
      </svg>
      <span :title="date">{{ date }}</span>
    </span>
  </header>
</template>

<style scoped lang="less">
.mobile-report-header {
  display: flex;
  flex: none;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  min-height: 54px;
  box-sizing: border-box;
  padding: 8px max(14px, env(safe-area-inset-right)) 8px max(14px, env(safe-area-inset-left));
  background: #fff;
  border-bottom: 1px solid #edf0f5;
  h1,
  .report-date span {
    min-width: 0;
    overflow: hidden;
    white-space: nowrap;
    text-overflow: ellipsis;
  }
  h1 {
    margin: 0;
    font-size: 17px;
    line-height: 24px;
    font-weight: 600;
    color: #172743;
  }
  .report-date {
    flex: none;
    display: flex;
    align-items: center;
    gap: 6px;
    box-sizing: border-box;
    max-width: 72%;
    padding: 6px 10px;
    border-radius: 7px;
    background: #eef4ff;
    color: #235ccd;
    font-size: 14px;
    line-height: 20px;
    svg {
      flex: none;
    }
  }
}
@media (max-width: 359px) {
  .mobile-report-header .report-date {
    font-size: 12px;
    padding: 5px 7px;
    gap: 4px;
  }
}
</style>
