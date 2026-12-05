import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError, request, sessionApi } from '../src/api/client'

afterEach(() => vi.unstubAllGlobals())
describe('API 客户端契约', () => {
  it('会话创建携带幂等键和客户端标识，正文只含显示名', async () => {
    const fetch = vi.fn().mockResolvedValue(
      new Response(
        JSON.stringify({
          code: 'OK',
          message: '成功',
          requestId: 'req-create',
          data: { sessionId: 'ses-1' },
        }),
        { status: 201 },
      ),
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
    const fetch = vi.fn().mockResolvedValue(
      new Response(
        JSON.stringify({
          code: 'OK',
          message: '成功',
          requestId: 'req-capabilities',
          data: { features: {} },
        }),
      ),
    )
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
  it.each([
    ['null', null],
    ['数组', []],
    ['字符串', 'unexpected response'],
    ['数字', 42],
    ['布尔值', false],
    ['缺少外壳字段', { code: 'OK', data: {} }],
    ['非字符串错误码', { code: 500, message: '错误', requestId: 'req-invalid', data: null }],
    [
      '非字符串错误信息',
      { code: 'FAILED', message: { text: '错误' }, requestId: 'req-invalid', data: null },
    ],
    ['非字符串请求编号', { code: 'FAILED', message: '错误', requestId: 123, data: null }],
  ])('拒绝%s响应并返回统一接口错误', async (_name, payload) => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(new Response(JSON.stringify(payload), { status: 502 })),
    )
    const failure = await request('/api/capabilities').catch((error: unknown) => error)
    expect(failure).toBeInstanceOf(ApiError)
    expect(failure).toMatchObject({ code: 'INVALID_RESPONSE', status: 502 })
  })
  it('合法JSON但不是接口外壳时，HTTP 200也不能变成成功结果', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('null')))
    await expect(request('/api/capabilities')).rejects.toMatchObject({
      name: 'ApiError',
      code: 'INVALID_RESPONSE',
      status: 200,
    })
  })
  it('非JSON错误页统一报告无法识别的响应', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(new Response('<html>Bad gateway</html>', { status: 502 })),
    )
    await expect(request('/api/capabilities')).rejects.toMatchObject({
      name: 'ApiError',
      code: 'INVALID_RESPONSE',
      status: 502,
    })
  })
  it('合法业务错误保留消息、错误码和请求编号', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(
          JSON.stringify({
            code: 'VERSION_CONFLICT',
            message: '请重新读取当前版本',
            data: null,
            requestId: 'req-conflict',
            error: { retryable: false, details: [] },
          }),
          { status: 409 },
        ),
      ),
    )
    await expect(request('/api/exercises/example/tests')).rejects.toMatchObject({
      name: 'ApiError',
      code: 'VERSION_CONFLICT',
      message: '请重新读取当前版本',
      status: 409,
      requestId: 'req-conflict',
    })
  })
})
