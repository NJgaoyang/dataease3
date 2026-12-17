<script setup lang="ts">
import type { MobileDashboard } from '@/api/mobile/report'

defineProps<{ report: MobileDashboard; disabled?: boolean }>()
defineEmits<{ (event: 'open'): void }>()
</script>

<template>
  <button
    class="report-card"
    type="button"
    :aria-label="report.name"
    :disabled="disabled"
    @click="$emit('open')"
  >
    <span class="report-icon" aria-hidden="true">
      <svg
        viewBox="0 0 24 24"
        width="18"
        height="18"
        fill="none"
        stroke="currentColor"
        stroke-width="1.8"
        stroke-linecap="round"
        stroke-linejoin="round"
      >
        <path d="M4 3v17h17M8 16v-5m4 5V6m4 10v-7m4 7v-3" />
      </svg>
    </span>
    <span class="report-name">{{ report.name }}</span>
  </button>
</template>

<style scoped>
.report-card {
  display: flex;
  width: 100%;
  min-width: 0;
  min-height: 104px;
  padding: 8px;
  cursor: pointer;
  background: #fff;
  border: 0;
  border-radius: 10px;
  box-shadow: 0 2px 6px rgb(0 0 0 / 5%);
  box-sizing: border-box;
  aspect-ratio: 1 / 1.08;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  -webkit-tap-highlight-color: transparent;
}

.report-card:active {
  background: #f5f9ff;
  transform: scale(0.98);
}

.report-card:focus-visible {
  outline: 2px solid #1677ff;
  outline-offset: -2px;
}

.report-icon {
  display: flex;
  width: 32px;
  height: 32px;
  color: #1677ff;
  background: #e7f0ff;
  border-radius: 8px;
  flex-shrink: 0;
  align-items: center;
  justify-content: center;
}

.report-name {
  display: -webkit-box;
  width: 100%;
  overflow: hidden;
  font-size: 13px;
  font-weight: 500;
  line-height: 18px;
  color: #1f2329;
  text-align: center;
  -webkit-box-orient: vertical;
  overflow-wrap: anywhere;
  -webkit-line-clamp: 2;
}
</style>
