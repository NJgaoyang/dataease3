import request from '@/config/axios'

export interface MobileDashboard {
  id: string
  name: string
}

const base = '/community/mobile/dashboards'

export const listMobileDashboards = () =>
  request.get<{ data: MobileDashboard[] }>({ url: base, handleErrorLocally: true })

export const checkMobileDashboard = (id: string) =>
  request.get<{ data: MobileDashboard }>({
    url: base + '/' + encodeURIComponent(id),
    handleErrorLocally: true
  })
