<script setup lang="ts">
import { storeToRefs } from 'pinia'
import { dvMainStoreWithOut } from '@/store/modules/data-visualization/dvMain'
import CommonAttr from '@/custom-component/common/CommonAttr.vue'
const props = withDefaults(defineProps<{ themes?: EditorTheme }>(), { themes: 'light' })
const { curComponent } = storeToRefs(dvMainStoreWithOut())
</script>

<template>
  <div class="attr-list">
    <CommonAttr :themes="props.themes" :element="curComponent" />
    <div class="formula-info">
      <strong>组合指标公式</strong>
      <p>{{ curComponent?.propValue?.formula }}</p>
      <small>如需调整指标或公式，请重新通过 AI 助手创建组件。仅保存配置，不保存数据。</small>
    </div>
  </div>
</template>

<style scoped>
.formula-info {
  padding: 12px;
  overflow-wrap: anywhere;
}
</style>
