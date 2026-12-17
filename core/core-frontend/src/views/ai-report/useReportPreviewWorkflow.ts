import { ref, shallowRef } from 'vue'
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
  const actions = createReportPreviewWorkflow({
    ...options,
    query: previewAiReport,
    update: progress => {
      steps.value = progress.steps
      previews.value = progress.previews
      previewing.value = progress.running
    }
  })
  return { ...actions, previewing, steps, previews }
}
