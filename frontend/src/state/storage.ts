import type { CreateExercise, SourceType, StoredSession } from '../api/types'

export interface StorageLike {
  readonly length: number
  getItem(key: string): string | null
  setItem(key: string, value: string): void
  removeItem(key: string): void
  key(index: number): string | null
}
export interface LocalDraft {
  source: string
  title: string
  statement: string
  input: string
  expected: string
  freeEntry?: import('./entry').Entry
  explainOnly?: boolean
  entryMode?: CreateExercise['entryMode']
  creation?: { key: string; body: string; exerciseId?: string }
}
export const exerciseModeKey = (owner: string, id: string) =>
  'coding-assistant:v1:practice:' + encodeURIComponent(owner) + ':entry:' + id
const prefix = 'coding-assistant:v1:'
export const sessionKey = `${prefix}session`
export const clientKey = `${prefix}client`
export const pendingKey = `${prefix}pending-session`

export const defaultCode =
  'public class Main {\n    public static void main(String[] args) {\n        // 在这里编写 Java 代码\n    }\n}\n'
export const newDraft = (): LocalDraft => ({
  source: defaultCode,
  title: '',
  statement: '',
  input: '',
  expected: '',
})
export const draftKey = (owner: string, sourceType: SourceType) =>
  `${prefix}draft:${encodeURIComponent(owner)}:${sourceType}`

export function readDraft(storage: StorageLike, owner: string, sourceType: SourceType): LocalDraft {
  try {
    const raw = storage.getItem(draftKey(owner, sourceType))
    if (!raw) return newDraft()
    const value = JSON.parse(raw) as LocalDraft
    if (
      ['source', 'title', 'statement', 'input', 'expected'].every(
        (key) => typeof value?.[key as keyof LocalDraft] === 'string',
      )
    )
      return value
  } catch {
    /* 损坏的或不可访问的本机存储不阻止编辑。 */
  }
  return newDraft()
}

export function saveDraft(
  storage: StorageLike,
  owner: string,
  sourceType: SourceType,
  draft: LocalDraft,
): boolean {
  try {
    storage.setItem(draftKey(owner, sourceType), JSON.stringify(draft))
    return true
  } catch {
    return false
  }
}

export function clearOwnerDrafts(storage: StorageLike, owner: string): void {
  const practice = prefix + 'practice:' + encodeURIComponent(owner) + ':'
  for (let i = storage.length - 1; i >= 0; i--) {
    const key = storage.key(i)
    if (key?.startsWith(practice)) storage.removeItem(key)
  }
  for (const sourceType of ['CURATED', 'CUSTOM', 'FREE_CODE'] as const)
    storage.removeItem(draftKey(owner, sourceType))
}

export function readSession(storage: StorageLike): StoredSession | null {
  try {
    const raw = storage.getItem(sessionKey)
    if (!raw) return null
    const value = JSON.parse(raw) as StoredSession
    return ['sessionId', 'learnerId', 'displayName', 'expiresAt', 'accessToken'].every(
      (key) =>
        typeof value?.[key as keyof StoredSession] === 'string' &&
        value[key as keyof StoredSession].length > 0,
    )
      ? value
      : null
  } catch {
    return null
  }
}
