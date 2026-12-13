import { computed, ref, watch, onScopeDispose, type Ref } from 'vue'
import { ApiError } from '../api/client'
import {
  codeApi,
  byteCount,
  fingerprint,
  normalize,
  sameResource,
  sameContext,
  type CodeContent,
  type CodeDraft,
} from '../api/code'
import type { ContextRef } from '../api/types'
import { entryIssue } from './entry'

export const ownerKey = (owner: string) =>
  'coding-assistant:v1:practice:' + encodeURIComponent(owner) + ':'
export const codeKey = (owner: string, ctx: ContextRef) =>
  ownerKey(owner) +
  [
    'code',
    ctx.sourceType,
    ctx.problemId ?? ctx.exerciseId ?? '',
    ctx.problemVersion ?? ctx.exerciseVersion ?? '',
    ctx.testVersion ?? '',
    'java',
  ].join(':')
export function snapshot(content: CodeContent): CodeContent {
  return {
    source: normalize(content.source),
    entrySpec: JSON.parse(JSON.stringify(content.entrySpec)),
  }
}
export function codeIssue(value: CodeContent, max = 65536) {
  if (byteCount(normalize(value.source)) > Math.min(65536, max))
    return '代码超出 UTF-8 字节上限，请缩短后保存。'
  return value.entrySpec.mode === 'EXPLAIN_ONLY' ? '' : entryIssue(value.entrySpec)
}
export function codeError(e: unknown) {
  if (e instanceof ApiError) {
    if (e.status === 401) return '档案已失效，请保留本机代码并重新连接。'
    if (e.status === 404) return '当前档案找不到该记录，请重新查询。'
    if (e.status === 429) return '请求较多，请稍后重试。'
  }
  return e instanceof Error ? e.message : '暂时无法访问服务。'
}

interface LocalSync {
  revision: number
  pending: boolean
  manual: boolean
}
function cached<T>(key: string): T | undefined {
  try {
    return JSON.parse(localStorage.getItem(key) ?? 'null') ?? undefined
  } catch {
    return undefined
  }
}

// 一个实例只对应一个用户和一个完整上下文；换题或换版本时由工作台重新挂载。
export function useCodeDraft(
  owner: string,
  ctx: ContextRef,
  content: Ref<CodeContent>,
  initial: CodeContent,
  token: Ref<string>,
  limit: Ref<number>,
) {
  const storageKey = codeKey(owner, ctx) + ':sync'
  const recentKey =
    ownerKey(owner) + 'recent:' + ctx.sourceType + ':' + (ctx.exerciseId ?? ctx.problemId)
  const local = cached<LocalSync>(storageKey)
  const recent = cached<ContextRef>(recentKey)
  const previous = ref<ContextRef | undefined>(
    recent && sameResource(ctx, recent) && !sameContext(ctx, recent) ? recent : undefined,
  )
  const revision = ref(local?.revision ?? 0)
  const key = ref('')
  const dirty = ref(local?.pending ?? fingerprint(content.value) !== fingerprint(initial))
  const manual = ref(local?.manual ?? false)
  const loading = ref(false)
  const saving = ref(false)
  const error = ref('')
  const conflict = ref<CodeDraft>()
  const issue = computed(() => codeIssue(content.value, limit.value))
  let timer: ReturnType<typeof setTimeout> | undefined
  let applying = false
  let alive = true
  let generation = 0
  const status = computed(() => {
    if (!token.value) return '仅保存到本机'
    if (loading.value) return '正在读取代码草稿…'
    if (conflict.value) return '代码版本冲突'
    if (saving.value) return '正在保存代码…'
    if (manual.value) return '合并后请点击保存草稿'
    if (error.value || issue.value) return '草稿尚未同步'
    if (dirty.value) return '有待保存的修改'
    return revision.value ? '服务端草稿 · 修订 ' + revision.value : '尚未建立服务端草稿'
  })
  function remember() {
    if (!alive) return
    try {
      localStorage.setItem(
        storageKey,
        JSON.stringify({ revision: revision.value, pending: dirty.value, manual: manual.value }),
      )
      // 打开空白的新版本并刷新时，仍保留上次有代码的版本供用户复制。
      if (ctx.sourceType !== 'FREE_CODE' && (dirty.value || revision.value > 0))
        localStorage.setItem(recentKey, JSON.stringify(ctx))
    } catch {
      /* 本机源码是否可写由编辑器单独提示。 */
    }
  }
  function apply(data: CodeDraft) {
    applying = true
    content.value = snapshot(data)
    applying = false
    revision.value = data.revision
    conflict.value = undefined
    dirty.value = manual.value = false
    error.value = ''
    remember()
  }
  function schedule() {
    clearTimeout(timer)
    if (
      !alive ||
      !token.value ||
      !key.value ||
      loading.value ||
      saving.value ||
      !dirty.value ||
      conflict.value ||
      manual.value ||
      issue.value ||
      error.value
    )
      return
    timer = setTimeout(() => void save(), 700)
  }
  watch(
    () => fingerprint(content.value),
    () => {
      if (applying) return
      dirty.value = true
      remember()
      schedule()
    },
    { flush: 'sync' },
  )

  async function load() {
    if (!token.value || saving.value) return
    const ticket = ++generation
    clearTimeout(timer)
    loading.value = true
    error.value = ''
    key.value = ''
    const auth = token.value
    try {
      const found = await codeApi.lookup(auth, ctx)
      if (ticket !== generation) return
      const remote = found.exists ? await codeApi.draft(auth, ctx, found.draftKey) : null
      if (ticket !== generation) return
      key.value = found.draftKey
      if (remote) {
        if (!dirty.value || fingerprint(remote) === fingerprint(content.value)) apply(remote)
        else if (remote.revision !== revision.value) conflict.value = remote
      } else {
        revision.value = 0
        if (fingerprint(content.value) !== fingerprint(initial)) dirty.value = true
      }
      remember()
    } catch (e) {
      if (ticket === generation) error.value = codeError(e)
    } finally {
      if (ticket === generation) {
        loading.value = false
        schedule()
      }
    }
  }

  async function save() {
    clearTimeout(timer)
    if (
      !token.value ||
      !key.value ||
      saving.value ||
      loading.value ||
      conflict.value ||
      !dirty.value ||
      issue.value
    )
      return
    const ticket = generation
    const auth = token.value
    const sent = snapshot(content.value)
    saving.value = true
    error.value = ''
    try {
      const result = await codeApi.save(auth, ctx, key.value, revision.value, sent)
      if (ticket !== generation) return
      // 编辑器可能在 PUT 飞行期间已改变。只更新基线，不把响应写回编辑器。
      revision.value = result.revision
      dirty.value = fingerprint(content.value) !== fingerprint(sent)
      manual.value = false
      remember()
    } catch (e) {
      if (ticket !== generation) return
      if (e instanceof ApiError && e.code === 'VERSION_CONFLICT') {
        try {
          const remote = await codeApi.draft(auth, ctx, key.value)
          if (ticket !== generation) return
          if (fingerprint(remote) === fingerprint(content.value)) apply(remote)
          else conflict.value = remote
        } catch (readError) {
          if (ticket === generation) {
            key.value = ''
            error.value = codeError(readError)
          }
        }
      } else error.value = codeError(e)
    } finally {
      if (ticket === generation) {
        saving.value = false
        schedule()
      }
    }
  }
  // 复制的内容可能与模板相同，首次也要建立独立的草稿。
  function replaceDraft(value: CodeContent) {
    content.value = snapshot(value)
    if (!revision.value) dirty.value = true
    remember()
    if (dirty.value) void save()
  }
  async function previousSource(old: ContextRef) {
    const oldKey = codeKey(owner, old)
    const state = cached<LocalSync>(oldKey + ':sync')
    // 旧版本有尚未同步的编辑时保留本机修改，否则读取服务器最新内容。
    if (!state || state.pending) {
      try {
        const source = localStorage.getItem(oldKey)
        if (source !== null) return source
      } catch {
        /* 仍可读取服务端草稿 */
      }
    }
    const auth = token.value
    const found = await codeApi.lookup(auth, old)
    if (!found.exists) throw new Error('上次打开的版本没有代码草稿。')
    return (await codeApi.draft(auth, old, found.draftKey)).source
  }
  function resolve(keepLocal: boolean) {
    const remote = conflict.value
    if (!remote) return
    if (!keepLocal) {
      apply(remote)
      return
    }
    revision.value = remote.revision
    manual.value = true
    conflict.value = undefined
    remember()
  }
  watch(
    token,
    (value) => {
      generation++
      key.value = ''
      loading.value = saving.value = false
      conflict.value = undefined
      if (value) void load()
    },
    { immediate: true },
  )
  onScopeDispose(() => {
    if (timer && dirty.value && !manual.value && !error.value) void save()
    alive = false
    generation++
    clearTimeout(timer)
  })
  return {
    key,
    revision,
    status,
    dirty,
    conflict,
    error,
    loading,
    saving,
    issue,
    previous,
    previousSource,
    replaceDraft,
    save,
    load,
    resolve,
  }
}
