<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { getAiReportAvailability } from '@/api/aiConversation'
import AiReportAssistant from '@/views/ai-report/AiReportAssistant.vue'

const visible = ref(false)
const unavailable = ref(false)
const open = async () => {
  try {
    unavailable.value = !(await getAiReportAvailability()).available
    visible.value = !unavailable.value
  } catch {
    unavailable.value = true
  }
}
onMounted(open)
</script>

<template>
  <div class="ai-report-home">
    <h2>AI 报表助手</h2>
    <p>选择授权数据集，智能问数、生成仪表板或调整报表方案。</p>
    <el-button type="primary" @click="open">打开 AI 报表助手</el-button>
    <p v-if="unavailable">AI 服务未启用或没有使用权限，请联系管理员。</p>
    <AiReportAssistant v-if="visible" v-model="visible" />
  </div>
</template>

<style scoped>
.ai-report-home {
  margin: 24px;
  padding: 24px;
  background: var(--ed-color-white);
  border-radius: 8px;
}
</style>
