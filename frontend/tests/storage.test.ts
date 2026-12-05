import { describe, expect, it } from 'vitest'
import {
  clearOwnerDrafts,
  draftKey,
  newDraft,
  readDraft,
  readSession,
  saveDraft,
  sessionKey,
  type StorageLike,
} from '../src/state/storage'

class MemoryStorage implements StorageLike {
  values = new Map<string, string>()
  get length() {
    return this.values.size
  }
  getItem(key: string) {
    return this.values.get(key) ?? null
  }
  setItem(key: string, value: string) {
    this.values.set(key, value)
  }
  removeItem(key: string) {
    this.values.delete(key)
  }
  key(index: number) {
    return [...this.values.keys()][index] ?? null
  }
}

describe('本机草稿隔离与恢复', () => {
  it('按档案和三个入口独立保存；包括用户清空后的代码', () => {
    const storage = new MemoryStorage()
    saveDraft(storage, 'learner-a', 'CUSTOM', { ...newDraft(), source: '' })
    saveDraft(storage, 'learner-a', 'FREE_CODE', { ...newDraft(), source: 'free code' })
    saveDraft(storage, 'learner-b', 'CUSTOM', { ...newDraft(), source: 'private code' })
    expect(readDraft(storage, 'learner-a', 'CUSTOM').source).toBe('')
    expect(readDraft(storage, 'learner-a', 'FREE_CODE').source).toBe('free code')
    expect(readDraft(storage, 'learner-b', 'CUSTOM').source).toBe('private code')
    expect(readDraft(storage, 'guest', 'CUSTOM').source).toBe(newDraft().source)
  })
  it('退出只清除当前档案，不清除其他档案和访客的草稿', () => {
    const storage = new MemoryStorage()
    for (const owner of ['learner-a', 'learner-b', 'guest'])
      saveDraft(storage, owner, 'CUSTOM', { ...newDraft(), title: owner })
    clearOwnerDrafts(storage, 'learner-a')
    expect(readDraft(storage, 'learner-a', 'CUSTOM').title).toBe('')
    expect(readDraft(storage, 'learner-b', 'CUSTOM').title).toBe('learner-b')
    expect(readDraft(storage, 'guest', 'CUSTOM').title).toBe('guest')
  })
  it('损坏的存储不会阻止工作台编辑，也不会把错误类型作为代码加载', () => {
    const storage = new MemoryStorage()
    storage.setItem(draftKey('guest', 'CUSTOM'), '{broken')
    expect(readDraft(storage, 'guest', 'CUSTOM')).toEqual(newDraft())
    storage.setItem(draftKey('guest', 'CUSTOM'), JSON.stringify({ ...newDraft(), source: {} }))
    expect(readDraft(storage, 'guest', 'CUSTOM')).toEqual(newDraft())
    storage.setItem(sessionKey, JSON.stringify({ accessToken: 'token' }))
    expect(readSession(storage)).toBeNull()
  })
  it('容量不足时明确报告保存失败', () => {
    const storage = new MemoryStorage()
    storage.setItem = () => {
      throw new Error('quota')
    }
    expect(saveDraft(storage, 'guest', 'CUSTOM', newDraft())).toBe(false)
  })
})
