import request from '@/config/axios'

export const sessionPageApi = (page: number, size: number) =>
  request.get({ url: `/enterprise/session/page/${page}/${size}` })

export const revokeSessionApi = (sessionId: string) =>
  request.delete({ url: `/enterprise/session/${encodeURIComponent(sessionId)}` })

export const revokeUserSessionsApi = (userId: string | number) =>
  request.post({ url: `/enterprise/session/user/${userId}/revoke-all` })

export const currentOrganizationsApi = () =>
  request.get({ url: '/enterprise/session/organizations' })

export const switchOrganizationApi = (orgId: string | number) =>
  request.post({ url: `/enterprise/session/switch-org/${orgId}` })
