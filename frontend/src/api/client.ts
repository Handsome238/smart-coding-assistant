import type { ApiEnvelope, Capabilities, Session, StoredSession } from './types'

export class ApiError extends Error {
  constructor(
    message: string,
    public readonly code: string,
    public readonly status: number,
    public readonly requestId?: string,
  ) {
    super(message)
    this.name = 'ApiError'
  }
}

function isApiEnvelope<T>(value: unknown): value is ApiEnvelope<T> {
  if (value === null || typeof value !== 'object' || Array.isArray(value)) return false
  const body = value as Record<string, unknown>
  return (
    typeof body.code === 'string' &&
    body.code.length > 0 &&
    typeof body.message === 'string' &&
    typeof body.requestId === 'string'
  )
}

export async function request<T>(
  path: string,
  { expectedStatus = 200, ...init }: RequestInit & { expectedStatus?: number } = {},
  token?: string,
): Promise<T> {
  if (typeof init.body === 'string' && new TextEncoder().encode(init.body).length > 262144)
    throw new ApiError('请求总大小超过 256 KiB，请减少内容。', 'PAYLOAD_TOO_LARGE', 413)
  const headers = new Headers(init.headers)
  if (init.body) headers.set('Content-Type', 'application/json')
  if (token) headers.set('Authorization', `Bearer ${token}`)
  headers.set('X-Request-Id', crypto.randomUUID())
  let response: Response
  try {
    response = await fetch(path, { ...init, headers, signal: AbortSignal.timeout(15_000) })
  } catch {
    throw new ApiError(
      '暂时无法连接服务，请确认后端已启动后重试。当前编辑不受影响。',
      'NETWORK_ERROR',
      0,
    )
  }
  let body: unknown
  try {
    body = await response.json()
  } catch {
    throw new ApiError(
      '服务返回了无法识别的内容，请稍后重试。',
      'INVALID_RESPONSE',
      response.status,
    )
  }
  if (!isApiEnvelope<T>(body)) {
    throw new ApiError(
      '服务返回了无法识别的内容，请稍后重试。',
      'INVALID_RESPONSE',
      response.status,
    )
  }
  if (!response.ok || body.code !== 'OK') {
    throw new ApiError(
      body.message || '请求未完成，请稍后重试。',
      body.code || 'INVALID_RESPONSE',
      response.status,
      body.requestId,
    )
  }
  if (response.status !== expectedStatus) {
    throw new ApiError(
      '服务返回的状态码与接口约定不符。',
      'INVALID_RESPONSE',
      response.status,
      body.requestId,
    )
  }
  if (body.data === null || body.data === undefined) {
    throw new ApiError(
      '服务缺少返回数据，请稍后重试。',
      'INVALID_RESPONSE',
      response.status,
      body.requestId,
    )
  }
  return body.data
}

export const sessionApi = {
  create: (displayName: string, clientId: string, idempotencyKey: string) =>
    request<StoredSession>('/api/sessions', {
      method: 'POST',
      expectedStatus: 201,
      headers: { 'X-Client-Id': clientId, 'Idempotency-Key': idempotencyKey },
      body: JSON.stringify({ displayName }),
    }),
  current: (token: string) => request<Session>('/api/sessions/current', {}, token),
  revoke: (token: string) =>
    request<{ revoked: boolean }>('/api/sessions/current', { method: 'DELETE' }, token),
  capabilities: (token: string) => request<Capabilities>('/api/capabilities', {}, token),
}
