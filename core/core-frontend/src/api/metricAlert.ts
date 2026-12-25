import request from '@/config/axios'

export interface AlertOption {
  id: string
  label: string
}
export interface AlertFields {
  dashboardId: string
  title: string
  metrics: AlertOption[]
  dates: AlertOption[]
  groups: AlertOption[]
}
export const periods = ['TODAY', 'YESTERDAY', 'WEEK', 'MONTH', 'LAST_WEEKDAY', 'ALL'] as const
export const conditions = ['ABOVE', 'BELOW', 'RISE', 'FALL', 'EMPTY'] as const
export interface AlertSpec {
  name: string
  chartId: string
  metricId: string
  dateId: string
  groupId: string
  channelId: string
  period: (typeof periods)[number]
  condition: (typeof conditions)[number]
  threshold: number
  consecutive: number
  time: string
  recovery: boolean
}
export interface AlertRule {
  id: string
  spec: AlertSpec
  enabled: boolean
  firing: boolean
  nextAt: number
}
export interface Feedback {
  outcome: string
  detail: string
}
export interface Overview {
  rules: AlertRule[]
  channels: { id: string; name: string; signed: boolean }[]
  runs: (Feedback & { name: string; executedAt: number })[]
  zone: string
}
const base = '/community/metric-alert'
async function get<T>(path: string) {
  return (await request.get<{ data: T }>({ url: base + path })).data
}
async function post<T = void>(path: string, data?: unknown) {
  return (await request.post<{ data: T }>({ url: base + path, data })).data
}
export const metricAlerts = {
  overview: () => get<Overview>('/overview'),
  dashboards: () => get<AlertOption[]>('/dashboards'),
  charts: (id: string) => get<AlertOption[]>('/charts/' + id),
  fields: (id: string) => get<AlertFields>('/fields/' + id),
  save: (spec: AlertSpec, id?: string) => post('/rules' + (id ? '/' + id : ''), spec),
  preview: (spec: AlertSpec) => post<Feedback>('/preview', spec),
  toggle: (id: string, enabled: boolean) => post('/rules/' + id + '/enable', { enabled }),
  removeRule: (id: string) => post('/rules/' + id + '/delete'),
  addChannel: (data: { name: string; webhook: string; secret: string }) => post('/channels', data),
  testChannel: (id: string) => post<Feedback>('/channels/' + id + '/test'),
  removeChannel: (id: string) => post('/channels/' + id + '/delete')
}
