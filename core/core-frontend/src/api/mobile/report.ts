import request from '@/config/axios'
import type { QueryRequest } from '@/config/axios/queryScope'

export interface MobileDashboard {
  id: string
  name: string
  category?: string
  updatedAt?: number
}

const base = '/community/mobile/dashboards'

export const listMobileDashboards = () =>
  request.get<{ data: MobileDashboard[] }>({ url: base, handleErrorLocally: true })

export const mobileCatalog = (revision?: string) =>
  request.get<{ data: { revision: string; items: MobileDashboard[] | null } }>({
    url: base + '/catalog',
    params: revision ? { revision } : {},
    handleErrorLocally: true
  })

export const checkMobileDashboard = (id: string, queryRequest?: QueryRequest) =>
  request.get<{ data: MobileDashboard }>({
    url: base + '/' + encodeURIComponent(id),
    queryRequest,
    handleErrorLocally: true
  })
