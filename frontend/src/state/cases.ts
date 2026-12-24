import type {
  Capabilities,
  CaseValue,
  ExerciseDefinition,
  JavaType,
  TestCase,
  TestCaseWrite,
  TestSuggestion,
  ValueSchema,
  Versions,
} from '../api/types'
import { parameters, type Entry } from './entry'
import type { StorageLike } from './storage'
export interface CaseRow {
  caseId?: string
  suggestionId?: string | null
  inputs: string[]
  expectedProvided: boolean
  expected: string
  confirmed: boolean
  ignoreNewline: boolean
}
type Limits = Pick<
  Capabilities['limits'],
  'userCases' | 'inputBytes' | 'outputBytes' | 'requestBytes'
>
const text = (v: CaseValue) => (typeof v === 'string' ? v : JSON.stringify(v))
export function rowFor(entry: Entry, c?: TestCase | TestSuggestion): CaseRow {
  return {
    caseId: c && 'caseId' in c ? c.caseId : undefined,
    suggestionId: c?.suggestionId,
    inputs: parameters(entry).map((p) => (c ? text(c.input[p.name]) : '')),
    expectedProvided: c?.expectedProvided ?? false,
    expected: c?.expected != null ? text(c.expected) : '',
    confirmed: c?.verificationStatus === 'USER_CONFIRMED',
    ignoreNewline: c?.comparator.ignoreOneFinalNewline ?? entry.mode === 'JAVA_MAIN',
  }
}

function bounds(value: number, min?: number, max?: number) {
  if ((min !== undefined && value < min) || (max !== undefined && value > max))
    throw new Error('数值或长度超出题目限制')
}
function scalar(value: unknown, type: string, schema: ValueSchema): number | string | boolean {
  if (
    type === 'String' &&
    typeof value === 'string' &&
    schema.type === 'string' &&
    !('pattern' in schema)
  ) {
    bounds([...value].length, schema.minLength, schema.maxLength)
    return value
  }
  if (
    type === 'int' &&
    typeof value === 'number' &&
    Number.isInteger(value) &&
    schema.type === 'integer'
  ) {
    bounds(value, schema.minimum ?? -2147483648, schema.maximum ?? 2147483647)
    return value
  }
  if (type === 'boolean' && typeof value === 'boolean') return value
  if (
    type === 'long' &&
    typeof value === 'string' &&
    /^-?(0|[1-9][0-9]*)$/.test(value) &&
    value.length <= 20
  ) {
    const n = BigInt(value)
    if (n >= -9223372036854775808n && n <= 9223372036854775807n) return value
  }
  throw new Error(
    '请按 ' + type + ' 类型和范围填写' + (type === 'long' ? '，数组中的 long 要用双引号' : ''),
  )
}
export function parseValue(raw: string, type: JavaType, schema: ValueSchema): CaseValue {
  if (schema.type === 'array') {
    let values: unknown
    try {
      values = JSON.parse(raw)
    } catch {
      throw new Error('请填写 JSON 数组，例如 [1,2]')
    }
    if (!Array.isArray(values)) throw new Error('请输入一维数组')
    bounds(values.length, schema.minItems, schema.maxItems)
    return values.map((v) => scalar(v, type.slice(0, -2), schema.items)) as string[] | number[]
  }
  let value: unknown = raw
  if (type === 'int' && /^-?\d+$/.test(raw.trim())) value = Number(raw)
  if (type === 'boolean' && ['true', 'false'].includes(raw.trim())) value = raw.trim() === 'true'
  return scalar(value, type, schema)
}
const bytes = (v: string) => new TextEncoder().encode(v).length
export function caseWrites(
  rows: CaseRow[],
  definition: ExerciseDefinition,
  limits: Limits,
  base: Versions,
  suggestions: TestSuggestion[] = [],
): TestCaseWrite[] {
  if (rows.length > Math.min(limits.userCases, 30)) throw new Error('测试用例数量超过限制。')
  const { entrySpec: entry } = definition
  const main = entry.mode === 'JAVA_MAIN'
  const cases = rows.map((row, i) => {
    let field = '输入'
    try {
      const input = Object.fromEntries(
        parameters(entry).map((p, j) => {
          field = p.name
          return [
            p.name,
            parseValue(row.inputs[j], p.type, definition.inputSchema.properties[p.name]),
          ]
        }),
      )
      field = '输入'
      if (bytes(JSON.stringify(input)) > Math.min(16384, limits.inputBytes))
        throw new Error('输入超过字节上限')
      field = '期望输出'
      const expected = row.expectedProvided
        ? parseValue(
            row.expected,
            entry.returnType === 'void' ? 'String' : entry.returnType,
            definition.outputSchema,
          )
        : null
      if (typeof expected === 'string' && bytes(expected) > Math.min(65536, limits.outputBytes))
        throw new Error('输出超过字节上限')
      if (row.expectedProvided && !row.confirmed) throw new Error('请核对并确认期望值')
      // 已有 caseId 保持不变，来源由服务端根据基线比较并继承。手动编辑不提交建议编号。
      const write: TestCaseWrite = {
        ...(row.caseId ? { caseId: row.caseId } : {}),
        input,
        expectedProvided: row.expectedProvided,
        expected,
        comparator: {
          type: main ? 'EXACT_TEXT' : 'EXACT_JSON',
          ignoreOneFinalNewline: main && row.ignoreNewline,
        },
        userConfirmed: row.expectedProvided && row.confirmed,
      }
      // 只比较解析后的值，忽略数组排版及对象键顺序，保留文本空白和 long 字符串。
      const original =
        !row.caseId &&
        row.suggestionId &&
        suggestions.find((s) => s.suggestionId === row.suggestionId)
      if (
        original &&
        original.expectedProvided === write.expectedProvided &&
        JSON.stringify(original.expected) === JSON.stringify(expected) &&
        Object.keys(original.input).length === Object.keys(input).length &&
        Object.entries(input).every(
          ([name, v]) => JSON.stringify(original.input[name]) === JSON.stringify(v),
        )
      ) {
        write.suggestionId = original.suggestionId
      }
      return write
    } catch (e) {
      throw new Error('用例 ' + (i + 1) + ' · ' + field + '：' + (e as Error).message)
    }
  })
  if (
    bytes(
      JSON.stringify({
        exerciseVersion: base.exerciseVersion,
        baseTestVersion: base.testVersion,
        cases,
      }),
    ) > Math.min(limits.requestBytes, 262144)
  )
    throw new Error('整套请求过大，请减少用例或输入内容。')
  return cases
}

export interface CaseDraft extends Versions {
  editedAt: string
  entry: Entry
  cases: CaseRow[]
}
export const casesPrefix = (owner: string, id: string) =>
  'coding-assistant:v1:practice:' + encodeURIComponent(owner) + ':tests:' + id + ':'
export const caseKey = (prefix: string, base: Versions) =>
  prefix + base.exerciseVersion + ':' + base.testVersion

export function localCases(storage: StorageLike, prefix: string) {
  const drafts: CaseDraft[] = []
  for (let i = 0; i < storage.length; i++) {
    const key = storage.key(i)
    if (!key?.startsWith(prefix)) continue
    try {
      const item = JSON.parse(storage.getItem(key) ?? 'null') as CaseDraft
      if (
        item &&
        caseKey(prefix, item) === key &&
        typeof item.editedAt === 'string' &&
        item.entry &&
        Array.isArray(item.cases) &&
        item.cases.every(
          (r) =>
            Array.isArray(r.inputs) &&
            r.inputs.every((v) => typeof v === 'string') &&
            typeof r.expected === 'string',
        )
      )
        drafts.push(item)
    } catch {
      /* 跳过损坏的单条草稿 */
    }
  }
  return drafts.sort((a, b) => b.editedAt.localeCompare(a.editedAt))
}

export function mergeCases(current: CaseRow[], local: CaseRow[]) {
  // 保留服务端新增项和本地新增项。冲突采用本地字段，需再次确认，无权复用已删除的编号。
  const incoming = new Map(local.filter((c) => c.caseId).map((c) => [c.caseId, c]))
  const ids = new Set(current.map((c) => c.caseId))
  const merged = current.map((c) => incoming.get(c.caseId) ?? c)
  for (const row of local) {
    if (!row.caseId || !ids.has(row.caseId))
      merged.push({ ...row, caseId: undefined, suggestionId: undefined })
  }
  return merged.map((c) => ({ ...c, confirmed: false }))
}
