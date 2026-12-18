import request from '@/config/axios'
import type {
  AiAnswerMetering,
  AiAssistanceResult,
  AiConversationExecution,
  AiConversationSession
} from './aiConversation'

export interface ReportExecution {
  run: AiConversationExecution
  datasetIds: string[]
  question: string
  image: boolean
  memory: boolean
  previous: { question: string; answer: string; metering?: AiAnswerMetering }[]
}

export const lookupReportExecution = async (
  submissionKey: string,
  retryKey: string | undefined,
  signal: AbortSignal
): Promise<ReportExecution> => {
  const response = await request.post({
    url: '/ai/report/execution/lookup',
    data: { submissionKey, retryKey },
    signal,
    handleErrorLocally: true
  })
  return response.data
}

// Deliberately separate from lookup. This is the only persistence request, sent once
// when the user selected archive-and-resume for this particular turn.
export const saveReportCheckpoint = (submissionKey: string, retryKey: string | undefined) =>
  request.post({
    url: '/ai/report/execution/checkpoint',
    data: { task: { submissionKey, retryKey }, consent: true },
    handleErrorLocally: true
  })

export const restoreReportPreview = async (
  submissionKey: string,
  retryKey: string | undefined,
  signal: AbortSignal
): Promise<{
  session: AiConversationSession
  previewId: string
  proposal: AiAssistanceResult
  datasetIds: string[]
}> => {
  const response = await request.post({
    url: '/ai/report/execution/recover-preview',
    data: { submissionKey, retryKey },
    signal,
    handleErrorLocally: true
  })
  return response.data
}
