import type { TestSuggestion } from '../src/api/types'
import { it, expect, vi, afterEach } from 'vitest'
import {
  caseKey,
  casesPrefix,
  caseWrites,
  mergeCases,
  rowFor,
  parseValue,
  localCases,
} from '../src/state/cases'
import { definitionFor, mainEntry, methodEntry } from '../src/state/entry'
import { exerciseApi } from '../src/api/exercises'
import { clearOwnerDrafts } from '../src/state/storage'
const raw = { title: '整数', rawStatement: '求和' }
const limits = { userCases: 30, inputBytes: 16384, outputBytes: 65536, requestBytes: 262144 }
const base = { exerciseVersion: 1, testVersion: 2 }
const main = definitionFor(raw, mainEntry())
afterEach(() => vi.unstubAllGlobals())

it('C04 观察用例和用户确认的空文本期望不同', () => {
  const r = rowFor(main.entrySpec)
  r.inputs = ['a\n']
  expect(caseWrites([r], main, limits, base)[0]).toEqual({
    input: { stdin: 'a\n' },
    expectedProvided: false,
    expected: null,
    userConfirmed: false,
    comparator: { type: 'EXACT_TEXT', ignoreOneFinalNewline: true },
  })
  r.expectedProvided = true
  expect(() => caseWrites([r], main, limits, base)).toThrow('确认')
  r.confirmed = true
  expect(caseWrites([r], main, limits, base)[0].expected).toBe('')
})
it('C04 long 保持精度并校验类型和边界，输出零可比较', () => {
  const entry = methodEntry()
  entry.parameters = [
    { name: 'a', type: 'long[]' },
    { name: 'flag', type: 'boolean' },
  ]
  const definition = definitionFor(raw, entry)
  const r = {
    ...rowFor(entry),
    caseId: 'c-1',
    inputs: ['["9223372036854775807"]', 'false'],
    expectedProvided: true,
    expected: '0',
    confirmed: true,
    suggestionId: 'old',
  }
  expect(caseWrites([r], definition, limits, base)[0]).toEqual({
    caseId: 'c-1',
    input: { a: ['9223372036854775807'], flag: false },
    expectedProvided: true,
    expected: 0,
    userConfirmed: true,
    comparator: { type: 'EXACT_JSON', ignoreOneFinalNewline: false },
  })
  r.inputs[0] = '[123]'
  expect(() => caseWrites([r], definition, limits, base)).toThrow('long')
  r.inputs[0] = '["9223372036854775808"]'
  expect(() => caseWrites([r], definition, limits, base)).toThrow('long')
  expect(() => parseValue('2147483648', 'int', { type: 'integer' })).toThrow()
  expect(() =>
    parseValue('[1,2]', 'int[]', { type: 'array', maxItems: 1, items: { type: 'integer' } }),
  ).toThrow()
})
it('C04 校验条数、字节与整套请求上限', () => {
  const r = rowFor(main.entrySpec)
  expect(() => caseWrites(Array(31).fill(r), main, limits, base)).toThrow('数量')
  expect(() => caseWrites([r], main, { ...limits, requestBytes: 20 }, base)).toThrow('整套')
  r.inputs = ['字'.repeat(6000)]
  expect(() => caseWrites([r], main, limits, base)).toThrow('输入')
})
it('C04 只传完整新集合和两个基线，PUT 201，空集可保存', async () => {
  const send = vi.fn().mockResolvedValue(
    new Response(
      JSON.stringify({
        code: 'OK',
        message: '成功',
        requestId: 'req',
        data: { ...base, testVersion: 3, cases: [] },
      }),
      { status: 201 },
    ),
  )
  vi.stubGlobal('fetch', send)
  await exerciseApi.saveTests('token', 'ex-1', base, [])
  const [path, init] = send.mock.calls[0]
  expect(path).toBe('/api/exercises/ex-1/tests')
  expect(init.method).toBe('PUT')
  expect(init.headers.has('Idempotency-Key')).toBe(false)
  expect(JSON.parse(init.body)).toEqual({ exerciseVersion: 1, baseTestVersion: 2, cases: [] })
})
it('C04 合并保留双方新增项并重置确认，删除的 ID 不能复用', () => {
  const c = { ...rowFor(main.entrySpec), caseId: 'a', confirmed: true }
  const merged = mergeCases(
    [c, { ...c, caseId: 'b' }],
    [
      { ...c, inputs: ['x'] },
      { ...c, caseId: 'removed' },
    ],
  )
  expect(merged.map((x) => x.caseId)).toEqual(['a', 'b', undefined])
  expect(merged[0].inputs).toEqual(['x'])
  expect(merged.every((x) => !x.confirmed)).toBe(true)
})
it('C04 测试草稿按用户、题号和版本隔离，退出仅清除当前档案', () => {
  const values = new Map<string, string>()
  const storage = {
    get length() {
      return values.size
    },
    key: (i: number) => [...values.keys()][i] ?? null,
    getItem: (k: string) => values.get(k) ?? null,
    setItem: (k: string, v: string) => values.set(k, v),
    removeItem: (k: string) => values.delete(k),
  }
  for (const owner of ['a', 'b'])
    for (const testVersion of [1, 2]) {
      const snapshot = {
        ...base,
        testVersion,
        entry: main.entrySpec,
        cases: [rowFor(main.entrySpec)],
        editedAt: '2026-12-05T08:05:00Z',
      }
      values.set(caseKey(casesPrefix(owner, 'x'), snapshot), JSON.stringify(snapshot))
    }
  expect(localCases(storage, casesPrefix('a', 'x'))).toHaveLength(2)
  expect(localCases(storage, casesPrefix('a', 'y'))).toHaveLength(0)
  clearOwnerDrafts(storage, 'a')
  expect(localCases(storage, casesPrefix('a', 'x'))).toHaveLength(0)
  expect(localCases(storage, casesPrefix('b', 'x'))).toHaveLength(2)
})

const suggestion: TestSuggestion = {
  suggestionId: 'sug1',
  input: { stdin: 'a\n' },
  expectedProvided: true,
  expected: 'a\n',
  expectedSource: 'MODEL_SUGGESTED',
  verificationStatus: 'UNVERIFIED',
  comparisonEligible: false,
  comparator: { type: 'EXACT_TEXT', ignoreOneFinalNewline: true },
}
it('E-18 显式确认后才写入建议编号，禁止回传服务端判定字段', () => {
  const row = rowFor(main.entrySpec, suggestion)
  const write = () => caseWrites([row], main, limits, base, [suggestion])[0]
  expect(() => write()).toThrow('确认')
  row.confirmed = true
  expect(write()).toEqual({
    suggestionId: 'sug1',
    input: suggestion.input,
    expectedProvided: true,
    expected: 'a\n',
    userConfirmed: true,
    comparator: suggestion.comparator,
  })
  row.inputs[0] = 'a'
  expect(write()).not.toHaveProperty('suggestionId')
  row.inputs[0] = 'a\n'
  row.expected = 'changed'
  expect(write()).not.toHaveProperty('suggestionId')
  row.expectedProvided = false
  expect(write()).not.toHaveProperty('suggestionId')
})
it('E-18 无期望的建议只作观察，缺少同版快照不能转发编号', () => {
  const item = { ...suggestion, expectedProvided: false, expected: null, expectedSource: null }
  const row = rowFor(main.entrySpec, item)
  expect(caseWrites([row], main, limits, base, [item])[0]).toMatchObject({
    suggestionId: 'sug1',
    expected: null,
    userConfirmed: false,
  })
  expect(caseWrites([row], main, limits, base, [])[0]).not.toHaveProperty('suggestionId')
})
it('E-18 数组排版和参数键顺序不改变来源，long 保持十进制字符串', () => {
  const entry = methodEntry()
  entry.parameters = [
    { name: 'a', type: 'long[]' },
    { name: 'b', type: 'int' },
  ]
  const definition = definitionFor(raw, entry)
  const item: TestSuggestion = {
    ...suggestion,
    input: { b: 0, a: ['9223372036854775807'] },
    expected: 0,
    comparator: { type: 'EXACT_JSON', ignoreOneFinalNewline: false },
  }
  const row = rowFor(entry, item)
  row.confirmed = true
  row.inputs[0] = '[ "9223372036854775807" ]'
  expect(caseWrites([row], definition, limits, base, [item])[0]).toMatchObject({
    suggestionId: 'sug1',
    input: item.input,
    expected: 0,
  })
  row.inputs[0] = '["9223372036854775806"]'
  expect(caseWrites([row], definition, limits, base, [item])[0]).not.toHaveProperty('suggestionId')
})
