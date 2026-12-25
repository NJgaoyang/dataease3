import messages from '@/locales/zh-CN'
export const useI18n = () => ({ t: key => messages.metric_alert[key.split('.')[1]] })
export const useRoute = () => ({ query: Object.fromEntries(new URLSearchParams(location.search)) })
export const captureAuthScope = () => () => true
const dashboard = { id: '1000000000000000001', label: '日报' }
const chart = { id: '1000000000000000002', label: '在租用户统计' }
const overview = {
  zone: 'Asia/Shanghai',
  channels: [{ id: '45', name: '运营', signed: true }],
  rules: [],
  runs: []
}
const responses = {
  overview,
  dashboards: [dashboard],
  ['charts/' + dashboard.id]: [chart, { id: '1000000000000000003', label: '用户日报统计' }],
  ['fields/' + chart.id]: {
    dashboardId: dashboard.id,
    title: '日报 / 在租用户统计',
    metrics: [{ id: '11', label: '新增用户' }],
    groups: [{ id: '12', label: '城市' }],
    dates: [{ id: '13', label: '统计日期' }]
  }
}
window.posts = []
export default {
  get: async ({ url }) => ({ data: structuredClone(responses[url.split('/metric-alert/')[1]]) }),
  post: async ({ url, data }) => {
    const path = url.split('/metric-alert/')[1]
    window.posts.push(path)
    if (path === 'rules')
      overview.rules.push({
        id: '9',
        spec: JSON.parse(JSON.stringify(data)),
        enabled: true,
        nextAt: Date.now()
      })
    if (path === 'rules/9') overview.rules[0].spec = JSON.parse(JSON.stringify(data))
    if (path === 'channels/45/delete') {
      if (overview.rules.some(rule => rule.spec.channelId === '45'))
        throw new Error('Channel in use')
      overview.channels = overview.channels.filter(channel => channel.id !== '45')
    }
    if (path === 'rules/9/enable') overview.rules[0].enabled = data.enabled
    if (path === 'channels') overview.channels.unshift({ id: '46', name: data.name, signed: true })
    return { data: { outcome: 'NORMAL', detail: '汇总 692' } }
  }
}
