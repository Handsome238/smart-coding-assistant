<script setup lang="ts">
import { lastPractice } from '../../state/lastPractice'
import { onMounted, computed, ref, watch } from 'vue'
import type { ContextRef, ExerciseDefinition } from '../../api/types'
import { byteCount, freeContext, type CodeContent } from '../../api/code'
import { codeKey, useCodeDraft, codeError, snapshot } from '../../state/codeDraft'
import {
  codeTemplate,
  freeEntrySpec,
  mainEntry,
  entryIssue,
  signature,
  type Entry,
} from '../../state/entry'
import { session, capabilities, connectionState, sessionBusy } from '../../state/session'
import { newDraft, readDraft, saveDraft } from '../../state/storage'
import Submissions from './Submissions.vue'
import CodeEditor from './CodeEditor.vue'
import EntryFields from './EntryFields.vue'

const props = defineProps<{
  ability?: import('../../api/activities').Ability
  title?: string
  context?: ContextRef
  entry?: Entry
  template?: string
  schema?: ExerciseDefinition['inputSchema']
}>()
const ctx = props.context ?? freeContext
const free = ctx.sourceType === 'FREE_CODE'
onMounted(() => {
  if (free) lastPractice.value = { title: '自由代码', to: '/free' }
  else if (ctx.sourceType === 'CUSTOM')
    lastPractice.value = {
      title: props.title ?? '自定义练习',
      to: { path: '/custom/' + ctx.exerciseId, query: { tab: 'code' } },
    }
  else
    lastPractice.value = {
      title: props.title ?? '精选题库',
      to: { path: '/curated', query: { problemId: ctx.problemId, version: ctx.problemVersion } },
    }
})
const owner = session.value?.learnerId ?? 'guest'
const initial = {
  source: props.template ?? newDraft().source,
  entrySpec: props.entry ?? mainEntry(),
}
const model = ref<CodeContent>(snapshot(initial))
const localOK = ref(true)
const localKey = codeKey(owner, ctx)
const notes = ref(newDraft())
const lastEntry = ref<Entry>(mainEntry())
try {
  if (free) {
    notes.value = readDraft(localStorage, owner, 'FREE_CODE')
    lastEntry.value = notes.value.freeEntry ?? mainEntry()
    model.value = {
      source: notes.value.source,
      entrySpec: freeEntrySpec(lastEntry.value, !!notes.value.explainOnly),
    }
  } else model.value.source = localStorage.getItem(localKey) ?? initial.source
} catch {
  localOK.value = false
}
watch(
  [model, () => notes.value.input],
  () => {
    try {
      if (free) {
        const spec = model.value.entrySpec
        if (spec.mode !== 'EXPLAIN_ONLY') lastEntry.value = spec
        localOK.value = saveDraft(localStorage, owner, 'FREE_CODE', {
          ...notes.value,
          source: model.value.source,
          freeEntry: lastEntry.value,
          explainOnly: spec.mode === 'EXPLAIN_ONLY',
        })
      } else {
        localStorage.setItem(localKey, model.value.source)
        localOK.value = true
      }
    } catch {
      localOK.value = false
    }
  },
  { deep: true, flush: 'sync' },
)
const auth = computed(() =>
  connectionState.value === 'connected' &&
  !sessionBusy.value &&
  session.value?.learnerId === owner &&
  capabilities.value?.languages.some((l) => l.id === 'java' && l.enabled)
    ? session.value.accessToken
    : '',
)
const token = computed(() => (capabilities.value?.features.codeDrafts ? auth.value : ''))
const limit = computed(() => capabilities.value?.limits.sourceBytes ?? 65536)
const {
  key,
  revision,
  status,
  dirty,
  loading,
  saving,
  issue,
  conflict,
  error,
  save,
  load,
  resolve,
  previous,
  previousSource,
  replaceDraft,
} = useCodeDraft(owner, ctx, model, initial, token, limit)
const explain = computed(() => model.value.entrySpec.mode === 'EXPLAIN_ONLY')
const freeEntry = computed<Entry>({
  get: () =>
    model.value.entrySpec.mode === 'EXPLAIN_ONLY' ? lastEntry.value : model.value.entrySpec,
  set: (value) => {
    model.value.entrySpec = value
  },
})
function switchExplain(event: Event) {
  const check = event.target as HTMLInputElement
  if (!window.confirm('切换入口将保留代码，仍使用同一份草稿。确定切换？')) {
    check.checked = explain.value
    return
  }
  model.value.entrySpec = freeEntrySpec(freeEntry.value, check.checked)
}
function insertTemplate() {
  const next = free ? codeTemplate(freeEntry.value) : initial.source
  if (
    model.value.source !== next &&
    model.value.source &&
    model.value.source !== newDraft().source &&
    !window.confirm('使用模板覆盖当前编辑内容？')
  )
    return
  model.value.source = next
}
const copying = ref(false)
const copyError = ref('')
async function copyPrevious() {
  const old = previous.value
  if (!old || !token.value || copying.value) return
  copying.value = true
  copyError.value = ''
  try {
    const source = await previousSource(old)
    if (!token.value || saving.value || conflict.value) return
    if (!window.confirm('将旧版本源码复制到当前草稿，替换编辑器内容？入口与版本保持当前设置。'))
      return
    replaceDraft({ source, entrySpec: initial.entrySpec })
    previous.value = undefined
  } catch (e) {
    copyError.value = codeError(e)
  } finally {
    copying.value = false
  }
}
async function patchDraft(source: string) {
  if (!token.value || !key.value || loading.value || saving.value || conflict.value) return false
  model.value.source = source
  await save()
  return !dirty.value && !error.value && !conflict.value && model.value.source === source
}
function restore(sub: CodeContent) {
  replaceDraft({
    entrySpec: free ? sub.entrySpec : initial.entrySpec,
    source: sub.source,
  })
}
</script>
<template>
  <div :class="free ? 'split' : 'stack'">
    <section v-if="free" class="panel card">
      <h2>Java 入口设置</h2>
      <label class="check"
        ><input type="checkbox" :checked="explain" @change="switchExplain" />只讲解代码片段</label
      >
      <div v-if="explain" class="entry-note">
        <strong>片段讲解</strong>
        <p>可以保存片段和创建提交。此模式不接收输入，不能运行或回放。</p>
      </div>
      <template v-else>
        <EntryFields v-model="freeEntry" confirm-switch />
        <button
          class="secondary-button"
          :disabled="!!entryIssue(freeEntry)"
          @click="insertTemplate"
        >
          使用入口模板
        </button>
        <label
          >输入笔记 · 仅本机<textarea
            id="program-input"
            v-model="notes.input"
            rows="4"
            placeholder="记录示例数据，创建提交后再绑定输入"
          />
        </label>
      </template>
      <p class="hint">同一档案的 Java 代码共用一份自由草稿。切换入口不会自动替换源码。</p>
    </section>
    <div class="stack">
      <section class="panel">
        <div class="panel-heading">
          <h2>{{ explain ? '代码片段' : model.entrySpec.className + '.java' }}</h2>
          <span class="file-label">{{ byteCount(model.source) }} / {{ limit }} B</span>
        </div>
        <CodeEditor v-model="model.source" />
        <div class="editor-toolbar draft-tools">
          <span role="status">{{ status }}</span>
          <div class="actions">
            <button v-if="!free" class="plain-button" @click="insertTemplate">重置模板</button>
            <button
              v-if="token"
              class="secondary-button"
              :disabled="loading || saving || !!conflict || !!issue || (!dirty && !!key)"
              @click="key ? save() : load()"
            >
              {{ !key && error ? '重试读取' : '保存草稿' }}
            </button>
          </div>
        </div>
        <p v-if="!token" class="toolbar-note">
          {{ auth ? '服务端暂未开放代码草稿。' : '连接匿名档案后可使用服务端草稿和提交历史。' }}
        </p>
        <p v-if="!localOK" class="issue">本机存储不可用，请及时备份源码。</p>
        <p v-if="issue || error" class="issue" role="alert">{{ issue || error }}</p>
      </section>
      <section v-if="conflict" class="panel card conflict" role="alert">
        <h2>代码版本冲突</h2>
        <p>
          本机基于修订 {{ revision }}，服务器已更新到修订 {{ conflict.revision }}。自动保存已暂停。
        </p>
        <div class="pair">
          <div>
            <b>本机 · {{ model.entrySpec.mode }}</b>
            <pre>{{ model.source }}</pre>
          </div>
          <div>
            <b>服务器 · {{ conflict.entrySpec.mode }}</b>
            <pre v-if="conflict.entrySpec.mode !== 'EXPLAIN_ONLY'">{{
              signature(conflict.entrySpec)
            }}</pre>
            <pre>{{ conflict.source }}</pre>
          </div>
        </div>
        <div class="actions">
          <button class="secondary-button" @click="resolve(false)">采用服务器代码</button
          ><button class="secondary-button" @click="resolve(true)">保留本机，手动合并后保存</button>
        </div>
      </section>
      <template v-if="previous && token && key && !loading && !conflict">
        <button class="plain-button" :disabled="copying || saving" @click="copyPrevious">
          从题意 v{{ previous.exerciseVersion ?? previous.problemVersion }} / 测试 v{{
            previous.testVersion
          }}
          复制草稿
        </button>
        <p v-if="copyError" class="issue">{{ copyError }}</p>
      </template>
      <Submissions
        :ability="ability"
        :patch-draft="patchDraft"
        v-if="auth && capabilities?.features.submissions"
        :token="auth"
        :owner="owner"
        :ctx="ctx"
        :content="model"
        :locked="loading || saving || !!conflict || !!issue"
        :allow-input="!!capabilities.features.submissionInputs"
        :input-limit="capabilities.limits.inputBytes"
        :notes="free ? notes.input : undefined"
        :schema="schema"
        @restore="restore"
      />
    </div>
  </div>
</template>
<style scoped>
.draft-tools {
  flex-wrap: wrap;
  padding-bottom: 12px;
}
.stack {
  min-width: 0;
}
</style>
