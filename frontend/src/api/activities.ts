import { request } from './client'
import { sameContext, type Submission } from './code'
import type { ContextRef, Page, ExerciseDefinition, TestSuggestion } from './types'
import { pendingPost } from '../state/submission'
export type Scope = 'COMPILE' | 'CUSTOM' | 'SAMPLE' | 'ALL' | 'USER_TESTS'
export type Ability = {
  run: boolean
  compile?: boolean
  counterexample?: boolean | { enabled: boolean }
  judge?: boolean
  userTests?: boolean
  trace: boolean
}
type DraftContext = {
  sourceType: 'CUSTOM'
  exerciseId: string
  problemId: null
  problemVersion: null
  testVersion: null
  exerciseVersion: null
  sourceDraftRevision: number
}
export type Task = (ContextRef | DraftContext) & {
  taskId: string
  type: 'RUN' | 'TRACE' | 'TUTOR' | 'EXERCISE_EXTRACT' | 'COUNTEREXAMPLE'
  state: 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'TIMED_OUT' | 'CANCELLED'
  createdAt: string
  submissionId: string | null
  codeHash: string | null
  sourceDraftRevision?: number
  progress?: { stage: string; completed: number; total: number | null }
  error?: { code: string; message: string } | null
  resultRef: { id: string; kind: 'EVIDENCE' | 'TUTOR_REPLY' | 'EXERCISE_EXTRACTION' } | null
}
export type Run = ContextRef & {
  scope: Scope
  executionStatus: string
  verdict: string
  validationBasis: string
  summary: Record<string, number>
  cases: {
    caseId: string
    visibility: string
    inputRef: string | null
    comparisonEligible: boolean
    matched: boolean | null
    expected: unknown
    actual: { executionStatus: string; value: unknown; stderr: string } | null
    expectedSource: string | null
    verificationStatus: string
    verdict: string
  }[]
  diagnostics: {
    line: number | null
    column: number | null
    message: string
    severity: string
    source: string | null
  }[]
  stdout: string
  stderr: string
  durationMs: number
  outputTruncated: boolean
}
type Bound = ContextRef & { submissionId: string; codeHash: string }
export type Manifest = Bound & {
  traceId: string
  inputRef: string
  evidenceId: string
  runnerVersion: string
  status: string
  eventCount: number
  truncated: boolean
  truncationReason: string | null
  executionStatus: string | null
  phaseSemantics: string
}
export interface Frame {
  eventId: number
  traceId: string
  submissionId: string
  inputRef: string
  kind: string
  phase: string
  source: string | null
  line: number | null
  method: string | null
  depth: number
  frameId: string | null
  locals: Record<string, unknown>
  arrays: Record<string, unknown[] | null>
  variableMeta: Record<
    string,
    {
      type: string
      scopeId: string
      truncated: boolean
      totalLength?: number
      capturedLength?: number
    }
  >
  stack: { frameId: string; method: string; line: number | null }[]
  changed: {
    frameId: string
    scopeId: string
    name: string
    changeType: string
    path: number[]
    before: unknown
    after: unknown
  }[]
  returnValue: unknown
  exception: { type: string; message: string; caught: boolean } | null
  truncated: boolean
}
export interface Counterexample {
  found: boolean
  inputRef: string | null
  input: unknown
  expected: unknown
  actual: unknown
  failureVerdict: string | null
  failureSignature: string | null
  confirmations: number
  seed: string
  candidatesTried: number
  stopReason: 'FOUND' | 'EXHAUSTED' | 'BUDGET_REACHED'
  shrink: { beforeSize: number | null; afterSize: number | null; attempts: number; metric: string }
  oracle: unknown
  inputDomain: unknown
}
export type Reference = {
  problemId: string
  problemVersion: number
  language: 'java'
  source: string
  explanation: string
  learningEventId: string
}
export type Evidence = Bound & {
  evidenceId: string
  taskId: string
  runnerVersion: string | null
  toolStatus: string
  verdict: string
  truncated: boolean
  error: { message: string } | null
  data: Run | Manifest | Counterexample | Pick<Run, 'diagnostics'> | null
}
export interface Suggestion {
  baseSubmissionId: string
  baseCodeHash: string
  snippet: string
}
export interface Reply {
  conversationId: string
  submissionId: string
  replyId: string
  deliveryMode: 'MODEL' | 'FACT_FALLBACK'
  content: {
    diagnosis: string
    hintLevel: number
    hintText: string
    evidenceRefs: string[]
    nextAction: { type: string; label: string; targetId?: string }
    suggestedCode?: Suggestion | null
  }
}
export interface Message {
  messageId: string
  role: string
  submissionId: string
  replyId: string | null
  text: string | null
  createdAt: string
}
interface ExtractionState {
  exerciseId: string
  draftRevision: number
  task: Task | null
  latestExtractionId: string | null
}
export function checkExtractionTask(t: Task, exerciseId: string, revision: number) {
  check(
    t.type === 'EXERCISE_EXTRACT' &&
      t.sourceType === 'CUSTOM' &&
      t.exerciseId === exerciseId &&
      t.sourceDraftRevision === revision &&
      t.exerciseVersion === null &&
      t.testVersion === null &&
      t.problemId === null &&
      t.problemVersion === null &&
      t.submissionId === null &&
      t.codeHash === null,
  )
  id(t.taskId)
}
export interface Extraction {
  extractionId: string
  exerciseId: string
  sourceDraftRevision: number
  proposedDefinition: ExerciseDefinition
  fieldSources: { field: string; origin: string; quote: string | null }[]
  ambiguities: { field: string; question: string }[]
  testSuggestions: TestSuggestion[]
  status: 'READY' | 'STALE'
}
export function check(ok: unknown): asserts ok {
  if (!ok) throw new Error('返回的资源、提交或版本不一致，已停止加载。')
}
function id(v: string) {
  check(typeof v === 'string' && /^[a-zA-Z0-9_-]{1,64}$/.test(v))
  return v
}
export function verifySearch(s: Submission, e: Evidence) {
  const d = e.data
  check(s.sourceType === 'CURATED' && d)
  if (e.verdict === 'COMPILE_ERROR') {
    check('diagnostics' in d && !('scope' in d))
    return
  }
  check('found' in d && typeof d.found === 'boolean')
  if (d.found) {
    check(
      d.inputRef &&
        id(d.inputRef) &&
        d.confirmations >= 2 &&
        d.input != null &&
        d.expected != null &&
        d.failureVerdict === e.verdict &&
        ['WRONG_ANSWER', 'TIME_LIMIT', 'RUNTIME_ERROR', 'OUTPUT_LIMIT', 'MEMORY_LIMIT'].includes(
          e.verdict,
        ) &&
        ['FOUND', 'BUDGET_REACHED'].includes(d.stopReason),
    )
  } else
    check(
      e.verdict === 'INCOMPLETE' &&
        d.inputRef === null &&
        d.confirmations === 0 &&
        ['EXHAUSTED', 'BUDGET_REACHED'].includes(d.stopReason),
    )
}
export function context(c: ContextRef) {
  const { sourceType, problemId, exerciseId, problemVersion, exerciseVersion, testVersion } = c
  return { sourceType, problemId, problemVersion, exerciseId, exerciseVersion, testVersion }
}
export function bound(s: Submission, x: Task | Bound) {
  check(
    !(x.sourceType === 'CUSTOM' && x.exerciseVersion === null) &&
      sameContext(s, x) &&
      x.submissionId === s.submissionId &&
      x.codeHash === s.codeHash,
  )
}
export function scopes(s: Submission): Scope[] {
  if (s.entrySpec.mode === 'EXPLAIN_ONLY') return []
  const base: Scope[] = ['COMPILE', 'CUSTOM']
  if (s.sourceType === 'CUSTOM') base.push('USER_TESTS')
  if (s.sourceType === 'CURATED') base.push('SAMPLE', 'ALL')
  return base
}
export const labels = {
  COMPILE: '仅编译',
  CUSTOM: '运行输入',
  SAMPLE: '运行样例',
  ALL: '精选正式测试',
  USER_TESTS: '我的测试',
}
export function verdict(r: Run) {
  if (r.verdict === 'PASSED_TESTS' && r.scope === 'ALL' && r.sourceType === 'CURATED')
    return '通过精选题库的正式测试'
  if (r.verdict === 'PASSED_USER_TESTS' && r.scope === 'USER_TESTS' && r.sourceType === 'CUSTOM')
    return '通过用户提供的测试用例'
  if (r.verdict === 'NOT_APPLICABLE')
    return r.scope === 'COMPILE'
      ? '编译结束'
      : r.scope === 'SAMPLE'
        ? '样例匹配 ' + r.summary.matched + ' / ' + r.summary.comparisonTotal
        : '本次运行结束，未判题'
  if (r.verdict === 'PASSED_TESTS' || r.verdict === 'PASSED_USER_TESTS')
    return '判定与测试范围不符，请核对证据'
  return (
    (
      {
        EXPECTED_MISMATCH: '与所填期望不符，请同时核对题意与用例',
        MEMORY_LIMIT: '内存超限',
        WRONG_ANSWER: '输出不匹配',
        INCOMPLETE: '未完成全部比较',
        TIME_LIMIT: '运行超时',
        COMPILE_ERROR: '编译错误',
        RUNTIME_ERROR: '运行异常',
        OUTPUT_LIMIT: '输出超限',
      } as Record<string, string>
    )[r.verdict] ?? r.verdict
  )
}
function page(cursor?: string) {
  return 'limit=20' + (cursor ? '&cursor=' + encodeURIComponent(cursor) : '')
}
export function activities(token: string, owner: string) {
  const get = <T>(path: string) => request<T>('/api/' + path, {}, token)
  async function post<T>(path: string, body: unknown, expectedStatus = 202) {
    const action = pendingPost(
      'coding-assistant:v1:practice:' + encodeURIComponent(owner) + ':action:' + path,
    )
    const key = await action.key(body)
    const data = await request<T>(
      '/api/' + path,
      {
        method: 'POST',
        body: JSON.stringify(body),
        expectedStatus,
        headers: { 'Idempotency-Key': key },
      },
      token,
    )
    action.complete()
    return data
  }
  return {
    run(s: Submission, scope: Scope, input?: string) {
      check(scopes(s).includes(scope))
      return post<Task>(
        'submissions/' + id(s.submissionId) + '/runs',
        scope === 'CUSTOM' ? { scope, inputRef: id(input ?? '') } : { scope },
      )
    },
    search(s: Submission, enabled: boolean) {
      check(enabled && s.sourceType === 'CURATED')
      return post<Task>('submissions/' + id(s.submissionId) + '/counterexamples', {})
    },
    async reference(s: Submission, confirmed: boolean) {
      check(confirmed && s.sourceType === 'CURATED')
      const v = await post<Reference>(
        'submissions/' + id(s.submissionId) + '/reference-view',
        { confirmed: true },
        200,
      )
      check(
        v.problemId === s.problemId &&
          v.problemVersion === s.problemVersion &&
          v.language === s.language &&
          v.learningEventId &&
          typeof v.source === 'string',
      )
      return v
    },
    trace(s: Submission, input: string) {
      check(scopes(s).length)
      return post<Task>('submissions/' + id(s.submissionId) + '/traces', { inputRef: id(input) })
    },
    task: (key: string) => get<Task>('tasks/' + id(key)),
    tasks: (s: Submission, cursor?: string) =>
      get<Page<Task>>('tasks?submissionId=' + id(s.submissionId) + '&' + page(cursor)),
    cancel: (key: string) =>
      post<{ taskId: string; cancelApplied: boolean; state: string; cleanupState: string }>(
        'tasks/' + id(key) + '/cancel',
        {},
        200,
      ),
    evidence: (key: string) => get<Evidence>('evidence/' + id(key)),
    manifest: (key: string) => get<Manifest>('traces/' + id(key)),
    async events(m: Manifest, after: number) {
      const p = await get<{ items: Frame[]; hasMore: boolean; nextAfterEventId: number }>(
        'traces/' + id(m.traceId) + '/events?afterEventId=' + after + '&limit=50',
      )
      check(
        p.items.every(
          (x, i) =>
            x.traceId === m.traceId &&
            x.inputRef === m.inputRef &&
            x.submissionId === m.submissionId &&
            x.eventId === after + i + 1,
        ) &&
          p.nextAfterEventId === after + p.items.length &&
          p.nextAfterEventId <= m.eventCount &&
          p.hasMore === p.nextAfterEventId < m.eventCount &&
          (!p.hasMore || p.items.length > 0),
      )
      return p
    },
    extract: (key: string, draftRevision: number) =>
      post<Task>('exercises/' + id(key) + '/extractions', { draftRevision }),
    async extractionState(key: string, revision: number) {
      check(Number.isSafeInteger(revision) && revision > 0)
      const state = await get<ExtractionState>(
        'exercises/' + id(key) + '/extractions?draftRevision=' + revision,
      )
      check(state.exerciseId === key && state.draftRevision === revision)
      if (state.task !== null) checkExtractionTask(state.task, key, revision)
      if (state.latestExtractionId !== null) id(state.latestExtractionId)
      return state
    },
    async extraction(key: string, exercise: string, revision: number) {
      const x = await get<Extraction>('extractions/' + id(key))
      check(
        x.extractionId === key &&
          x.exerciseId === exercise &&
          x.sourceDraftRevision === revision &&
          Array.isArray(x.testSuggestions),
      )
      return x
    },
    async conversations(s: Submission, cursor?: string) {
      const q = new URLSearchParams()
      for (const [k, v] of Object.entries(context(s))) if (v !== null) q.set(k, String(v))
      const p = await get<Page<ContextRef & { conversationId: string }>>(
        'tutor/conversations?' + q + '&' + page(cursor),
      )
      check(p.items.every((x) => sameContext(s, x)))
      return p
    },
    async create(s: Submission) {
      const c = await post<ContextRef & { conversationId: string }>(
        'tutor/conversations',
        context(s),
        201,
      )
      check(sameContext(s, c))
      return c
    },
    messages: (key: string, cursor?: string) =>
      get<Page<Message>>('tutor/conversations/' + id(key) + '/messages?' + page(cursor)),
    reply: (key: string) => get<Reply>('tutor/replies/' + id(key)),
    ask: (
      conversationId: string,
      s: Submission,
      text: string,
      hintLevel: number,
      evidenceRefs: string[],
    ) =>
      post<Task>('tutor/messages', {
        conversationId: id(conversationId),
        submissionId: id(s.submissionId),
        text,
        hintLevel,
        evidenceRefs,
      }),
  }
}
export type Api = ReturnType<typeof activities>
