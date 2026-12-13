import {
  byteCount,
  normalize,
  type CodeContent,
  type InputValue,
  type Submission,
} from '../api/code'
import type { ExerciseDefinition } from '../api/types'
import { definitionFor, parameters } from './entry'
import { parseValue } from './cases'

export function inputValue(
  sub: Submission,
  raw: string[],
  schema?: ExerciseDefinition['inputSchema'],
  limit = 16384,
): InputValue {
  const spec = sub.entrySpec
  if (spec.mode === 'EXPLAIN_ONLY') throw new Error('代码片段不能保存执行输入。')
  const properties = (schema ?? definitionFor({ title: '', rawStatement: '' }, spec).inputSchema)
    .properties
  const args = parameters(spec)
  if (raw.length !== args.length) throw new Error('输入与当前提交的参数数量不一致。')
  const value = Object.fromEntries(
    args.map(({ name, type }, i) => {
      try {
        return [name, parseValue(raw[i], type, properties[name])]
      } catch (e) {
        throw new Error(name + '：' + (e as Error).message)
      }
    }),
  )
  if (byteCount(JSON.stringify(value)) > Math.min(16384, limit))
    throw new Error('输入超出 UTF-8 大小限制。')
  return value
}
export function submissionIssue(content: CodeContent) {
  return normalize(content.source).length ? '' : '空代码可以存草稿，不能创建提交。'
}

// 持久化请求摘要与键，响应丢失时即使刷新页面也能重试同一次动作。成功后释放键。
export function pendingPost(storageKey: string) {
  let pending: { digest: string; key: string; time: number } | undefined
  return {
    async key(payload: unknown) {
      const bytes = new TextEncoder().encode(JSON.stringify(payload))
      const digest = Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256', bytes))).join(
        '-',
      )
      if (!pending) {
        try {
          pending = JSON.parse(localStorage.getItem(storageKey) ?? 'null')
        } catch {
          /* 仍可在本页重试 */
        }
      }
      if (
        !pending ||
        pending.digest !== digest ||
        typeof pending.key !== 'string' ||
        Date.now() - pending.time >= 86400000
      ) {
        pending = { digest, key: crypto.randomUUID(), time: Date.now() }
        try {
          localStorage.setItem(storageKey, JSON.stringify(pending))
        } catch {
          /* 仍可在本页重试 */
        }
      }
      return pending.key
    },
    complete() {
      try {
        if (localStorage.getItem(storageKey) === JSON.stringify(pending))
          localStorage.removeItem(storageKey)
      } catch {
        /* 服务端已受理 */
      }
      pending = undefined
    },
  }
}
