import { request } from './client'
import type { ContextRef, SourceType, Page } from './types'
type RecordBase = ContextRef & { submissionId: string }
export type Mistake = RecordBase & {
  cardId: string
  errorTag: string
  evidenceRefs: string[]
  createdAt: string
  status: 'OPEN' | 'RESOLVED' | 'USER_CASES_MATCHED'
}
export interface Profile {
  learnerId: string
  ruleVersion: string
  recentActivities: (RecordBase & {
    activityType: 'RUN' | 'TUTOR'
    occurredAt: string
    taskId: string
  })[]
  recentCompletions: (RecordBase & {
    completionMode: 'NOT_COMPLETED' | 'ASSISTED' | 'INDEPENDENT' | 'AFTER_REFERENCE'
    maxHintLevel: number
    validationBasis: string
    updatedAt: string
  })[]
}
export async function profile(token: string, owner: string) {
  const data = await request<Profile>('/api/learning/profile', {}, token)
  if (data.learnerId !== owner) throw new Error('档案不一致，请重新连接。')
  return data
}
export async function mistakes(
  token: string,
  type: SourceType | '',
  resource: string,
  cursor?: string,
) {
  const q = new URLSearchParams()
  if (type) q.set('sourceType', type)
  if (resource) {
    if ((type !== 'CUSTOM' && type !== 'CURATED') || !/^[a-zA-Z0-9_-]{1,64}$/.test(resource))
      throw new Error('请检查题目来源与编号。')
    q.set(type === 'CUSTOM' ? 'exerciseId' : 'problemId', resource)
  }
  q.set('limit', '20')
  if (cursor) q.set('cursor', cursor)
  const result = await request<Page<Mistake>>('/api/learning/mistakes?' + q, {}, token)
  if (
    result.items.some(
      (x) =>
        (type && x.sourceType !== type) || (resource && (x.exerciseId ?? x.problemId) !== resource),
    )
  )
    throw new Error('记录来源与筛选不符。')
  return result
}
