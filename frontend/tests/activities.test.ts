import { afterEach, expect, it, vi } from 'vitest'
import {
  activities,
  bound,
  scopes,
  verdict,
  type Task,
  type Manifest,
  type Run,
} from '../src/api/activities'
import { freeContext, problemContext, type Submission } from '../src/api/code'
import { freeEntrySpec, mainEntry } from '../src/state/entry'
import { watchTask } from '../src/state/watchTask'
import { ApiError } from '../src/api/client'
import { exerciseApi } from '../src/api/exercises'
const sub: Submission = {
  ...freeContext,
  submissionId: 's1',
  codeHash: 'h',
  source: 'class Main{}',
  language: 'java',
  parentSubmissionId: null,
  createdAt: '',
  entrySpec: mainEntry(),
}
const api = activities('token', 'test')
const task: Task = { ...sub, taskId: 't1', type: 'RUN', state: 'QUEUED', resultRef: null }
afterEach(() => {
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
  vi.useRealTimers()
})
function mock(data: unknown, status = 200) {
  const send = vi.fn().mockResolvedValue(
    new Response(JSON.stringify({ data, requestId: 'req', code: 'OK', message: 'ok' }), {
      status,
    }),
  )
  vi.stubGlobal('fetch', send)
  return (path: string, body?: unknown) => {
    expect(send).toHaveBeenCalledTimes(1)
    const [url, init] = send.mock.calls[0]
    expect(url).toBe('/api/' + path)
    expect(init.headers.get('Authorization')).toBe('Bearer token')
    if (body) {
      expect(init.method).toBe('POST')
      expect(init.headers.get('Idempotency-Key')).toMatch(/^[a-z0-9-]{8,64}$/i)
      expect(JSON.parse(init.body)).toEqual(body)
    } else expect(init.body).toBeUndefined()
  }
}
it('C09 来源、入口与执行范围严格匹配', () => {
  expect(scopes(sub)).toEqual(['COMPILE', 'CUSTOM'])
  expect(scopes({ ...sub, ...problemContext('CUSTOM', 'x', 1, 2) })).toEqual([
    'COMPILE',
    'CUSTOM',
    'USER_TESTS',
  ])
  expect(scopes({ ...sub, ...problemContext('CURATED', 'x', 1, 2) })).toEqual([
    'COMPILE',
    'CUSTOM',
    'SAMPLE',
    'ALL',
  ])
  const fragment = { ...sub, entrySpec: freeEntrySpec(mainEntry(), true) }
  expect(scopes(fragment)).toEqual([])
  expect(() => api.trace(fragment, 'in')).toThrow()
  expect(() => api.run(sub, 'CUSTOM')).toThrow()
  expect(() => api.run(sub, 'ALL')).toThrow()
})
it('C09 运行与取消正文、请求头和成功码', async () => {
  let verify = mock(task, 202)
  await api.run(sub, 'CUSTOM', 'in')
  verify('submissions/s1/runs', { scope: 'CUSTOM', inputRef: 'in' })
  verify = mock(task, 202)
  await api.run(sub, 'COMPILE', 'in')
  verify('submissions/s1/runs', { scope: 'COMPILE' })
  verify = mock({ taskId: 't1' })
  await api.cancel('t1')
  verify('tasks/t1/cancel', {})
  mock(task)
  await expect(api.run(sub, 'COMPILE')).rejects.toMatchObject({ code: 'INVALID_RESPONSE' })
})
it('C09 历史翻页、任务、证据不带正文且核对版本和哈希', async () => {
  let verify = mock({ items: [] })
  await api.tasks(sub, 'a+')
  verify('tasks?submissionId=s1&limit=20&cursor=a%2B')
  verify = mock(task)
  await api.task('t1')
  verify('tasks/t1')
  verify = mock({})
  await api.evidence('ev')
  verify('evidence/ev')
  expect(() => bound(sub, { ...task, codeHash: 'other' })).toThrow()
  expect(() => bound(sub, { ...task, ...problemContext('CUSTOM', 'x', 1, 1) })).toThrow()
})
it('C09 通过用户测试、样例匹配与正式通过各自独立', () => {
  const r = { sourceType: 'CUSTOM', scope: 'USER_TESTS', verdict: 'PASSED_USER_TESTS' } as Run
  expect(verdict(r)).toContain('用户提供')
  expect(
    verdict({ ...r, sourceType: 'CURATED', scope: 'ALL', verdict: 'PASSED_TESTS' } as Run),
  ).toContain('正式测试')
  expect(
    verdict({
      ...r,
      scope: 'SAMPLE',
      summary: { matched: 1, comparisonTotal: 2 },
      verdict: 'NOT_APPLICABLE',
    }),
  ).toBe('样例匹配 1 / 2')
  expect(verdict({ ...r, scope: 'CUSTOM', verdict: 'NOT_APPLICABLE' })).toContain('未判题')
})
function polling() {
  vi.useFakeTimers()
  const doc = Object.assign(new EventTarget(), { hidden: false })
  vi.stubGlobal('document', doc)
  const get = vi.spyOn(api, 'task').mockResolvedValue(task)
  const accept = vi.fn()
  const monitor = watchTask(api, task, accept, vi.fn())
  return { doc, get, accept, monitor }
}
it('C09 2 秒轮询，隐藏暂停，重新可见立即查询，终态停止', async () => {
  const { doc, get, accept } = polling()
  await vi.advanceTimersByTimeAsync(1999)
  expect(get).not.toHaveBeenCalled()
  await vi.advanceTimersByTimeAsync(1)
  expect(get).toHaveBeenCalledTimes(1)
  doc.hidden = true
  doc.dispatchEvent(new Event('visibilitychange'))
  await vi.advanceTimersByTimeAsync(6000)
  expect(get).toHaveBeenCalledTimes(1)
  get.mockResolvedValue({ ...task, state: 'CANCELLED' })
  doc.hidden = false
  doc.dispatchEvent(new Event('visibilitychange'))
  expect(get).toHaveBeenCalledTimes(2)
  await vi.advanceTimersByTimeAsync(10000)
  expect(accept).toHaveBeenCalledTimes(2)
  expect(get).toHaveBeenCalledTimes(2)
})
it('C09 网络失败仅重试 GET，退避 2/4/8 秒封顶，卸载停止', async () => {
  const { get, monitor } = polling()
  get.mockRejectedValue(new ApiError('offline', 'NETWORK_ERROR', 0))
  let n = 0
  for (const delay of [2000, 2000, 4000, 8000, 8000]) {
    await vi.advanceTimersByTimeAsync(delay - 1)
    expect(get).toHaveBeenCalledTimes(n)
    await vi.advanceTimersByTimeAsync(1)
    n++
  }
  monitor.stop()
  await vi.advanceTimersByTimeAsync(20000)
  expect(get).toHaveBeenCalledTimes(n)
})
it('C10 提取绑定草稿修订号，应用保留原文与编号', async () => {
  let verify = mock(task, 202)
  await api.extract('ex', 3)
  verify('exercises/ex/extractions', { draftRevision: 3 })
  verify = mock({
    extractionId: 'ext',
    exerciseId: 'ex',
    sourceDraftRevision: 3,
    testSuggestions: [],
  })
  await api.extraction('ext', 'ex', 3)
  verify('extractions/ext')
  const send = vi.fn().mockResolvedValue(
    new Response(
      JSON.stringify({
        code: 'OK',
        message: 'ok',
        requestId: 'req',
        data: { exerciseId: 'ex', draftRevision: 4 },
      }),
    ),
  )
  vi.stubGlobal('fetch', send)
  await exerciseApi.saveDraft(
    'token',
    {
      exerciseId: 'ex',
      draftRevision: 3,
      title: 'a',
      rawStatement: 'raw',
      definition: null,
      updatedAt: '',
      extractionId: null,
    },
    'ext',
  )
  expect(JSON.parse(send.mock.calls[0][1].body)).toMatchObject({
    baseDraftRevision: 3,
    rawStatement: 'raw',
    extractionId: 'ext',
  })
})
it('C10 会话 GET 省略空值，POST 固定六字段，提问只传证据编号', async () => {
  let verify = mock({ items: [] })
  await api.conversations(sub)
  verify('tutor/conversations?sourceType=FREE_CODE&limit=20')
  verify = mock({ ...freeContext, conversationId: 'c1' }, 201)
  await api.create(sub)
  verify('tutor/conversations', freeContext)
  verify = mock(task, 202)
  await api.ask('c1', sub, '哪里出错', 2, ['ev'])
  verify('tutor/messages', {
    conversationId: 'c1',
    submissionId: 's1',
    text: '哪里出错',
    hintLevel: 2,
    evidenceRefs: ['ev'],
  })
  verify = mock({})
  await api.messages('c1')
  verify('tutor/conversations/c1/messages?limit=20')
  verify = mock({})
  await api.reply('r1')
  verify('tutor/replies/r1')
})
it('C11 按事件编号分页，拒绝串输入和跳号', async () => {
  let verify = mock(task, 202)
  await api.trace(sub, 'in')
  verify('submissions/s1/traces', { inputRef: 'in' })
  const m = { ...sub, traceId: 'tr', inputRef: 'in', eventCount: 2 } as unknown as Manifest
  verify = mock(m)
  await api.manifest('tr')
  verify('traces/tr')
  const frame = { submissionId: 's1', inputRef: 'in', traceId: 'tr', eventId: 2 }
  const page = { items: [frame], nextAfterEventId: 2, hasMore: false }
  verify = mock(page)
  await api.events(m, 1)
  verify('traces/tr/events?afterEventId=1&limit=50')
  for (const bad of [{ inputRef: 'other' }, { eventId: 3 }, { traceId: 'foreign' }]) {
    mock({ ...page, items: [{ ...frame, ...bad }] })
    await expect(api.events(m, 1)).rejects.toThrow()
  }
})

it('C09 个人期望不符不判为精选题错误，错配范围不报告通过', () => {
  const r = { scope: 'USER_TESTS', sourceType: 'CUSTOM', verdict: 'EXPECTED_MISMATCH' } as Run
  expect(verdict(r)).toContain('与所填期望不符')
  expect(verdict({ ...r, verdict: 'PASSED_TESTS' })).not.toContain('通过')
})

const state = { exerciseId: 'ex', draftRevision: 3, task: null, latestExtractionId: null }
const extractionTask = {
  ...task,
  sourceType: 'CUSTOM',
  type: 'EXERCISE_EXTRACT',
  exerciseId: 'ex',
  sourceDraftRevision: 3,
  submissionId: null,
  codeHash: null,
}
it('E-18 无缓存时按草稿修订查询，空状态不创建新任务', async () => {
  const verify = mock(state)
  expect(await api.extractionState('ex', 3)).toEqual(state)
  verify('exercises/ex/extractions?draftRevision=3')
})
it('E-18 最新任务与最近成功结果独立，失败或排队时仍可读较早成功建议', async () => {
  for (const status of ['QUEUED', 'FAILED']) {
    const data = {
      ...state,
      task: { ...extractionTask, state: status },
      latestExtractionId: 'ext1',
    }
    mock(data)
    expect(await api.extractionState('ex', 3)).toEqual(data)
  }
})
it('E-18 阻止跨练习、跨修订或提交任务混用，并向上层传递版本冲突', async () => {
  for (const data of [
    { ...state, exerciseId: 'other' },
    { ...state, draftRevision: 1 },
    { ...state, task: { ...extractionTask, sourceDraftRevision: 2 } },
    { ...state, task },
  ]) {
    mock(data)
    await expect(api.extractionState('ex', 3)).rejects.toThrow('不一致')
  }
  mock({
    exerciseId: 'ex',
    extractionId: 'ext1',
    sourceDraftRevision: 2,
    testSuggestions: [],
    status: 'READY',
  })
  await expect(api.extraction('ext1', 'ex', 3)).rejects.toThrow('不一致')
  vi.stubGlobal(
    'fetch',
    vi
      .fn()
      .mockResolvedValue(
        new Response(
          JSON.stringify({ code: 'VERSION_CONFLICT', message: '重读草稿', requestId: 'r' }),
          { status: 409 },
        ),
      ),
  )
  await expect(api.extractionState('ex', 3)).rejects.toMatchObject({
    code: 'VERSION_CONFLICT',
    status: 409,
  })
})
