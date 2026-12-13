import { expect, it, vi, afterEach } from 'vitest'
import { problemApi } from '../src/api/problems'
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
