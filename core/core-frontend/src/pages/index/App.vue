<script setup lang="ts">
import { ref, shallowRef, nextTick, type Component } from 'vue'
import { useEmitt } from '@/hooks/web/useEmitt'
import configGlobal from '@/components/config-global/src/ConfigGlobal.vue'
const exportExcelRef = ref()
const exportExcelComponent = shallowRef<Component>()
let exportRequest = 0
const exportExcelCenter = async params => {
  const current = ++exportRequest
  if (!exportExcelComponent.value) {
    const { default: component } = await import(
      '@/views/visualized/data/dataset/ExportExcelDraw.vue'
    )
    if (current !== exportRequest) return
    exportExcelComponent.value = component
  }
  await nextTick()
  if (current === exportRequest) exportExcelRef.value?.init(params)
}
useEmitt({
  name: 'data-export-center',
  callback: exportExcelCenter
})
</script>
<template>
  <config-global>
    <router-view />
    <component v-if="exportExcelComponent" :is="exportExcelComponent" ref="exportExcelRef" />
  </config-global>
</template>
