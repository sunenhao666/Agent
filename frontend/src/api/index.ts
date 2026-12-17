import http, { rawRequest } from './http'

/** 登录相关 */
export const authApi = {
  login: (username: string, password: string) =>
    http.post('/api/admin/auth/login', { username, password }),
  me: () => http.get('/api/admin/auth/me'),
  logout: () => http.post('/api/admin/auth/logout')
}

/** Agent 管理 */
export const agentApi = {
  list: (params: Record<string, any>) => http.get('/api/admin/agents', { params }),
  get: (id: number) => http.get(`/api/admin/agents/${id}`),
  create: (data: any) => http.post('/api/admin/agents', data),
  update: (id: number, data: any) => http.put(`/api/admin/agents/${id}`, data),
  updateStatus: (id: number, status: string) =>
    http.patch(`/api/admin/agents/${id}/status`, { status }),
  remove: (id: number) => http.delete(`/api/admin/agents/${id}`)
}

/** 凭据管理 */
export const credentialApi = {
  list: (agentId: number) => http.get(`/api/admin/agents/${agentId}/credentials`),
  create: (agentId: number, data: any) =>
    http.post(`/api/admin/agents/${agentId}/credentials`, data),
  rotate: (id: number, graceSeconds = 0) =>
    http.post(`/api/admin/credentials/${id}/rotate`, { graceSeconds }),
  revoke: (id: number) => http.post(`/api/admin/credentials/${id}/revoke`),
  remove: (id: number) => http.delete(`/api/admin/credentials/${id}`)
}

/** 资源注册 */
export const resourceApi = {
  list: (params: Record<string, any>) => http.get('/api/admin/resources', { params }),
  all: () => http.get('/api/admin/resources/all'),
  create: (data: any) => http.post('/api/admin/resources', data),
  update: (id: number, data: any) => http.put(`/api/admin/resources/${id}`, data),
  remove: (id: number) => http.delete(`/api/admin/resources/${id}`)
}

/** 策略管理 */
export const policyApi = {
  list: () => http.get('/api/admin/policies'),
  create: (data: any) => http.post('/api/admin/policies', data),
  update: (id: number, data: any) => http.put(`/api/admin/policies/${id}`, data),
  toggle: (id: number, enabled: boolean) =>
    http.patch(`/api/admin/policies/${id}/enabled`, { enabled }),
  remove: (id: number) => http.delete(`/api/admin/policies/${id}`),
  evaluate: (data: any) => http.post('/api/admin/policies/evaluate', data)
}

/** 审计日志 */
export const auditApi = {
  list: (params: Record<string, any>) => http.get('/api/admin/audit-logs', { params }),
  stats: (hours = 24) => http.get('/api/admin/audit-logs/stats', { params: { hours } })
}

/** 风险事件 */
export const riskApi = {
  list: (params: Record<string, any>) => http.get('/api/admin/risk-events', { params }),
  updateStatus: (id: number, status: string) =>
    http.patch(`/api/admin/risk-events/${id}/status`, { status })
}

/** 仪表盘 */
export const dashboardApi = {
  overview: (hours = 24) => http.get('/api/admin/dashboard', { params: { hours } })
}

/** 短期令牌 */
export const oauthApi = {
  token: (data: any) => http.post('/api/oauth/token', data),
  introspect: (token: string) => http.post('/api/oauth/introspect', { token }),
  revoke: (token: string) => http.post('/api/oauth/revoke', { token })
}

/** 网关直连（Playground 用） */
export function callGateway(options: {
  method: string
  path: string
  agentKey?: string
  bearer?: string
  body?: string
}) {
  const headers: Record<string, string> = { 'Content-Type': 'application/json' }
  if (options.agentKey) {
    headers['X-Agent-Key'] = options.agentKey
  }
  if (options.bearer) {
    headers['Authorization'] = `Bearer ${options.bearer}`
  }
  return rawRequest({
    method: options.method,
    url: options.path,
    headers,
    data: options.body && options.body.trim() ? options.body : undefined
  })
}
