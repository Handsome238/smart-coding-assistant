import { afterEach, describe, expect, it, vi } from 'vitest'
import { exerciseApi, exerciseError } from '../src/api/exercises'
import { createPersonalExercise, creationIssue, exerciseBody } from '../src/state/exerciseCreation'
import { newDraft } from '../src/state/storage'
import type { CreatedExercise, ExerciseDraft, ExerciseSummary, Page } from '../src/api/types'

const time = '2026-12-05T08:05:00Z'
const title = '子数组 %_+&'
const rawStatement = ' 输入 nums 与 k。\n返回个数。 '
const created: CreatedExercise = {
  exerciseId: 'ex-101',
  status: 'DRAFT',
  draftRevision: 1,
  currentExerciseVersion: null,
  currentTestVersion: null,
  createdAt: time,
}
const draft: ExerciseDraft = {
  exerciseId: 'ex-101',
  draftRevision: 1,
  title,
  rawStatement,
  definition: null,
  extractionId: null,
  updatedAt: time,
}
const page: Page<ExerciseSummary> = {
  items: [
    {
      exerciseId: 'ex-101',
      title,
      status: 'DRAFT',
      currentExerciseVersion: null,
      currentTestVersion: null,
      lastPracticedAt: null,
      practiceStatus: 'NOT_STARTED',
      updatedAt: time,
    },
  ],
  nextCursor: null,
  hasMore: false,
}
const local = () => ({ ...newDraft(), title, statement: rawStatement })
const ok = (data: unknown, status = 200) =>
  new Response(JSON.stringify({ code: 'OK', message: '成功', data, requestId: 'req-01' }), {
    status,
  })
afterEach(() => vi.unstubAllGlobals())

describe('3.6 创建个人练习', () => {
  it.each(['JAVA_MAIN', 'JAVA_METHOD'] as const)(
    '仅提交四个规定字段并保留原题面 %s',
    async (entryMode) => {
      const send = vi.fn().mockResolvedValue(ok(created, 201))
      vi.stubGlobal('fetch', send)
      await createPersonalExercise('token', {
        ...local(),
        entryMode,
        input: '私有输入',
        expected: '未确认',
      })
      const [url, init] = send.mock.calls[0] as [string, RequestInit]
      const headers = new Headers(init.headers)
      expect(url).toBe('/api/exercises')
      expect(init.method).toBe('POST')
      expect(headers.get('Authorization')).toBe('Bearer token')
      expect(headers.get('Content-Type')).toBe('application/json')
      expect(headers.get('Idempotency-Key')).toMatch(/^[a-zA-Z0-9-]{8,64}$/)
      expect(JSON.parse(init.body as string)).toEqual({
        title,
        rawStatement,
        language: 'java',
        entryMode,
      })
    },
  )

  it('响应丢失后刷新重试保持原键原体，成功后禁止重复发送，题面改变才新建', async () => {
    const send = vi
      .fn()
      .mockRejectedValueOnce(new Error())
      .mockResolvedValueOnce(ok(created, 201))
      .mockResolvedValueOnce(ok({ ...created, exerciseId: 'ex-102' }, 201))
    vi.stubGlobal('fetch', send)
    const before = local()
    await expect(createPersonalExercise('token', before)).rejects.toMatchObject({
      code: 'NETWORK_ERROR',
    })
    const after = JSON.parse(JSON.stringify(before))
    expect(await createPersonalExercise('token', after)).toBe('ex-101')
    expect(await createPersonalExercise('token', after)).toBe('ex-101')
    after.statement += '2'
    expect(await createPersonalExercise('token', after)).toBe('ex-102')
    expect(send).toHaveBeenCalledTimes(3)
    const [first, retry, changed] = send.mock.calls.map(([, init]) => init)
    expect(first.body).toBe(retry.body)
    const key = (init: RequestInit) => new Headers(init.headers).get('Idempotency-Key')
    expect(key(first)).toBe(key(retry))
    expect(key(first)).not.toBe(key(changed))
  })

  it('校验空白、Unicode 码点、题面和 JSON 字节限制', () => {
    const limits = { statementChars: 20000, requestBytes: 262144 }
    const body = exerciseBody(local())
    expect(creationIssue({ ...body, title: '   ' }, limits)).toBeTruthy()
    expect(creationIssue({ ...body, rawStatement: '\n' }, limits)).toBeTruthy()
    expect(
      creationIssue({ ...body, title: '😀'.repeat(100), rawStatement: '字'.repeat(20000) }, limits),
    ).toBe('')
    expect(creationIssue({ ...body, title: '字'.repeat(101) }, limits)).toBeTruthy()
    expect(creationIssue({ ...body, rawStatement: '字'.repeat(20001) }, limits)).toBeTruthy()
    expect(creationIssue(body, { ...limits, statementChars: 2 })).toBeTruthy()
    expect(
      creationIssue(body, { ...limits, requestBytes: JSON.stringify(body).length }),
    ).toBeTruthy()
  })

  it.each([
    [200, created],
    [201, { ...created, status: 'CONFIRMED' }],
  ])('拒绝不符合创建约定的响应 %i', async (status, data) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(ok(data, status)))
    await expect(createPersonalExercise('token', local())).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
    })
  })
})

describe('3.7 列表与 3.8 草稿读取', () => {
  it('首屏省略空条件，翻页保留原始筛选和不透明游标，GET 无正文', async () => {
    const send = vi
      .fn()
      .mockResolvedValueOnce(ok(page))
      .mockResolvedValueOnce(ok(page))
      .mockResolvedValueOnce(ok(draft))
    vi.stubGlobal('fetch', send)
    await exerciseApi.list('token', { q: '' })
    const cursor = 'a/b+c%='
    expect(
      await exerciseApi.list('token', { q: title, status: 'DRAFT', limit: 10, cursor }),
    ).toEqual(page)
    expect(await exerciseApi.draft('token', 'ex-101')).toEqual(draft)
    expect(send.mock.calls[0][0]).toBe('/api/exercises')
    const url = new URL(send.mock.calls[1][0], 'http://localhost')
    expect(url.pathname).toBe('/api/exercises')
    expect([...url.searchParams]).toEqual([
      ['q', title],
      ['status', 'DRAFT'],
      ['cursor', cursor],
      ['limit', '10'],
    ])
    expect(send.mock.calls[2][0]).toBe('/api/exercises/ex-101/draft')
    for (const [, init] of send.mock.calls) {
      expect(init.method ?? 'GET').toBe('GET')
      expect(init.body).toBeUndefined()
      expect(init.headers.get('Authorization')).toBe('Bearer token')
      expect(init.headers.has('Idempotency-Key')).toBe(false)
      expect(init.headers.has('Content-Type')).toBe(false)
    }
  })
  it('不接受错题面和缺失游标的列表', async () => {
    vi.stubGlobal(
      'fetch',
      vi
        .fn()
        .mockResolvedValueOnce(ok(draft))
        .mockResolvedValueOnce(ok({ ...page, hasMore: true })),
    )
    await expect(exerciseApi.draft('token', 'ex-102')).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
    })
    await expect(exerciseApi.list('token')).rejects.toMatchObject({ code: 'INVALID_RESPONSE' })
  })
  it.each([
    [401, 'SESSION_EXPIRED', '已失效'],
    [404, 'RESOURCE_NOT_FOUND', '无法访问'],
    [409, 'REQUEST_IN_PROGRESS', '正在处理'],
  ] as const)('提示 %i，保留错误码和请求编号', async (status, code, text) => {
    const response = new Response(
      JSON.stringify({
        code,
        message: '失败',
        requestId: 'req-err',
        data: null,
        error: { retryable: false, details: [] },
      }),
      { status },
    )
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response))
    const error = await (
      status === 409
        ? createPersonalExercise('token', local())
        : exerciseApi.draft('token', 'ex-101')
    ).catch((e: unknown) => e)
    expect(error).toMatchObject({ status, code, requestId: 'req-err' })
    expect(exerciseError(error)).toContain(text)
  })
})
