<script setup lang="ts">
import { watch, computed, onMounted, onBeforeUnmount, ref } from 'vue'
import {
  codeApi,
  fingerprint,
  sameContext,
  type CodeContent,
  type SubmissionSummary,
  type Submission,
} from '../../api/code'
import type { ContextRef, ExerciseDefinition } from '../../api/types'
import { codeError, codeKey, snapshot } from '../../state/codeDraft'
import { signature } from '../../state/entry'
import { submissionIssue, pendingPost } from '../../state/submission'
import StudyPanel from './StudyPanel.vue'
import SubmissionInputs from './SubmissionInputs.vue'

const props = defineProps<{
  ability?: import('../../api/activities').Ability
  patchDraft: (source: string) => Promise<boolean>
  token: string
  owner: string
  ctx: ContextRef
  content: CodeContent
  locked: boolean
  schema?: ExerciseDefinition['inputSchema']
  notes?: string
  allowInput: boolean
  inputLimit: number
}>()
const emit = defineEmits<{ restore: [sub: Submission] }>()
const input = ref<string>()
const selected = ref<Submission>()
const items = ref<SubmissionSummary[]>([])
const next = ref<string | null>(null)
const open = ref(false)
const busy = ref(false)
const error = ref('')
const storeKey = codeKey(props.owner, props.ctx) + ':submission'
const action = pendingPost(storeKey + ':pending')
const parentId = ref<string>()
const matches = computed(
  () =>
    selected.value &&
    sameContext(props.ctx, selected.value) &&
    fingerprint(props.content) === fingerprint(selected.value),
)
// 撤销编辑仍须建立新提交，不能继续沿用上次执行的身份。
const changedSinceSelection = ref(false)
watch(
  () => fingerprint(props.content),
  () => {
    if (selected.value && !matches.value) changedSinceSelection.value = true
  },
  { flush: 'sync' },
)
let alive = true
onBeforeUnmount(() => {
  alive = false
})

function versionLabel(ctx: ContextRef) {
  return ctx.sourceType === 'FREE_CODE'
    ? '自由代码'
    : '题意 v' + (ctx.exerciseVersion ?? ctx.problemVersion) + ' / 测试 v' + ctx.testVersion
}
function setParent(sub: Submission) {
  if (!alive) return
  parentId.value = sub.submissionId
  try {
    // 预览其他历史提交不改变修改来源，刷新重试时请求体保持一致。
    localStorage.setItem(storeKey + ':parent', sub.submissionId)
  } catch {
    /* 无持久存储时只在当前页面记录来源 */
  }
}
function choose(sub: Submission) {
  if (!alive) return
  if (selected.value?.submissionId !== sub.submissionId) input.value = undefined
  changedSinceSelection.value = false
  selected.value = sub
  if (sameContext(sub, props.ctx)) {
    try {
      localStorage.setItem(storeKey, sub.submissionId)
    } catch {
      /* 也可通过历史找回 */
    }
  }
}
async function run(task: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await task()
  } catch (e) {
    error.value = codeError(e)
  } finally {
    busy.value = false
  }
}
async function patch(source: string) {
  const sub = selected.value
  if (!sub || !matches.value || busy.value || props.locked) return
  busy.value = true
  try {
    if (
      !(await props.patchDraft(source)) ||
      !alive ||
      selected.value !== sub ||
      fingerprint(props.content) !== fingerprint({ ...sub, source })
    ) {
      error.value = '草稿未同步或编辑内容已变化，请核对后手动提交。'
      return
    }
    setParent(sub)
  } finally {
    busy.value = false
  }
  await create()
}
function create() {
  if (props.locked || submissionIssue(props.content)) return
  const fixed = snapshot(props.content)
  const parent = parentId.value
  return run(async () => {
    const key = await action.key([fingerprint(fixed), parent])
    if (!alive) return
    const result = await codeApi.submit(props.token, props.ctx, fixed, key, parent)
    action.complete()
    choose(result)
    setParent(result)
    open.value = false
    items.value = []
  })
}
function history(more = false) {
  open.value = true
  return run(async () => {
    const page = await codeApi.history(
      props.token,
      props.ctx,
      more ? (next.value ?? undefined) : undefined,
    )
    items.value = more ? [...items.value, ...page.items] : page.items
    next.value = page.nextCursor
  })
}
function detail(id: string, expectedHash?: string) {
  return run(async () => {
    const sub = await codeApi.submission(props.token, props.ctx, id)
    if (expectedHash && sub.codeHash !== expectedHash)
      throw new Error('提交摘要与源码不匹配，请重新读取。')
    choose(sub)
    open.value = false
  })
}
function restore() {
  const sub = selected.value
  if (!sub || props.locked) return
  const detail =
    props.ctx.sourceType === 'FREE_CODE'
      ? '同时切换到这次提交的入口。'
      : '保留当前题意版本和入口，仅复制源码。'
  if (!window.confirm('用该提交覆盖当前代码草稿？' + detail + '原提交不会修改。')) return
  changedSinceSelection.value = true
  setParent(sub)
  emit('restore', sub)
}
onMounted(() => {
  try {
    parentId.value = localStorage.getItem(storeKey + ':parent') ?? undefined
    const id = localStorage.getItem(storeKey)
    if (id) void detail(id)
  } catch {
    /* 历史查询仍可使用 */
  }
})
</script>
<template>
  <section class="panel card">
    <div class="row">
      <h2>代码提交</h2>
      <div class="actions">
        <button
          class="secondary-button"
          :disabled="busy"
          @click="open ? (open = false) : history()"
        >
          {{ open ? '收起历史' : '提交历史' }}
        </button>
        <button
          class="primary-button"
          :disabled="busy || locked || !!submissionIssue(content)"
          @click="create"
        >
          创建提交
        </button>
      </div>
    </div>
    <p class="hint">{{ submissionIssue(content) || '提交会固定当前代码和入口，不会自动运行。' }}</p>
    <p v-if="error" class="issue" role="alert">{{ error }}</p>
    <p v-if="busy" role="status">正在处理提交…</p>
    <div v-if="open" class="stack">
      <p v-if="!items.length && !busy && !error">暂无历史提交。</p>
      <div v-for="item in items" :key="item.submissionId" class="row history-row">
        <div>
          <b>{{ new Date(item.createdAt).toLocaleString() }}</b>
          <p class="hint">
            {{ versionLabel(item) }} · {{ item.entrySpec.mode }} · {{ item.codeHash.slice(0, 10) }}
          </p>
        </div>
        <button
          class="secondary-button"
          :disabled="busy"
          @click="detail(item.submissionId, item.codeHash)"
        >
          查看提交
        </button>
      </div>
      <button class="plain-button" v-if="next" :disabled="busy" @click="history(true)">
        加载更多提交
      </button>
    </div>
    <div v-if="selected" v-show="!open" class="stack">
      <div class="row">
        <span class="save-state" :class="{ warning: !matches }">{{
          matches ? '与当前编辑一致' : '历史提交 · 与当前代码或版本不同'
        }}</span>
        <button :disabled="locked || busy" class="secondary-button" @click="restore">
          复制到当前草稿
        </button>
      </div>
      <p class="hint">
        {{ versionLabel(selected) }} · {{ new Date(selected.createdAt).toLocaleString()
        }}<br />提交编号 {{ selected.submissionId }}
      </p>
      <details :key="selected.submissionId">
        <summary>查看固定源码与 SHA-256</summary>
        <p class="hint">{{ selected.codeHash }}</p>
        <p v-if="selected.parentSubmissionId" class="hint">
          修改来源 {{ selected.parentSubmissionId }}
        </p>
        <p>
          {{
            selected.entrySpec.mode === 'EXPLAIN_ONLY'
              ? '仅讲解片段'
              : signature(selected.entrySpec)
          }}
        </p>
        <pre>{{ selected.source }}</pre>
      </details>
      <p v-if="selected.entrySpec.mode === 'EXPLAIN_ONLY'" class="hint">
        此提交是讲解片段，不可保存运行输入。
      </p>
      <template v-else-if="allowInput">
        <p v-if="!matches" class="hint">
          只能读取所选提交的历史输入。请为修改后的代码创建新提交，再绑定输入。
        </p>
        <SubmissionInputs
          @input-ready="input = $event"
          :key="selected.submissionId"
          :owner="owner"
          :token="token"
          :sub="selected"
          :schema="schema"
          :allow-write="!!matches && !locked && !busy"
          :notes="notes"
          :limit="inputLimit"
        />
      </template>
      <StudyPanel
        :key="'study-' + selected.submissionId"
        :sub="selected"
        :ability="ability"
        :token="token"
        :owner="owner"
        :input="input"
        :ready="!!matches && !changedSinceSelection && !locked && !busy && !open"
        @patch="patch"
      />
    </div>
  </section>
</template>
