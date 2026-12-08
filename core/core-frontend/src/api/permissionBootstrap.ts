import { getPolicyService } from '@/config/axios/policyService'

export const readPermissionRevision = async () => {
  const service = await getPolicyService()
  const result = await service<{ data: { broad: string } }, { data: { broad: string } }>({
    url: '/community/query-policy/scoped-revision',
    method: 'post',
    data: [],
    timeout: 8000,
    handleErrorLocally: true
  })
  const broad = result.data?.broad
  if (typeof broad !== 'string' || !/^(0|[1-9][0-9]*)$/.test(broad))
    throw new Error('Invalid permission revision')
  return broad
}

interface PermissionBootstrap {
  broad: string
  menus: AppCustomRouteRecordRaw[]
  user: { id: string; oid: string; systemAdmin: boolean; orgAdmin: boolean }
}

export const readPermissionBootstrap = async (): Promise<PermissionBootstrap> => {
  const service = await getPolicyService()
  const result = await service<{ data: PermissionBootstrap }, { data: PermissionBootstrap }>({
    url: '/community/query-policy/bootstrap',
    method: 'get',
    timeout: 8000,
    handleErrorLocally: true
  })
  const data = result.data
  if (
    typeof data?.broad !== 'string' ||
    !/^(0|[1-9][0-9]*)$/.test(data.broad) ||
    !Array.isArray(data.menus) ||
    !data.user
  )
    throw new Error('Invalid permission bootstrap')
  return data
}
