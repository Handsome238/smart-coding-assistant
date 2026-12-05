import { afterEach, describe, expect, it, vi } from 'vitest'
import { request, sessionApi } from '../src/api/client'

afterEach(() => vi.unstubAllGlobals())
describe('API 客户端契约', () => {
  it('会话创建携带幂等键和客户端标识，正文只含显示名', async () => {
    const fetch = vi
      .fn()
      .mockResolvedValue(
        new Response(JSON.stringify({ code: 'OK', data: { sessionId: 'ses-1' } }), { status: 201 }),
      )
    vi.stubGlobal('fetch', fetch)
    await sessionApi.create('同学', 'client-id', 'idempotency-key')
    const [path, init] = fetch.mock.calls[0] as [string, RequestInit]
    expect(path).toBe('/api/sessions')
    expect(new Headers(init.headers).get('Idempotency-Key')).toBe('idempotency-key')
    expect(new Headers(init.headers).get('X-Client-Id')).toBe('client-id')
    expect(JSON.parse(init.body as string)).toEqual({ displayName: '同学' })
  })
  it('受保护查询携带 Bearer 令牌且没有请求体', async () => {
    const fetch = vi
      .fn()
      .mockResolvedValue(new Response(JSON.stringify({ code: 'OK', data: { features: {} } })))
    vi.stubGlobal('fetch', fetch)
    await sessionApi.capabilities('private-token')
    const init = fetch.mock.calls[0][1] as RequestInit
    expect(new Headers(init.headers).get('Authorization')).toBe('Bearer private-token')
    expect(init.body).toBeUndefined()
  })
  it('HTTP 错误保留错误码与请求编号，不能成为成功结果', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(
          JSON.stringify({
            code: 'AUTH_REQUIRED',
            message: '请重新建立会话',
            data: null,
            requestId: 'req-1',
          }),
          { status: 401 },
        ),
      ),
    )
    await expect(request('/api/capabilities')).rejects.toMatchObject({
      code: 'AUTH_REQUIRED',
      status: 401,
      requestId: 'req-1',
    })
  })
  it('网络失败不伪造离线业务结果', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('network failed')))
    await expect(request('/api/capabilities')).rejects.toMatchObject({
      code: 'NETWORK_ERROR',
      status: 0,
    })
  })
})
