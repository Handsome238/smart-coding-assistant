import { createHash } from 'node:crypto'
import { afterEach, expect, it, vi } from 'vitest'
import { codeApi, freeContext, problemContext, type Submission } from '../src/api/code'
import { definitionFor, freeEntrySpec, mainEntry, methodEntry } from '../src/state/entry'
import { inputValue, pendingPost } from '../src/state/submission'

const source = 'class Main {\n  // 中文\n}\n'
const sub: Submission = {
  ...freeContext,
  source,
  entrySpec: mainEntry(),
  language: 'java',
  codeHash: createHash('sha256').update(source).digest('hex'),
  submissionId: 's-1',
  parentSubmissionId: null,
  createdAt: '2026-12-05T08:00:00Z',
}
const value = { stdin: 'a\nb\n' }
const input = {
  ...freeContext,
  value,
  submissionId: sub.submissionId,
  inputRef: 'in-1',
  origin: 'CUSTOM',
  createdAt: sub.createdAt,
}
function reply(data: unknown, status = 200) {
  return new Response(JSON.stringify({ code: 'OK', message: '成功', data, requestId: 'r' }), {
    status,
  })
}
function mock(...responses: Response[]) {
  const send = vi.fn()
  for (const response of responses) send.mockResolvedValueOnce(response)
  vi.stubGlobal('fetch', send)
  return send
}
afterEach(() => {
  vi.unstubAllGlobals()
  vi.useRealTimers()
})
it('C08 创建快照只发送六个上下文字段、语言、入口、规范化源码和可选来源', async () => {
  const send = mock(reply(sub, 201), reply({ ...sub, parentSubmissionId: 's-0' }, 201))
  const clean = { ...freeContext, source, entrySpec: mainEntry(), language: 'java' }
  const content = {
    ...sub,
    source: 'class Main {\r\n  // 中文\r}\r\n',
    entrySpec: { ...mainEntry(), uiOnly: true },
  }
  await codeApi.submit('token', sub, content, 'key-123456')
  await codeApi.submit('token', sub, sub, 'key-123457', 's-0')
  const [path, init] = send.mock.calls[0]
  expect(path).toBe('/api/submissions')
  expect(init.method).toBe('POST')
  expect(init.headers.get('Authorization')).toBe('Bearer token')
  expect(init.headers.get('Idempotency-Key')).toBe('key-123456')
  expect(JSON.parse(init.body)).toEqual(clean)
  expect(JSON.parse(send.mock.calls[1][1].body)).toEqual({ ...clean, parentSubmissionId: 's-0' })
})
it('C08 不接受错误的状态码、哈希或版本', async () => {
  mock(
    reply(sub),
    reply({ ...sub, source: source.trimEnd() }),
    reply({ ...sub, testVersion: 2 }, 201),
  )
  await expect(codeApi.submit('t', freeContext, sub, 'key-123456')).rejects.toMatchObject({
    code: 'INVALID_RESPONSE',
  })
  await expect(codeApi.submission('t', freeContext, 's-1')).rejects.toMatchObject({
    code: 'INVALID_RESPONSE',
  })
  await expect(codeApi.submit('t', freeContext, sub, 'key-123456')).rejects.toMatchObject({
    code: 'INVALID_RESPONSE',
  })
})
it.each([
  [problemContext('CURATED', 'p-2', 2, 4), 'sourceType=CURATED&problemId=p-2'],
  [problemContext('CUSTOM', 'ex1', 1, 3), 'sourceType=CUSTOM&exerciseId=ex1'],
  [freeContext, 'sourceType=FREE_CODE'],
] as const)('C08 历史列表按来源和资源翻页，详情保留创建时版本 %#', async (ctx, filter) => {
  const old = { ...sub, ...ctx, testVersion: ctx.testVersion ? 1 : null }
  const { source: _, ...summary } = old
  const send = mock(reply({ items: [summary], nextCursor: null, hasMore: false }), reply(old))
  const page = await codeApi.history('t', ctx, 'a+b=')
  expect(page.items).toEqual([summary])
  expect(await codeApi.submission('t', ctx, page.items[0].submissionId)).toEqual(old)
  expect(send.mock.calls[0][0]).toBe('/api/submissions?' + filter + '&limit=10&cursor=a%2Bb%3D')
  expect(send.mock.calls[1][0]).toBe('/api/submissions/s-1')
  for (const [, init] of send.mock.calls) expect(init.body).toBeUndefined()
})
it('C08 保存输入只传 value，读取时核对输入编号、所属提交和完整版本', async () => {
  const send = mock(
    reply(input, 201),
    reply(input),
    reply({ ...input, submissionId: 's-2' }),
    reply({ ...input, testVersion: 4 }),
    reply({ ...input, inputRef: 'in-2' }),
  )
  expect(await codeApi.saveInput('token', sub, value, 'input-1234')).toEqual(input)
  const [path, init] = send.mock.calls[0]
  expect(path).toBe('/api/submissions/s-1/inputs')
  expect(init.method).toBe('POST')
  expect(init.headers.get('Idempotency-Key')).toBe('input-1234')
  expect(JSON.parse(init.body)).toEqual({ value })
  expect(await codeApi.input('token', sub, 'in-1')).toEqual(input)
  expect(send.mock.calls[1][0]).toBe('/api/inputs/in-1')
  expect(send.mock.calls[1][1].body).toBeUndefined()
  for (let i = 0; i < 3; i++)
    await expect(codeApi.input('token', sub, 'in-1')).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
    })
})
it('C08 Main 保留空行，无参方法用空对象，有参方法保留 long 精度并检查题目约束', () => {
  expect(inputValue(sub, ['a\nb\n'])).toEqual(value)
  expect(inputValue(sub, [''])).toEqual({ stdin: '' })
  const entry = methodEntry()
  const method = { ...sub, entrySpec: entry }
  expect(inputValue(method, [])).toEqual({})
  entry.parameters = [
    { name: 'a', type: 'long[]' },
    { name: 'b', type: 'boolean' },
    { name: 'n', type: 'int' },
  ]
  const schema = definitionFor({ title: '', rawStatement: '' }, entry).inputSchema
  schema.properties.n = { type: 'integer', minimum: 0, maximum: 10 }
  expect(inputValue(method, ['["9223372036854775807"]', 'false', '0'], schema)).toEqual({
    a: ['9223372036854775807'],
    b: false,
    n: 0,
  })
  expect(() => inputValue(method, ['[1]', 'true', '1'], schema)).toThrow('long')
  expect(() => inputValue(method, ['[]', 'false', '11'], schema)).toThrow('限制')
  expect(() => inputValue(method, ['[]', '1', '0'], schema)).toThrow('boolean')
})
it('C08 片段、空提交、过大代码或输入不会发起不合规请求', async () => {
  const send = mock()
  const snippet = { ...sub, entrySpec: freeEntrySpec(mainEntry(), true) }
  expect(() => inputValue(snippet, [])).toThrow('片段')
  await expect(codeApi.saveInput('t', snippet, {}, 'test-key')).rejects.toMatchObject({
    code: 'CAPABILITY_UNSUPPORTED',
  })
  await expect(
    codeApi.submit('t', freeContext, { ...sub, source: '' }, 'test-key'),
  ).rejects.toMatchObject({ code: 'VALIDATION_ERROR' })
  await expect(
    codeApi.submit('t', freeContext, { ...sub, source: '中'.repeat(21846) }, 'test-key'),
  ).rejects.toMatchObject({ status: 413 })
  await expect(
    codeApi.saveInput('t', sub, { stdin: '中'.repeat(5462) }, 'test-key'),
  ).rejects.toMatchObject({ status: 413 })
  expect(() => inputValue(sub, ['你好'], undefined, 15)).toThrow('UTF-8')
  expect(send).not.toHaveBeenCalled()
})
it('C08 刷新后同一动作可重试，正文变化、成功或超出 24 小时后用新键', async () => {
  vi.useFakeTimers()
  const cache = new Map<string, string>()
  vi.stubGlobal('localStorage', {
    getItem: (k: string) => cache.get(k),
    setItem: (k: string, v: string) => cache.set(k, v),
    removeItem: (k: string) => cache.delete(k),
  })
  const first = await pendingPost('post').key(value)
  const next = pendingPost('post')
  expect(await next.key(value)).toBe(first)
  const changed = await next.key({ stdin: 'new' })
  expect(changed).not.toBe(first)
  next.complete()
  expect(cache.size).toBe(0)
  const another = await next.key({ stdin: 'new' })
  expect(another).not.toBe(changed)
  vi.advanceTimersByTime(86400000)
  expect(await next.key({ stdin: 'new' })).not.toBe(another)
})
