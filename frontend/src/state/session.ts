import { ref } from 'vue'
import { ApiError, sessionApi } from '../api/client'
import type { Capabilities, StoredSession } from '../api/types'
import { clearOwnerDrafts, clientKey, pendingKey, readSession, sessionKey } from './storage'

// 浏览器限制存储时仍可在本页使用；持久化失败会明确提示。
function initialSession() {
  try {
    return readSession(localStorage)
  } catch {
    return null
  }
}
export const session = ref<StoredSession | null>(initialSession())
export const capabilities = ref<Capabilities | null>(null)
export const sessionBusy = ref(false)
export const connectionMessage = ref('')
export const connectionState = ref<'offline' | 'connected' | 'checking'>('offline')
let requestGeneration = 0

function persist(value: StoredSession) {
  try {
    localStorage.setItem(sessionKey, JSON.stringify(value))
  } catch {
    connectionMessage.value = '浏览器未允许保存凭证；当前会话仅在本页有效。'
  }
}

function forgetCurrent() {
  const owner = session.value?.learnerId
  try {
    localStorage.removeItem(sessionKey)
    localStorage.removeItem(pendingKey)
    if (owner) clearOwnerDrafts(localStorage, owner)
  } catch {
    /* 本页身份仍立即清空。 */
  }
  session.value = null
  capabilities.value = null
  connectionState.value = 'offline'
}

export async function refreshSession() {
  if (!session.value) return
  const generation = ++requestGeneration
  const token = session.value.accessToken
  connectionState.value = 'checking'
  try {
    const current = await sessionApi.current(token)
    const actual = await sessionApi.capabilities(token)
    if (generation !== requestGeneration || session.value?.accessToken !== token) return
    session.value = { ...current, accessToken: token }
    capabilities.value = actual
    connectionState.value = 'connected'
    connectionMessage.value = ''
    persist(session.value)
  } catch (error) {
    if (generation !== requestGeneration) return
    connectionState.value = 'offline'
    capabilities.value = null
    if (error instanceof ApiError && error.status === 401) forgetCurrent()
    connectionMessage.value = error instanceof Error ? error.message : '连接失败，请重试。'
  }
}

export async function createSession(displayName: string) {
  if (sessionBusy.value) return
  sessionBusy.value = true
  connectionMessage.value = ''
  const generation = ++requestGeneration
  try {
    let clientId: string = crypto.randomUUID()
    let idempotencyKey: string = crypto.randomUUID()
    try {
      clientId = localStorage.getItem(clientKey) || clientId
      localStorage.setItem(clientKey, clientId)
      const raw = localStorage.getItem(pendingKey)
      const pending = raw ? (JSON.parse(raw) as { displayName: string; key: string }) : null
      if (pending?.displayName === displayName && typeof pending.key === 'string')
        idempotencyKey = pending.key
      localStorage.setItem(pendingKey, JSON.stringify({ displayName, key: idempotencyKey }))
    } catch {
      /* 无持久存储时本次仍携合法随机标识。 */
    }
    const created = await sessionApi.create(displayName, clientId, idempotencyKey)
    if (generation !== requestGeneration) return
    session.value = created
    persist(created)
    try {
      localStorage.removeItem(pendingKey)
    } catch {
      /* 可继续使用当前会话。 */
    }
    await refreshSession()
  } catch (error) {
    if (generation === requestGeneration)
      connectionMessage.value = error instanceof Error ? error.message : '会话创建失败。'
  } finally {
    sessionBusy.value = false
  }
}

export async function logout() {
  if (sessionBusy.value) return
  const token = session.value?.accessToken
  ++requestGeneration
  sessionBusy.value = true
  try {
    if (token) await sessionApi.revoke(token)
    connectionMessage.value = '已退出，本机凭证和该档案的本机草稿已清除。'
  } catch (error) {
    connectionMessage.value =
      error instanceof ApiError && error.status === 401
        ? '会话已失效，本机凭证和该档案的本机草稿已清除。'
        : '本机凭证和该档案的本机草稿已清除；暂未确认服务端退出结果。'
  } finally {
    forgetCurrent()
    sessionBusy.value = false
  }
}
