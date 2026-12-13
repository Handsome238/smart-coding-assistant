import { exerciseApi } from '../api/exercises'
import type { Capabilities, CreateExercise } from '../api/types'
import type { LocalDraft } from './storage'

export function exerciseBody(draft: LocalDraft): CreateExercise {
  return {
    title: draft.title,
    rawStatement: draft.statement,
    language: 'java',
    entryMode: draft.entryMode === 'JAVA_METHOD' ? 'JAVA_METHOD' : 'JAVA_MAIN',
  }
}

export function creationIssue(
  body: CreateExercise,
  limits: Pick<Capabilities['limits'], 'statementChars' | 'requestBytes'>,
) {
  if (!body.title.trim() || !body.rawStatement.trim()) return '请填写练习标题和题目要求。'
  if ([...body.title].length > 100) return '练习标题最多 100 字。'
  const max = Math.min(20000, limits.statementChars)
  if ([...body.rawStatement].length > max) return '题目要求最多 ' + max + ' 字。'
  if (new TextEncoder().encode(JSON.stringify(body)).length > Math.min(262144, limits.requestBytes))
    return '请求超过服务端大小限制，请缩短题面。'
  return ''
}

// 把原请求与键一起保存在当前档案的本机草稿里，响应丢失或刷新后仍可原样重试。
export async function createPersonalExercise(token: string, draft: LocalDraft) {
  const payload = exerciseBody(draft)
  const body = JSON.stringify(payload)
  if (draft.creation?.body !== body || !/^[A-Za-z0-9-]{8,64}$/.test(draft.creation.key)) {
    draft.creation = { key: crypto.randomUUID(), body }
  }
  const action = draft.creation
  if (!action.exerciseId) {
    const result = await exerciseApi.create(token, payload, action.key)
    action.exerciseId = result.exerciseId
  }
  return action.exerciseId
}
