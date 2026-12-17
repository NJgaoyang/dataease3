<script setup lang="ts">
import { ref } from 'vue'
import { captureAuthScope } from '@/utils/authSessionScope'
import { rememberMobileSelections, restoreMobileSelections } from '@/utils/mobileFilterMemory'
import DePreview from '@/components/data-visualization/canvas/DePreview.vue'
import CanvasOptBar from '@/components/visualization/CanvasOptBar.vue'
import MobileReportHeader from './MobileReportHeader.vue'
import type { ReportComponent } from '@/utils/mobileReportDate'

const props = defineProps<{
  desktop?: boolean
  designer?: boolean
  dvInfo: { id?: string; name: string; contentId?: string; updateTime?: number }
  componentData: ReportComponent[]
  canvasStyleData: object
  canvasViewInfo: object
  downloadStatus?: boolean
}>()
const filtersApplied = ref(false)
const session = captureAuthScope()
if (!props.designer) restoreMobileSelections(props.dvInfo, props.componentData)
const onApplied = () => {
  filtersApplied.value = true
  if (!props.designer) rememberMobileSelections(props.dvInfo, props.componentData, session)
}
const preview = ref<InstanceType<typeof DePreview>>()
defineExpose({ restore: () => preview.value?.restore() })
</script>

<template>
  <div class="mobile-report-canvas">
    <mobile-report-header
      v-if="!desktop"
      :name="dvInfo.name"
      :components="componentData"
      :applied="filtersApplied"
    />
    <div class="report-body">
      <canvas-opt-bar
        style="top: 0"
        canvas-id="canvas-main"
        :canvas-style-data="canvasStyleData"
        :component-data="componentData"
      />
      <de-preview
        ref="preview"
        :designer-preview="designer"
        :dv-info="dvInfo"
        :component-data="componentData"
        :canvas-style-data="canvasStyleData"
        :canvas-view-info="canvasViewInfo"
        :download-status="downloadStatus"
        :show-linkage-button="false"
        @filters-applied="onApplied"
      />
    </div>
  </div>
</template>

<style scoped lang="less">
.mobile-report-canvas {
  height: 100%;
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
</style>
