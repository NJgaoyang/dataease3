import { ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { previewAiReport, type AiReportPreview } from '@/api/aiConversation'
import {
  createReportPreviewWorkflow,
  type PreviewOptions,
  type PreviewStep
} from './reportPreviewSteps'

export const useReportPreviewWorkflow = (options: PreviewOptions) => {
  const previewing = ref(false)
  const steps = shallowRef<PreviewStep[]>([])
  const previews = shallowRef<Record<number, AiReportPreview>>({})
  const { t } = useI18n({
    useScope: 'local',
    fallbackLocale: 'zh-CN',
    messages: {
      'zh-CN': {
        cancelled: '已取消预览，迟到的查询结果不会显示。',
        unverified: '查询失败或权限发生变化，已清空预览。请检查数据集和字段后重新查询。'
      },
      tw: {
        cancelled: '已取消預覽，遲到的查詢結果不會顯示。',
        unverified: '查詢失敗或權限發生變化，已清空預覽。請檢查資料集和欄位後重新查詢。'
      },
      en: {
        cancelled: 'Preview cancelled. Late results will be discarded.',
        unverified: 'Preview cleared. Check dataset access and fields before trying again.'
      }
    }
  })
  const actions = createReportPreviewWorkflow({
    ...options,
    query: previewAiReport,
    onError: key => options.onError(t(key)),
    update: progress => {
      steps.value = progress.steps
      previews.value = progress.previews
      previewing.value = progress.running
    }
  })
  return { ...actions, previewing, steps, previews }
}
