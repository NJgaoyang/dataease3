import request from '@/config/axios'

export const loadPluginApi = (key: string) =>
  request.get({ url: `/xpackComponent/contentPlugin/${key}` })

// Community builds have no commercial XPack runtime. Keep the legacy API shape locally.
export const xpackModelApi = () => Promise.resolve({ code: 0, msg: '', data: false })
