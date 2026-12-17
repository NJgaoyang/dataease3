<script setup lang="ts">
import type { AiReportPlan, AiReportPreview } from '@/api/aiConversation'
import AiReportPreviewVisual from './AiReportPreviewVisual.vue'

defineProps<{
  plan: AiReportPlan
  previews: Record<number, AiReportPreview>
  referenceImage?: string
}>()
</script>

<template>
  <section v-if="plan.design" class="ai-layout-comparison">
    <div v-if="referenceImage" class="ai-layout-reference">
      <strong>参考图片</strong>
      <img :src="referenceImage" alt="原始参考图片" />
    </div>
    <div class="ai-layout-result">
      <strong>生成布局预览</strong>
      <div :class="['ai-layout-grid', { dark: plan.design.theme === 'dark' }]">
        <div
          v-for="(position, index) in plan.design.positions"
          :key="index"
          class="ai-layout-tile"
          :style="{
            gridColumn: (position.x + 1) + ' / span ' + position.width,
            gridRow: (position.y + 1) + ' / span ' + position.height,
            borderTopColor: plan.design.palette?.[index % (plan.design.palette?.length || 1)] || '#409eff'
          }"
        >
          <strong>{{ plan.charts[index]?.title }}</strong>
          <AiReportPreviewVisual
            v-if="previews[index]"
            :preview="previews[index]"
            :colors="plan.design.palette"
            :donut="!!position.donut"
          />
          <small v-if="previews[index]?.type.startsWith('table-')">
            查询结果：{{ previews[index].rows.length }} 行
          </small>
          <small v-if="!previews[index]">{{ plan.charts[index]?.type }} · 尚无查询结果</small>
        </div>
      </div>
      <p v-if="plan.selectors?.length">顶部筛选器：{{ plan.selectors.length }} 项</p>
    </div>
    <div v-if="plan.design.unmatched?.length" class="ai-layout-unmatched">
      <strong>无法自动还原（待人工确认）</strong>
      <ul><li v-for="(item, index) in plan.design.unmatched" :key="index">{{ item }}</li></ul>
    </div>
  </section>
</template>
<style scoped>
.ai-layout-comparison { display: flex; flex-wrap: wrap; gap: 12px; margin: 12px 0; }
.ai-layout-reference, .ai-layout-result { flex: 1 1 260px; min-width: 0; }
.ai-layout-reference img { display: block; width: 100%; max-height: 420px; object-fit: contain; }
.ai-layout-grid { display: grid; grid-template-columns: repeat(72, minmax(0, 1fr));
  grid-template-rows: repeat(48, minmax(7px, 1fr)); min-height: 336px;
  margin-top: 6px; background: #edf1f5; color: #233247; padding: 4px; }
.ai-layout-grid.dark { background: #0d1729; color: #e1eaf8; }
.ai-layout-tile { overflow: hidden; margin: 2px; padding: 4px; border-top: 2px solid;
  border-radius: 3px; background: #fff; font-size: 10px; }
.dark .ai-layout-tile { background: #111d30; }
.ai-layout-tile strong { display: block; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.ai-layout-unmatched { flex: 1 1 100%; color: #b45309; }
</style>
