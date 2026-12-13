import { ApiError, request } from './client'
import type { CaseValue, ContextRef, ExerciseDefinition, Page } from './types'

export type CodeEntry =
  | ExerciseDefinition['entrySpec']
  | {
      mode: 'EXPLAIN_ONLY'
      className: null
      methodName: null
      parameters: never[]
      returnType: null
    }
export interface CodeContent {
  source: string
  entrySpec: CodeEntry
}
export interface Lookup {
  draftKey: string
  exists: boolean
  revision: number
}
export type CodeDraft = CodeContent &
  ContextRef & { language: 'java'; draftKey: string; revision: number; updatedAt: string }
export type SubmissionSummary = ContextRef & {
  submissionId: string
  codeHash: string
  entrySpec: CodeEntry
  language: 'java'
  parentSubmissionId: string | null
  createdAt: string
  latestTaskId?: string | null
}
export type Submission = SubmissionSummary & { source: string }
export type InputValue = Record<string, CaseValue>
export type InputRecord = ContextRef & {
  submissionId: string
  inputRef: string
  value: InputValue
  origin: 'CUSTOM' | 'SAMPLE' | 'USER_CASE' | 'COUNTEREXAMPLE'
  createdAt: string
}
export const freeContext: ContextRef = {
  sourceType: 'FREE_CODE',
  problemId: null,
  problemVersion: null,
  exerciseId: null,
  exerciseVersion: null,
  testVersion: null,
}

export function problemContext(
  type: 'CUSTOM' | 'CURATED',
  id: string,
  version: number,
  testVersion: number,
): ContextRef {
  return type === 'CUSTOM'
    ? {
        sourceType: type,
        problemId: null,
        problemVersion: null,
        exerciseId: id,
        exerciseVersion: version,
        testVersion,
      }
    : {
        sourceType: type,
        problemId: id,
        problemVersion: version,
        exerciseId: null,
        exerciseVersion: null,
        testVersion,
      }
}
const fields = [
  'sourceType',
  'problemId',
  'problemVersion',
  'exerciseId',
  'exerciseVersion',
  'testVersion',
] as const
const validId = (id: string) => typeof id === 'string' && /^[a-zA-Z0-9_-]{1,64}$/.test(id)
function segment(id: string) {
  if (!validId(id)) throw new ApiError('资源编号格式错误。', 'VALIDATION_ERROR', 400)
  return id
}
function check(ok: unknown, status = 200): asserts ok {
  if (!ok)
    throw new ApiError('返回内容与所选代码或版本不符，请重新读取。', 'INVALID_RESPONSE', status)
}
export function sameContext(a: ContextRef, b: ContextRef) {
  return fields.every((k) => a[k] === b[k])
}
export function sameResource(a: ContextRef, b: ContextRef) {
  return (
    a.sourceType === b.sourceType && a.problemId === b.problemId && a.exerciseId === b.exerciseId
  )
}
export function normalize(source: string) {
  return source.replace(/\r\n?/g, '\n')
}
export function byteCount(text: string) {
  return new TextEncoder().encode(text).length
}
export function fingerprint(c: CodeContent) {
  const e = c.entrySpec
  return JSON.stringify([
    normalize(c.source),
    e.mode,
    e.className,
    e.methodName,
    e.parameters.map((p) => [p.name, p.type]),
    e.returnType,
  ])
}
function codeBody(ctx: ContextRef, content: CodeContent, submit = false) {
  const source = normalize(content.source)
  if (submit && !source.length)
    throw new ApiError('空代码可以存草稿，不能创建提交。', 'VALIDATION_ERROR', 400)
  if (byteCount(source) > 65536)
    throw new ApiError('代码不能超过 64 KiB。', 'PAYLOAD_TOO_LARGE', 413)
  if (ctx.sourceType !== 'FREE_CODE' && content.entrySpec.mode === 'EXPLAIN_ONLY')
    throw new ApiError('仅自由代码允许片段。', 'CAPABILITY_UNSUPPORTED', 409)
  const { mode, className, methodName, parameters, returnType } = content.entrySpec
  return {
    ...Object.fromEntries(fields.map((k) => [k, ctx[k]])),
    language: 'java',
    entrySpec: {
      mode,
      className,
      methodName,
      parameters: parameters.map(({ name, type }) => ({ name, type })),
      returnType,
    },
    source,
  }
}
function checkDraft(data: CodeDraft, ctx: ContextRef, key: string) {
  check(
    data.draftKey === key &&
      sameContext(data, ctx) &&
      data.language === 'java' &&
      typeof data.source === 'string' &&
      data.entrySpec &&
      Number.isSafeInteger(data.revision) &&
      data.revision > 0,
  )
}
async function verifySubmission(data: Submission, status: number) {
  check(
    validId(data.submissionId) &&
      data.language === 'java' &&
      data.entrySpec &&
      typeof data.source === 'string' &&
      data.source === normalize(data.source),
    status,
  )
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(data.source))
  const hash = Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, '0')).join('')
  check(hash === data.codeHash, status)
}
function matchesInput(data: InputRecord, sub: Submission) {
  return (
    validId(data.inputRef) &&
    data.submissionId === sub.submissionId &&
    sameContext(data, sub) &&
    ['CUSTOM', 'SAMPLE', 'USER_CASE', 'COUNTEREXAMPLE'].includes(data.origin) &&
    data.value !== null &&
    typeof data.value === 'object' &&
    !Array.isArray(data.value)
  )
}
function post<T>(path: string, token: string, key: string, body: unknown) {
  return request<T>(
    path,
    {
      method: 'POST',
      headers: { 'Idempotency-Key': key },
      body: JSON.stringify(body),
      expectedStatus: 201,
    },
    token,
  )
}
export const codeApi = {
  async lookup(token: string, ctx: ContextRef) {
    const q = new URLSearchParams()
    for (const k of fields) if (ctx[k] !== null) q.set(k, String(ctx[k]))
    q.set('language', 'java')
    const data = await request<Lookup>('/api/drafts/lookup?' + q, {}, token)
    check(
      validId(data.draftKey) &&
        Number.isSafeInteger(data.revision) &&
        data.revision >= 0 &&
        data.exists === data.revision > 0,
    )
    return data
  },
  async draft(token: string, ctx: ContextRef, key: string) {
    const data = await request<CodeDraft>('/api/drafts/' + segment(key), {}, token)
    checkDraft(data, ctx, key)
    return data
  },
  async save(
    token: string,
    ctx: ContextRef,
    key: string,
    baseRevision: number,
    content: CodeContent,
  ) {
    const data = await request<CodeDraft>(
      '/api/drafts/' + segment(key),
      {
        method: 'PUT',
        body: JSON.stringify({ ...codeBody(ctx, content), baseRevision }),
      },
      token,
    )
    checkDraft(data, ctx, key)
    check(data.revision === baseRevision + 1 && fingerprint(data) === fingerprint(content))
    return data
  },
  async submit(
    token: string,
    ctx: ContextRef,
    content: CodeContent,
    key: string,
    parentSubmissionId?: string,
  ) {
    const body = {
      ...codeBody(ctx, content, true),
      ...(parentSubmissionId ? { parentSubmissionId: segment(parentSubmissionId) } : {}),
    }
    const data = await post<Submission>('/api/submissions', token, key, body)
    await verifySubmission(data, 201)
    check(
      sameContext(ctx, data) &&
        fingerprint(data) === fingerprint(content) &&
        data.parentSubmissionId === (parentSubmissionId ?? null),
      201,
    )
    return data
  },
  async history(token: string, ctx: ContextRef, cursor?: string) {
    const q = new URLSearchParams({ sourceType: ctx.sourceType })
    if (ctx.problemId) q.set('problemId', ctx.problemId)
    if (ctx.exerciseId) q.set('exerciseId', ctx.exerciseId)
    q.set('limit', '10')
    if (cursor) q.set('cursor', cursor)
    const data = await request<Page<SubmissionSummary>>('/api/submissions?' + q, {}, token)
    check(
      Array.isArray(data.items) &&
        data.items.every((item) => validId(item.submissionId) && sameResource(ctx, item)) &&
        data.hasMore === !!data.nextCursor,
    )
    return data
  },
  async submission(token: string, ctx: ContextRef, id: string) {
    const data = await request<Submission>('/api/submissions/' + segment(id), {}, token)
    check(data.submissionId === id && sameResource(data, ctx))
    await verifySubmission(data, 200)
    return data
  },
  async saveInput(token: string, sub: Submission, value: InputValue, key: string) {
    if (sub.entrySpec.mode === 'EXPLAIN_ONLY')
      throw new ApiError('片段无法绑定执行输入。', 'CAPABILITY_UNSUPPORTED', 409)
    if (byteCount(JSON.stringify(value)) > 16384)
      throw new ApiError('输入不能超过 16 KiB。', 'PAYLOAD_TOO_LARGE', 413)
    const data = await post<InputRecord>(
      '/api/submissions/' + segment(sub.submissionId) + '/inputs',
      token,
      key,
      { value },
    )
    check(
      matchesInput(data, sub) &&
        data.origin === 'CUSTOM' &&
        Object.keys(value).length === Object.keys(data.value).length &&
        Object.entries(value).every(
          ([name, v]) => JSON.stringify(v) === JSON.stringify(data.value[name]),
        ),
      201,
    )
    return data
  },
  async input(token: string, sub: Submission, ref: string) {
    const data = await request<InputRecord>('/api/inputs/' + segment(ref), {}, token)
    check(data.inputRef === ref && matchesInput(data, sub))
    return data
  },
}
