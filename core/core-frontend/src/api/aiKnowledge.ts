import request from '@/config/axios'

export type AiKnowledgeKind = 'BUSINESS_RULE' | 'PREFERENCE' | 'RECIPE' | 'METRIC'
export interface AiKnowledgeMetric {
  grain: string
  unit: string
}
export interface AiKnowledgeEntry {
  id: string
  kind: AiKnowledgeKind
  title: string
  content: string
  datasetId: string | null
  keywords: string[]
  stages: string[]
  enabled: boolean
  version: number
  createdAt: number
  updatedAt: number
  metric?: AiKnowledgeMetric | null
}
export interface AiKnowledgeProfile {
  revision: number
  entries: AiKnowledgeEntry[]
  versions: AiKnowledgeEntry[]
  subscribed: boolean
}
export interface AiMetricDictionary {
  revision: number
  canManage: boolean
  entries: AiKnowledgeEntry[]
}
export interface AiKnowledgeMutation {
  expectedRevision: number
  id?: string
  kind: AiKnowledgeKind
  title: string
  content: string
  datasetId?: string | null
  keywords: string[]
  stages: string[]
  enabled: boolean
  metric?: AiKnowledgeMetric
}
export interface AiReportSkillStage {
  id: string
  title: string
  execution: string
  description: string
}
export interface AiReportSkillCatalogue {
  nativeSkills: {
    id: string
    scene: string
    version: string
    name: string
    description: string
    parameters: Record<string, string>
    retrySafety: string
  }[]
  stages: AiReportSkillStage[]
}
export interface AiKnowledgeProposal {
  sessionId: string
  executionId: string
  contextVersion: string
  draftVersion: string
}

const base = '/ai/report/knowledge'
const data = <T>(promise: Promise<{ data: T }>) => promise.then(result => result.data)
export const getAiKnowledge = (datasetId: string, signal?: AbortSignal) =>
  data<AiKnowledgeProfile>(
    request.get({ url: base, params: { datasetId }, signal, handleErrorLocally: true })
  )
export const getAiSkillCatalogue = (signal?: AbortSignal) =>
  data<AiReportSkillCatalogue>(
    request.get({ url: base + '/skills', signal, handleErrorLocally: true })
  )
export const getAiKnowledgePrivacy = (signal?: AbortSignal) =>
  data<{ revision: number }>(
    request.get({ url: base + '/privacy', signal, handleErrorLocally: true })
  )
export const getAiMetricDictionary = (datasetId: string, signal?: AbortSignal) =>
  data<AiMetricDictionary>(
    request.get({
      url: base + '/dictionary',
      params: { datasetId },
      signal,
      handleErrorLocally: true
    })
  )
export const subscribeAiMetricDictionary = (
  datasetId: string,
  subscribed: boolean,
  expectedRevision: number,
  signal?: AbortSignal
) =>
  data<AiKnowledgeProfile>(
    request.post({
      url: base + '/dictionary/subscription',
      params: { datasetId },
      data: { subscribed, expectedRevision },
      signal,
      handleErrorLocally: true
    })
  )
export const publishAiMetric = (
  datasetId: string,
  value: AiKnowledgeMutation,
  signal?: AbortSignal
) =>
  data<AiMetricDictionary>(
    request.post({
      url: base + '/dictionary',
      params: { datasetId },
      data: value,
      signal,
      handleErrorLocally: true
    })
  )
export const unpublishAiMetric = (
  datasetId: string,
  id: string,
  expectedRevision: number,
  signal?: AbortSignal
) =>
  data<AiMetricDictionary>(
    request.post({
      url: base + '/dictionary/remove',
      params: { datasetId },
      data: { id, expectedRevision },
      signal,
      handleErrorLocally: true
    })
  )
export const saveAiKnowledge = (
  datasetId: string,
  value: AiKnowledgeMutation,
  signal?: AbortSignal
) =>
  data<AiKnowledgeProfile>(
    request.post({
      url: base,
      params: { datasetId },
      data: value,
      signal,
      handleErrorLocally: true
    })
  )
export const removeAiKnowledge = (
  datasetId: string,
  id: string,
  expectedRevision: number,
  signal?: AbortSignal
) =>
  data<AiKnowledgeProfile>(
    request.post({
      url: base + '/remove',
      params: { datasetId },
      data: { id, expectedRevision },
      signal,
      handleErrorLocally: true
    })
  )
export const restoreAiSkill = (
  datasetId: string,
  id: string,
  version: number,
  expectedRevision: number,
  signal?: AbortSignal
) =>
  data<AiKnowledgeProfile>(
    request.post({
      url: base + '/restore',
      params: { datasetId },
      data: { id, version, expectedRevision },
      signal,
      handleErrorLocally: true
    })
  )
export const clearAiKnowledge = (expectedRevision: number, signal?: AbortSignal) =>
  data<AiKnowledgeProfile>(
    request.post({
      url: base + '/clear',
      data: { expectedRevision },
      signal,
      handleErrorLocally: true
    })
  )
export const rememberAiReport = (
  proposal: AiKnowledgeProposal,
  expectedRevision: number,
  title: string,
  signal?: AbortSignal
) =>
  data<AiKnowledgeProfile>(
    request.post({
      url: base + '/remember',
      data: { ...proposal, expectedRevision, title },
      signal,
      handleErrorLocally: true
    })
  )
