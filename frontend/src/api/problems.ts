import { ApiError, request } from './client'
import type { Page, ExerciseDefinition, CaseValue } from './types'

export type Difficulty = 'BASIC' | 'CORE' | 'ADVANCED'
export interface ProblemQuery {
  language?: 'java'
  difficulty?: Difficulty
  topicId?: string
  limit?: number
  cursor?: string
}
export interface ProblemFilter extends Pick<ProblemQuery, 'language' | 'difficulty'> {
  topic?: string
}
export interface ProblemSummary {
  id: string
  version: number
  title: string
  difficulty: Difficulty
  topics: string[]
  languages: string[]
  capabilities: {
    run: boolean
    judge: boolean
    counterexample: boolean
    trace: boolean
    prediction: boolean
  }
}
export interface ProblemDetail
  extends
    Omit<ProblemSummary, 'languages'>,
    Pick<ExerciseDefinition, 'statement' | 'entrySpec' | 'inputSchema' | 'outputSchema'> {
  sourceType: 'CURATED'
  language: 'java'
  testVersion: number
  constraintsText: string[]
  examples: { input: Record<string, CaseValue>; expected: CaseValue }[]
  template: string
}
const validId = (id: string) => /^[A-Za-z0-9_-]{1,64}$/.test(id)
export const problemApi = {
  async list(token: string, filter: ProblemQuery = {}) {
    const query = new URLSearchParams()
    if (filter.language) query.set('language', filter.language)
    if (filter.difficulty) query.set('difficulty', filter.difficulty)
    if (filter.topicId) {
      if (!validId(filter.topicId))
        throw new ApiError(
          '知识点编号应为 1–64 位字母、数字、下划线或连字符。',
          'VALIDATION_ERROR',
          400,
        )
      query.set('topicId', filter.topicId)
    }
    if (filter.cursor) query.set('cursor', filter.cursor)
    if (filter.limit) query.set('limit', String(filter.limit))
    return request<Page<ProblemSummary>>(
      '/api/problems' + (query.size ? '?' + query : ''),
      {},
      token,
    )
  },
  async detail(token: string, id: string, version?: number) {
    if (!validId(id) || (version !== undefined && (!Number.isSafeInteger(version) || version < 1)))
      throw new ApiError('无效的题号或版本。', 'VALIDATION_ERROR', 400)
    const query = new URLSearchParams({ language: 'java' })
    if (version !== undefined) query.set('version', String(version))
    const data = await request<ProblemDetail>('/api/problems/' + id + '?' + query, {}, token)
    if (
      data.id !== id ||
      data.language !== 'java' ||
      data.sourceType !== 'CURATED' ||
      (version !== undefined && data.version !== version) ||
      !Number.isSafeInteger(data.testVersion) ||
      data.testVersion < 1 ||
      typeof data.template !== 'string' ||
      !data.entrySpec
    )
      throw new ApiError('题目、语言或版本不一致，请重新选择。', 'INVALID_RESPONSE', 200)
    return data
  },
}

// §3.4 的 topicId 只接受编号。预览题库的 topics 也可能直接给出中文名称。
export async function searchProblems(
  token: string,
  filter: ProblemFilter,
  cursor?: string,
): Promise<Page<ProblemSummary>> {
  const { topic, ...criteria } = filter
  const name = topic?.trim()
  if (!name || validId(name)) {
    return problemApi.list(token, { ...criteria, topicId: name, cursor, limit: 10 })
  }
  // 只拉题目摘要，保留服务端的语言、难度和顺序。中间页没有匹配时继续找。
  const seen = new Set<string>()
  if (cursor) seen.add(cursor)
  while (true) {
    const page = await problemApi.list(token, { ...criteria, cursor, limit: 100 })
    const items = page.items.filter((item) => item.topics.includes(name))
    if (!page.hasMore) return { items, hasMore: false, nextCursor: null }
    if (!page.nextCursor || seen.has(page.nextCursor))
      throw new ApiError('题库分页信息异常，请重新筛选。', 'INVALID_RESPONSE', 200)
    if (items.length) return { ...page, items }
    cursor = page.nextCursor
    seen.add(cursor)
  }
}
