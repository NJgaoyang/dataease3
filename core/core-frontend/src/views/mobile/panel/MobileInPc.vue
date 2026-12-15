<script setup lang="ts">
import { reactive } from 'vue'
import { dvMainStoreWithOut } from '@/store/modules/data-visualization/dvMain'
import { storeToRefs } from 'pinia'
import MobileReportCanvas from './MobileReportCanvas.vue'
import DeCanvas from '@/views/canvas/DeCanvas.vue'
const dvMainStore = dvMainStoreWithOut()

const { componentData, canvasStyleData, canvasViewInfo, dvInfo, inMobile } =
  storeToRefs(dvMainStore)

const state = reactive({
  canvasId: 'canvas-main'
})
</script>

<template>
  <div class="dv-common-layout-mobile">
    <mobile-report-canvas
      v-if="inMobile"
      designer
      :dv-info="dvInfo"
      :component-data="componentData"
      :canvas-style-data="canvasStyleData"
      :canvas-view-info="canvasViewInfo"
    />
    <de-canvas
      v-else
      style="overflow-x: hidden"
      :canvas-id="state.canvasId"
      :component-data="componentData"
      :canvas-style-data="canvasStyleData"
      :canvas-view-info="canvasViewInfo"
      :font-family="canvasStyleData.fontFamily"
    ></de-canvas>
  </div>
</template>

<style lang="less">
.dv-common-layout-mobile {
  height: 100vh;
  width: 100vw;
  overflow-y: auto;
}
</style>
