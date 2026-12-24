// Keep the chart registry and canvas dependencies out of the mobile router's entry chunk.
export { initCanvasData, initCanvasDataMobile } from '@/utils/canvasUtils'
export { default as MobileReportCanvas } from './MobileReportCanvas.vue'
export { dvMainStoreWithOut } from '@/store/modules/data-visualization/dvMain'
