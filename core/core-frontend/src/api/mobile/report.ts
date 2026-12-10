import request from '@/config/axios'
import type { QueryRequest } from '@/config/axios/queryScope'

export interface MobileDashboard {
  id: string
  name: string
}

const base = '/community/mobile/dashboards'

export const listMobileDashboards = () =>
  request.get<{ data: MobileDashboard[] }>({ url: base, handleErrorLocally: true })

export const checkMobileDashboard = (id: string, queryRequest?: QueryRequest) =>
  request.get<{ data: MobileDashboard }>({
    url: base + '/' + encodeURIComponent(id),
    queryRequest,
    handleErrorLocally: true
  })
