import { ApiError, request } from './client'
import type {
  Confirmed,
  ExerciseView,
  ExerciseEvent,
  Restored,
  Versions,
  TestSet,
  TestCaseWrite,
  CreateExercise,
  CreatedExercise,
  ExerciseDraft,
  ExerciseStatus,
  ExerciseSummary,
  Page,
} from './types'

export interface ExerciseQuery {
  q?: string
  status?: ExerciseStatus
  cursor?: string
  limit?: number
}

const path = '/api/exercises'
const validId = (id: string) => typeof id === 'string' && /^[A-Za-z0-9_-]{1,64}$/.test(id)

function resource(id: string) {
  if (!validId(id)) throw new ApiError('练习编号不正确。', 'VALIDATION_ERROR', 400)
  return path + '/' + id
}
function versionQuery(v?: Versions) {
  if (!v) return ''
  if (![v.exerciseVersion, v.testVersion].every((n) => Number.isSafeInteger(n) && n > 0))
    throw new ApiError('请选择一对有效的题意和测试版本。', 'VALIDATION_ERROR', 400)
  return '?exerciseVersion=' + v.exerciseVersion + '&testVersion=' + v.testVersion
}

export function sameVersions(a: Versions, b: Versions) {
  return a.exerciseVersion === b.exerciseVersion && a.testVersion === b.testVersion
}

function invalid(message: string): never {
  throw new ApiError(message, 'INVALID_RESPONSE', 200)
}

export const exerciseApi = {
  async detail(token: string, id: string, versions?: Versions) {
    const data = await request<ExerciseView>(resource(id) + versionQuery(versions), {}, token)
    if (
      data.exerciseId !== id ||
      !Number.isSafeInteger(data.draftRevision) ||
      (data.status === 'CONFIRMED'
        ? !data.definition ||
          !data.testSet ||
          !sameVersions(
            data.testSet,
            versions ?? {
              exerciseVersion: data.currentExerciseVersion!,
              testVersion: data.currentTestVersion!,
            },
          )
        : data.status !== 'DRAFT' || versions || data.testSet !== null || data.definition !== null)
    )
      invalid('练习或版本与所选内容不一致，请重新读取。')
    return data
  },

  async saveDraft(token: string, draft: ExerciseDraft, extractionId: string | null = null) {
    const { exerciseId, draftRevision, title, rawStatement, definition } = draft
    const saved = await request<ExerciseDraft>(
      resource(exerciseId) + '/draft',
      {
        method: 'PUT',
        body: JSON.stringify({
          baseDraftRevision: draftRevision,
          title,
          rawStatement,
          definition,
          extractionId,
        }),
      },
      token,
    )
    if (saved.exerciseId !== exerciseId || saved.draftRevision !== draftRevision + 1)
      invalid('草稿修订号异常，请重新读取。')
    return saved
  },

  confirm(
    token: string,
    view: ExerciseView,
    revision: number,
    initialTests: TestCaseWrite[],
    key: string,
  ) {
    return request<Confirmed>(
      resource(view.exerciseId) + '/confirm',
      {
        method: 'POST',
        expectedStatus: 201,
        headers: { 'Idempotency-Key': key },
        body: JSON.stringify({
          baseDraftRevision: revision,
          baseExerciseVersion: view.currentExerciseVersion,
          baseTestVersion: view.currentTestVersion,
          confirmed: true,
          initialTests,
        }),
      },
      token,
    )
  },

  async tests(token: string, id: string, versions?: Versions) {
    const data = await request<TestSet>(resource(id) + '/tests' + versionQuery(versions), {}, token)
    if (!Array.isArray(data.cases) || (versions && !sameVersions(data, versions)))
      invalid('返回的测试集版本不一致。')
    return data
  },

  async saveTests(token: string, id: string, base: Versions, cases: TestCaseWrite[]) {
    const data = await request<TestSet>(
      resource(id) + '/tests',
      {
        method: 'PUT',
        expectedStatus: 201,
        body: JSON.stringify({
          exerciseVersion: base.exerciseVersion,
          baseTestVersion: base.testVersion,
          cases,
        }),
      },
      token,
    )
    if (
      data.exerciseVersion !== base.exerciseVersion ||
      data.testVersion <= base.testVersion ||
      !Array.isArray(data.cases)
    )
      throw new ApiError('保存结果版本异常，请重新核对测试集。', 'INVALID_RESPONSE', 201)
    return data
  },

  history(token: string, id: string, cursor?: string) {
    const params = new URLSearchParams({ limit: '10' })
    if (cursor) params.set('cursor', cursor)
    return request<Page<ExerciseEvent>>(resource(id) + '/history?' + params, {}, token)
  },

  restore(token: string, id: string, from: Versions, current: Versions, key: string) {
    return request<Restored>(
      resource(id) + '/restore',
      {
        method: 'POST',
        expectedStatus: 201,
        headers: { 'Idempotency-Key': key },
        body: JSON.stringify({
          fromExerciseVersion: from.exerciseVersion,
          fromTestVersion: from.testVersion,
          baseExerciseVersion: current.exerciseVersion,
          baseTestVersion: current.testVersion,
          confirmed: true,
        }),
      },
      token,
    )
  },

  async create(
    token: string,
    { title, rawStatement, language, entryMode }: CreateExercise,
    key: string,
  ) {
    const data = await request<CreatedExercise>(
      path,
      {
        method: 'POST',
        expectedStatus: 201,
        headers: { 'Idempotency-Key': key },
        body: JSON.stringify({ title, rawStatement, language, entryMode }),
      },
      token,
    )
    if (
      !validId(data.exerciseId) ||
      data.status !== 'DRAFT' ||
      data.draftRevision !== 1 ||
      data.currentExerciseVersion !== null ||
      data.currentTestVersion !== null ||
      typeof data.createdAt !== 'string'
    ) {
      throw new ApiError('无法核实新建结果，请先查看我的练习。', 'INVALID_RESPONSE', 201)
    }
    return data
  },

  async list(token: string, { q, status, cursor, limit }: ExerciseQuery = {}) {
    const params = new URLSearchParams()
    if (q) params.set('q', q)
    if (status) params.set('status', status)
    if (cursor) params.set('cursor', cursor)
    if (limit !== undefined) params.set('limit', String(limit))
    const page = await request<Page<ExerciseSummary>>(
      params.size ? path + '?' + params : path,
      {},
      token,
    )
    if (
      !Array.isArray(page.items) ||
      page.items.some(
        (item) =>
          !validId(item?.exerciseId) ||
          typeof item.title !== 'string' ||
          !['DRAFT', 'CONFIRMED'].includes(item.status),
      ) ||
      typeof page.hasMore !== 'boolean' ||
      (page.hasMore
        ? typeof page.nextCursor !== 'string' || !page.nextCursor
        : page.nextCursor !== null)
    ) {
      throw new ApiError('无法读取练习列表，请重新查询。', 'INVALID_RESPONSE', 200)
    }
    return page
  },

  async draft(token: string, exerciseId: string) {
    const draft = await request<ExerciseDraft>(resource(exerciseId) + '/draft', {}, token)
    if (
      draft.exerciseId !== exerciseId ||
      !Number.isSafeInteger(draft.draftRevision) ||
      draft.draftRevision < 1 ||
      typeof draft.title !== 'string' ||
      typeof draft.rawStatement !== 'string'
    ) {
      throw new ApiError('无法核实题面和草稿版本，请重新读取。', 'INVALID_RESPONSE', 200)
    }
    return draft
  },
}

export function exerciseError(error: unknown) {
  if (error instanceof ApiError) {
    if (error.status === 401) return '档案已失效，请先备份本机编辑内容，再重新建立匿名档案。'
    if (error.status === 404) return '当前档案无法访问这份练习，请重新查询。'
    if (error.code === 'REQUEST_IN_PROGRESS') return '新建请求正在处理，请稍后重试。'
    return error.message
  }
  return '请求未完成，请稍后重试。'
}
