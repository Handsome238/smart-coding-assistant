import { expect, it, vi, afterEach } from 'vitest'
import { problemApi, searchProblems } from '../src/api/problems'
import { freeEntrySpec, mainEntry, methodEntry, codeTemplate } from '../src/state/entry'
afterEach(() => vi.unstubAllGlobals())
const response = (data: unknown) =>
  new Response(JSON.stringify({ code: 'OK', message: 'success', requestId: 'p1', data }))
it('C06 题库筛选、游标和空列表符合 3.4', async () => {
  const page = { items: [], nextCursor: null, hasMore: false }
  const send = vi.fn().mockResolvedValue(response(page))
  vi.stubGlobal('fetch', send)
  expect(
    await problemApi.list('token', {
      language: 'java',
      difficulty: 'CORE',
      topicId: 'two-pointer',
      limit: 10,
      cursor: 'a+b',
    }),
  ).toEqual(page)
  const [path, init] = send.mock.calls[0]
  expect(path).toBe(
    '/api/problems?language=java&difficulty=CORE&topicId=two-pointer&cursor=a%2Bb&limit=10',
  )
  expect(init.headers.get('Authorization')).toBe('Bearer token')
  expect(init.body).toBeUndefined()
})
it('C06 精选详情指定版本和语言，拒绝自动升级', async () => {
  const data = {
    sourceType: 'CURATED',
    language: 'java',
    version: 2,
    id: 'sample',
    testVersion: 3,
    entrySpec: mainEntry(),
    template: 'public class Main {}',
  }
  const send = vi.fn().mockResolvedValueOnce(response(data)).mockResolvedValueOnce(response(data))
  vi.stubGlobal('fetch', send)
  await problemApi.detail('token', 'sample', 2)
  expect(send.mock.calls[0][0]).toBe('/api/problems/sample?language=java&version=2')
  await expect(problemApi.detail('token', 'sample', 1)).rejects.toMatchObject({
    code: 'INVALID_RESPONSE',
  })
})
it('C06 三种自由代码入口，片段清空执行字段', () => {
  const method = methodEntry()
  method.parameters.push({ name: 'nums', type: 'int[]' })
  expect(codeTemplate(method)).toContain('public static int solve(int[] nums)')
  expect(freeEntrySpec(method, true)).toEqual({
    mode: 'EXPLAIN_ONLY',
    className: null,
    methodName: null,
    parameters: [],
    returnType: null,
  })
  expect(freeEntrySpec(mainEntry(), false).mode).toBe('JAVA_MAIN')
  expect(freeEntrySpec(method, false).mode).toBe('JAVA_METHOD')
})

it('C06 中文名称按完整标签匹配，跳过无匹配页，沿用语言、难度和游标', async () => {
  const item = { id: 'P019', topics: ['动态规划', '背包'] }
  const send = vi
    .fn()
    .mockResolvedValueOnce(
      response({ items: [{ id: 'P001', topics: ['完全背包'] }], hasMore: true, nextCursor: 'a+b' }),
    )
    .mockResolvedValueOnce(response({ items: [item], hasMore: true, nextCursor: 'next' }))
    .mockResolvedValueOnce(
      response({ items: [{ id: 'P025', topics: ['字符串'] }], hasMore: false, nextCursor: null }),
    )
  vi.stubGlobal('fetch', send)
  const filter = { language: 'java', difficulty: 'ADVANCED', topic: ' 背包 ' } as const
  const page = await searchProblems('token', filter)
  expect(page).toEqual({ items: [item], hasMore: true, nextCursor: 'next' })
  expect(await searchProblems('token', filter, page.nextCursor!)).toEqual({
    items: [],
    hasMore: false,
    nextCursor: null,
  })
  expect(send.mock.calls.map(([url]) => url)).toEqual([
    '/api/problems?language=java&difficulty=ADVANCED&limit=100',
    '/api/problems?language=java&difficulty=ADVANCED&cursor=a%2Bb&limit=100',
    '/api/problems?language=java&difficulty=ADVANCED&cursor=next&limit=100',
  ])
})
it('C06 编号和空条件仍用服务端分页，禁止把中文当作 topicId 发送', async () => {
  const page = { items: [], hasMore: false, nextCursor: null }
  const send = vi.fn().mockImplementation(() => Promise.resolve(response(page)))
  vi.stubGlobal('fetch', send)
  await searchProblems('token', { topic: ' BFS ' })
  await searchProblems('token', { topic: '  ' }, 'a+b')
  await expect(problemApi.list('token', { topicId: '数组' })).rejects.toMatchObject({
    code: 'VALIDATION_ERROR',
  })
  expect(send.mock.calls.map(([url]) => url)).toEqual([
    '/api/problems?topicId=BFS&limit=10',
    '/api/problems?cursor=a%2Bb&limit=10',
  ])
})
it('C06 跳过空页时拒绝缺少或重复的题库游标', async () => {
  for (const nextCursor of [null, 'same']) {
    const send = vi.fn().mockResolvedValue(response({ items: [], hasMore: true, nextCursor }))
    vi.stubGlobal('fetch', send)
    await expect(searchProblems('token', { topic: '数组' }, 'same')).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
    })
    expect(send).toHaveBeenCalledTimes(1)
  }
})
