import { effectScope, ref } from 'vue'
import { afterEach, it, expect, vi } from 'vitest'
import { ApiError } from '../src/api/client'
import { codeApi, freeContext, problemContext, type CodeContent } from '../src/api/code'
import { useCodeDraft } from '../src/state/codeDraft'
import { mainEntry } from '../src/state/entry'

const initial = { source: 'template', entrySpec: mainEntry() }
const remote = (source: string, revision: number) => ({
  ...freeContext,
  language: 'java' as const,
  source,
  entrySpec: mainEntry(),
  revision,
  draftKey: 'key',
  updatedAt: '2026-12-01T00:00:00Z',
})
const response = (data: unknown) =>
  new Response(JSON.stringify({ code: 'OK', requestId: 'req', message: '成功', data }))
const scopes: ReturnType<typeof effectScope>[] = []
afterEach(() => {
  scopes.splice(0).forEach((s) => s.stop())
  vi.useRealTimers()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

it.each([
  [freeContext, 'sourceType=FREE_CODE&language=java'],
  [
    problemContext('CUSTOM', 'ex1', 2, 3),
    'sourceType=CUSTOM&exerciseId=ex1&exerciseVersion=2&testVersion=3&language=java',
  ],
  [
    problemContext('CURATED', 'pr1', 1, 4),
    'sourceType=CURATED&problemId=pr1&problemVersion=1&testVersion=4&language=java',
  ],
] as const)('C07 GET 仅传适用上下文 %#', async (ctx, query) => {
  const send = vi.fn().mockResolvedValue(response({ draftKey: 'key', exists: false, revision: 0 }))
  vi.stubGlobal('fetch', send)
  await codeApi.lookup('token', ctx)
  const [path, init] = send.mock.calls[0]
  expect(path).toBe('/api/drafts/lookup?' + query)
  expect(init.body).toBeUndefined()
  expect(init.headers.get('Authorization')).toBe('Bearer token')
})
it('C07 PUT 接受空草稿，六字段含 null 和原修订号', async () => {
  const send = vi.fn().mockResolvedValue(response(remote('', 1)))
  vi.stubGlobal('fetch', send)
  await codeApi.save('token', freeContext, 'key', 0, { ...initial, source: '' })
  const [path, init] = send.mock.calls[0]
  expect(path).toBe('/api/drafts/key')
  expect(init.method).toBe('PUT')
  expect(init.headers.has('Idempotency-Key')).toBe(false)
  expect(JSON.parse(init.body)).toEqual({
    ...freeContext,
    language: 'java',
    entrySpec: mainEntry(),
    source: '',
    baseRevision: 0,
  })
})
function setup() {
  vi.useFakeTimers()
  const scope = effectScope()
  scopes.push(scope)
  const code = ref<CodeContent>({ ...initial })
  const store = new Map()
  vi.stubGlobal('localStorage', {
    getItem: (k: string) => store.get(k),
    setItem: (k: string, v: string) => store.set(k, v),
  })
  const state = scope.run(() =>
    useCodeDraft('owner', freeContext, code, initial, ref('token'), ref(65536)),
  )!
  return { code, state, scope }
}
it('C07 首次无草稿不读取详情，防抖并串行写入最新内容', async () => {
  vi.spyOn(codeApi, 'lookup').mockResolvedValue({ draftKey: 'key', exists: false, revision: 0 })
  const get = vi.spyOn(codeApi, 'draft')
  let finish!: (v: ReturnType<typeof remote>) => void
  const put = vi
    .spyOn(codeApi, 'save')
    .mockImplementationOnce(
      () =>
        new Promise((r) => {
          finish = r
        }),
    )
    .mockResolvedValueOnce(remote('last', 2))
  const { code, state } = setup()
  await vi.advanceTimersByTimeAsync(0)
  expect(get).not.toHaveBeenCalled()
  code.value.source = 'a'
  code.value.source = 'b'
  await vi.advanceTimersByTimeAsync(699)
  expect(put).not.toHaveBeenCalled()
  await vi.advanceTimersByTimeAsync(1)
  code.value.source = 'last'
  await vi.advanceTimersByTimeAsync(950)
  expect(put).toHaveBeenCalledTimes(1)
  finish(remote('b', 1))
  await vi.advanceTimersByTimeAsync(750)
  expect(code.value.source).toBe('last')
  expect(put.mock.calls.map((args) => [args[3], args[4].source])).toEqual([
    [0, 'b'],
    [1, 'last'],
  ])
  expect(state.revision.value).toBe(2)
  expect(state.dirty.value).toBe(false)
})
it('C07 409 先读新修订并保留编辑，明确合并后仍需手动保存', async () => {
  vi.spyOn(codeApi, 'lookup').mockResolvedValue({ draftKey: 'key', exists: true, revision: 1 })
  vi.spyOn(codeApi, 'draft')
    .mockResolvedValueOnce(remote('first', 1))
    .mockResolvedValueOnce(remote('other', 2))
  const put = vi
    .spyOn(codeApi, 'save')
    .mockRejectedValueOnce(new ApiError('冲突', 'VERSION_CONFLICT', 409))
    .mockResolvedValueOnce(remote('merge', 3))
  const { code, state } = setup()
  await vi.advanceTimersByTimeAsync(0)
  expect(code.value.source).toBe('first')
  code.value.source = 'mine'
  await vi.advanceTimersByTimeAsync(1000)
  expect(state.conflict.value?.source).toBe('other')
  expect(code.value.source).toBe('mine')
  state.resolve(true)
  code.value.source = 'merge'
  await vi.advanceTimersByTimeAsync(2000)
  expect(put).toHaveBeenCalledTimes(1)
  await state.save()
  expect(put.mock.calls[1][3]).toBe(2)
})
it('C07 已离开的编辑器忽略迟到的读取结果', async () => {
  vi.spyOn(codeApi, 'lookup').mockResolvedValue({ draftKey: 'key', exists: true, revision: 1 })
  vi.spyOn(codeApi, 'draft').mockResolvedValue(remote('stale', 1))
  const { scope, code } = setup()
  scope.stop()
  await vi.advanceTimersByTimeAsync(100)
  expect(code.value.source).toBe('template')
})

it('C07 只打开新版本再刷新仍能选择复制旧代码，复制模板也会生成新版本自己的草稿', async () => {
  vi.useFakeTimers()
  const store = new Map<string, string>()
  vi.stubGlobal('localStorage', {
    getItem: (k: string) => store.get(k),
    setItem: (k: string, v: string) => store.set(k, v),
  })
  const first = problemContext('CUSTOM', 'ex', 1, 1)
  const second = problemContext('CUSTOM', 'ex', 1, 2)
  const oldDraft = { ...remote('template', 1), ...first, draftKey: 'old' }
  const newDraft = { ...remote('template', 1), ...second, draftKey: 'new' }
  vi.spyOn(codeApi, 'lookup').mockImplementation(async (_, ctx) =>
    ctx.testVersion === 1
      ? { exists: true, draftKey: 'old', revision: 1 }
      : { exists: false, draftKey: 'new', revision: 0 },
  )
  vi.spyOn(codeApi, 'draft').mockResolvedValue(oldDraft)
  const send = vi.spyOn(codeApi, 'save').mockResolvedValue(newDraft)
  async function visit(ctx: typeof first) {
    const scope = effectScope()
    scopes.push(scope)
    const state = scope.run(() =>
      useCodeDraft('owner', ctx, ref({ ...initial }), initial, ref('token'), ref(65536)),
    )!
    await vi.advanceTimersByTimeAsync(1000)
    return { scope, state }
  }
  ;(await visit(first)).scope.stop()
  ;(await visit(second)).scope.stop()
  const { state } = await visit(second)
  expect(state.previous.value).toEqual(first)
  expect(send).not.toHaveBeenCalled()
  state.replaceDraft({ ...initial, source: await state.previousSource(first) })
  await vi.advanceTimersByTimeAsync(1000)
  expect(send).toHaveBeenCalledExactlyOnceWith('token', second, 'new', 0, initial)
  expect(state.revision.value).toBe(1)
})
