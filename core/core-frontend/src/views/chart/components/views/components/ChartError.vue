<script lang="tsx" setup>
import { useI18n } from '@/hooks/web/useI18n'
import { computed, ref } from 'vue'

const { t } = useI18n()

const props = defineProps({
  chartTitle: String,
  queryId: String,
  errMsg: {
    type: String,
    required: true,
    default: ''
  }
})

const emit = defineEmits(['retry'])
const dialogVisible = ref(false)
const copied = ref(false)
const safeId = computed(() => (/^[0-9a-f]{32}$/i.test(props.queryId || '') ? props.queryId : ''))
const copy = async () => {
  try {
    await navigator.clipboard.writeText(safeId.value)
    copied.value = true
  } catch {
    copied.value = false
  }
}
function showInfo() {
  copied.value = false
  dialogVisible.value = true
}
</script>

<template>
  <div class="canvas-content error-info">
    <span
      >[{{ t('chart.chart_error_tips')
      }}<a style="color: #0969da; cursor: pointer" @click="showInfo">{{
        t('chart.chart_show_error_info')
      }}</a
      >]</span
    >
    <el-dialog
      :append-to-body="true"
      v-model="dialogVisible"
      :title="chartTitle || t('chart.query_failed')"
      width="min(90vw, 460px)"
      :close-on-click-modal="false"
      center
    >
      <div class="chart-query-error">
        <div>{{ errMsg && !errMsg.startsWith('i18n_') ? errMsg : t('chart.query_failed') }}</div>
        <div v-if="safeId" class="query-reference">
          {{ t('chart.query_number') }} <code>{{ safeId }}</code>
          <el-button link type="primary" @click="copy">{{
            t(copied ? 'chart.query_copied' : 'chart.query_copy')
          }}</el-button>
        </div>
      </div>
      <template #footer>
        <span class="m-dialog-footer">
          <el-button @click="dialogVisible = false">{{ t('commons.close') }}</el-button>
          <el-button v-if="chartTitle || safeId" type="primary" @click="emit('retry')">{{
            t('chart.query_retry')
          }}</el-button>
        </span>
      </template>
    </el-dialog>
  </div>
</template>

<style lang="less" scoped>
.chart-query-error {
  overflow-wrap: anywhere;
  white-space: pre-line;
  .query-reference {
    margin-top: 12px;
    font-size: 12px;
    code {
      user-select: all;
    }
  }
}
.error-info {
  background-color: #ece7e7;
  display: flex;
  justify-content: center;
  align-items: center;
  font-size: 12px;
  color: #9ea6b2;
  width: 100%;
  height: 100%;
  flex-direction: column;
}
.m-dialog-footer {
  display: flex;
  flex-direction: row;
  align-items: center;
  justify-content: center;
}
</style>
