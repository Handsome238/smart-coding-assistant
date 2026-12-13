import { afterEach, it, expect, vi } from 'vitest'
import { exerciseApi } from '../src/api/exercises'
import type { ExerciseDraft, ExerciseView } from '../src/api/types'
const draft: ExerciseDraft = {
  exerciseId: 'ex-1',
  draftRevision: 3,
  rawStatement: '原文',
  title: '标题',
  updatedAt: '2026-10-20T00:00:00Z',
  extractionId: null,
  definition: null,
}
const view = {
  exerciseId: 'ex-1',
  status: 'DRAFT',
  ownerLearnerId: 'abc',
  draftRevision: 3,
  currentExerciseVersion: null,
  currentTestVersion: null,
  definition: null,
  testSet: null,
} as ExerciseView
function mock(data: unknown, status = 200, code = 'OK') {
  const fn = vi
    .fn()
    .mockResolvedValue(
      new Response(JSON.stringify({ code, message: '消息', requestId: 'req', data }), { status }),
    )
  vi.stubGlobal('fetch', fn)
  return () => {
    const [path, init] = fn.mock.calls[0]
    expect(init.headers.get('Authorization')).toBe('Bearer token')
    return {
      path,
      method: init.method ?? 'GET',
      key: init.headers.get('Idempotency-Key'),
      body: init.body ? JSON.parse(init.body) : undefined,
    }
  }
}
afterEach(() => vi.unstubAllGlobals())
it('C02 当前详情与原文草稿分开读取，手工保存只传五个字段', async () => {
  const get = mock(view)
  await exerciseApi.detail('token', 'ex-1')
  expect(get()).toEqual({ path: '/api/exercises/ex-1', method: 'GET', key: null, body: undefined })
  const put = mock({ ...draft, draftRevision: 4 })
  await exerciseApi.saveDraft('token', { ...draft, extractionId: 'old' })
  expect(put()).toEqual({
    path: '/api/exercises/ex-1/draft',
    method: 'PUT',
    key: null,
    body: {
      baseDraftRevision: 3,
      title: '标题',
      rawStatement: '原文',
      extractionId: null,
      definition: null,
    },
  })
})
it('C02 旧修订冲突保持请求基线，不自动覆盖', async () => {
  mock(null, 409, 'VERSION_CONFLICT')
  await expect(exerciseApi.saveDraft('token', draft)).rejects.toMatchObject({
    status: 409,
    code: 'VERSION_CONFLICT',
  })
  expect(draft.draftRevision).toBe(3)
  expect(fetch).toHaveBeenCalledTimes(1)
})

import { definitionFor, mainEntry, methodEntry, entryIssue } from '../src/state/entry'
import { postAction } from '../src/state/postAction'
it('C03 Main 只收 stdin，方法保持参数顺序并保留原约束', () => {
  const main = definitionFor(draft, mainEntry())
  expect(main.inputSchema).toEqual({
    type: 'object',
    properties: { stdin: { type: 'string' } },
    required: ['stdin'],
    additionalProperties: false,
  })
  const entry = methodEntry()
  entry.parameters = [
    { name: 'nums', type: 'int[]' },
    { name: 'k', type: 'long' },
  ]
  const def = definitionFor(draft, entry)
  expect(def.inputSchema.required).toEqual(['nums', 'k'])
  expect(def.inputSchema.properties.k).toEqual({ type: 'string', pattern: '^-?(0|[1-9][0-9]*)$' })
  def.inputSchema.properties.nums = { type: 'array', items: { type: 'integer' }, maxItems: 200 }
  expect(definitionFor(draft, entry, def).inputSchema).toEqual(def.inputSchema)
  entry.parameters[1].name = 'nums'
  expect(entryIssue(entry)).toContain('重复')
  entry.methodName = 'class'
  expect(entryIssue(entry)).toContain('方法名')
})
it('C03 首确认明确提交空测试集和两个 null 基线，重试不换键', async () => {
  const action = postAction()
  const key = action([3, null, null, []])
  expect(action([3, null, null, []])).toBe(key)
  expect(action([4, null, null, []])).not.toBe(key)
  const sent = mock({ exerciseId: 'ex-1', exerciseVersion: 1, testVersion: 1 }, 201)
  await exerciseApi.confirm('token', view, 3, [], key)
  expect(sent()).toEqual({
    path: '/api/exercises/ex-1/confirm',
    method: 'POST',
    key,
    body: {
      baseDraftRevision: 3,
      baseExerciseVersion: null,
      baseTestVersion: null,
      confirmed: true,
      initialTests: [],
    },
  })
})

it('C05 历史与测试始终成对查询，不以当前指针代替旧快照', async () => {
  const from = { exerciseVersion: 1, testVersion: 2 }
  const set = { ...from, cases: [], createdAt: '2026-12-05T08:05:00Z' }
  const get = mock({
    ...view,
    status: 'CONFIRMED',
    definition: definitionFor(draft, mainEntry()),
    testSet: set,
    currentExerciseVersion: 3,
    currentTestVersion: 5,
  })
  const result = await exerciseApi.detail('token', 'ex-1', from)
  expect(result.testSet?.testVersion).toBe(2)
  expect(result.currentTestVersion).toBe(5)
  expect(get().path).toBe('/api/exercises/ex-1?exerciseVersion=1&testVersion=2')
  const tests = mock(set)
  await exerciseApi.tests('token', 'ex-1', from)
  expect(tests().path).toBe('/api/exercises/ex-1/tests?exerciseVersion=1&testVersion=2')
  await expect(
    exerciseApi.detail('token', 'ex-1', { ...from, testVersion: 0 }),
  ).rejects.toMatchObject({ code: 'VALIDATION_ERROR' })
  expect(fetch).toHaveBeenCalledTimes(1)
})
it('C05 历史游标原样传递，恢复需要来源、当前指针和确认', async () => {
  const get = mock({ items: [], hasMore: false, nextCursor: null })
  await exerciseApi.history('token', 'ex-1', 'a+b%')
  expect(get().path).toBe('/api/exercises/ex-1/history?limit=10&cursor=a%2Bb%25')
  const from = { exerciseVersion: 1, testVersion: 2 }
  const send = mock(
    {
      exerciseId: 'ex-1',
      restoredFrom: from,
      needsNewSubmission: true,
      exerciseVersion: 4,
      testVersion: 7,
    },
    201,
  )
  await exerciseApi.restore(
    'token',
    'ex-1',
    from,
    { exerciseVersion: 3, testVersion: 6 },
    'restore-01',
  )
  expect(send()).toEqual({
    method: 'POST',
    path: '/api/exercises/ex-1/restore',
    key: 'restore-01',
    body: {
      fromExerciseVersion: 1,
      fromTestVersion: 2,
      baseExerciseVersion: 3,
      baseTestVersion: 6,
      confirmed: true,
    },
  })
})
