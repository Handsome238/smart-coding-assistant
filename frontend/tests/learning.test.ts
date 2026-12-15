import { afterEach, it, expect, vi } from 'vitest'
import { activities, verifySearch, type Evidence, type Counterexample } from '../src/api/activities'
import { profile, mistakes } from '../src/api/learning'
import { freeContext, problemContext, type Submission } from '../src/api/code'
import { mainEntry } from '../src/state/entry'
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

afterEach(() => {
  vi.unstubAllGlobals()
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

const curated = { ...sub, ...problemContext('CURATED', 'p1', 2, 3) }
const custom = { ...sub, ...problemContext('CUSTOM', 'ex', 1, 2) }
it('C12 自由代码、个人练习、未开放策略或未确认均不发送请求', async () => {
  const send = vi.fn()
  vi.stubGlobal('fetch', send)
  for (const s of [sub, custom]) {
    expect(() => api.search(s, true)).toThrow()
    await expect(api.reference(s, true)).rejects.toThrow()
  }
  expect(() => api.search(curated, false)).toThrow()
  await expect(api.reference(curated, false)).rejects.toThrow()
  expect(send).not.toHaveBeenCalled()
})
it('C12 使用服务器默认策略并要求202', async () => {
  const verify = mock({ taskId: 't' }, 202)
  await api.search(curated, true)
  verify('submissions/s1/counterexamples', {})
  mock({}, 200)
  await expect(api.search(curated, true)).rejects.toMatchObject({ code: 'INVALID_RESPONSE' })
})
it('C12 查看参考解仅传显式确认，拒绝错误版本', async () => {
  const reply = {
    problemId: 'p1',
    problemVersion: 2,
    language: 'java',
    source: 'class Main{}',
    explanation: '说明',
    learningEventId: 'l',
  }
  const verify = mock(reply)
  await api.reference(curated, true)
  verify('submissions/s1/reference-view', { confirmed: true })
  mock({ ...reply, problemVersion: 1 })
  await expect(api.reference(curated, true)).rejects.toThrow()
})
it('C12 反例至少重复两次且必须有输入，预算耗尽允许保留已确认案例', () => {
  const d = {
    found: true,
    confirmations: 2,
    stopReason: 'BUDGET_REACHED',
    inputRef: 'i',
    input: {},
    expected: 0,
    failureVerdict: 'WRONG_ANSWER',
  } as Counterexample
  const e = { verdict: 'WRONG_ANSWER', data: d } as Evidence
  expect(() => verifySearch(curated, e)).not.toThrow()
  for (const bad of [{ confirmations: 1 }, { inputRef: null }, { expected: null }])
    expect(() => verifySearch(curated, { ...e, data: { ...d, ...bad } })).toThrow()
})
it('C12 搜索耗尽只能是 INCOMPLETE，编译错误单独展示', () => {
  const e = {
    verdict: 'INCOMPLETE',
    data: { found: false, confirmations: 0, stopReason: 'EXHAUSTED', inputRef: null },
  } as Evidence
  expect(() => verifySearch(curated, e)).not.toThrow()
  expect(() => verifySearch(curated, { ...e, verdict: 'PASSED_TESTS' })).toThrow()
  expect(() =>
    verifySearch(curated, { ...e, verdict: 'COMPILE_ERROR', data: { diagnostics: [] } }),
  ).not.toThrow()
})
it('C12 学习摘要不携带请求体并校验本人', async () => {
  const verify = mock({ learnerId: 'me' })
  await profile('token', 'me')
  verify('learning/profile')
  mock({ learnerId: 'other' })
  await expect(profile('token', 'me')).rejects.toThrow()
})
it('C12 错误卡保持来源和分页游标，编号不可串用', async () => {
  let verify = mock({ items: [custom] })
  await mistakes('token', 'CUSTOM', 'ex', 'a+b')
  verify('learning/mistakes?sourceType=CUSTOM&exerciseId=ex&limit=20&cursor=a%2Bb')
  verify = mock({ items: [curated] })
  await mistakes('token', 'CURATED', 'p1')
  verify('learning/mistakes?sourceType=CURATED&problemId=p1&limit=20')
  mock({ items: [custom] })
  await expect(mistakes('token', 'CURATED', 'p1')).rejects.toThrow()
  await expect(mistakes('token', 'FREE_CODE', 'p1')).rejects.toThrow()
})
