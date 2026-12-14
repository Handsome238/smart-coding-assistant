<script setup lang="ts">
import { ref, computed, watch } from 'vue'
import { postAction } from '../../state/postAction'
import { definitionFor, emptyEntry, entryIssue, writableCase } from '../../state/entry'
import { readDraft, exerciseModeKey } from '../../state/storage'
import ExtractionPanel from './ExtractionPanel.vue'
import type { Extraction } from '../../api/activities'
import EntryFields from './EntryFields.vue'
import { ApiError } from '../../api/client'
import { exerciseApi, exerciseError } from '../../api/exercises'
import type { ExerciseDraft, ExerciseView } from '../../api/types'

const props = defineProps<{
  token: string
  view: ExerciseView
  draft: ExerciseDraft
  canConfirm: boolean
  locked: boolean
}>()
const emit = defineEmits<{
  saved: [value: ExerciseDraft]
  dirty: [value: boolean]
  changed: [message: string]
  refresh: []
}>()
const base = ref(props.draft)
const title = ref(base.value.title)
const raw = ref(base.value.rawStatement)
const latest = ref<ExerciseDraft>()
const issue = ref('')
const waiting = ref(false)
const modified = computed(
  () => title.value !== base.value.title || raw.value !== base.value.rawStatement,
)
const blocked = computed(() => waiting.value || props.locked || !!latest.value)
const valid = computed(
  () =>
    title.value.trim() &&
    raw.value.trim() &&
    [...title.value].length <= 100 &&
    [...raw.value].length <= 20000,
)
function initialForm(source: ExerciseDraft) {
  if (source.definition)
    return JSON.parse(JSON.stringify(source.definition)) as NonNullable<ExerciseDraft['definition']>
  let mode: 'JAVA_MAIN' | 'JAVA_METHOD' = 'JAVA_MAIN'
  try {
    const local = readDraft(localStorage, props.view.ownerLearnerId, 'CUSTOM')
    if (
      localStorage.getItem(exerciseModeKey(props.view.ownerLearnerId, source.exerciseId)) ===
        'JAVA_METHOD' ||
      (local.creation?.exerciseId === source.exerciseId && local.entryMode === 'JAVA_METHOD')
    )
      mode = 'JAVA_METHOD'
  } catch {
    /* 可以手动选择 */
  }
  return definitionFor(source, emptyEntry(mode))
}
const form = ref(initialForm(base.value))
const original = ref(JSON.stringify(form.value))
const edited = computed(() => JSON.stringify(form.value) !== original.value)
const constraints = computed({
  get: () => form.value.constraints.join('\n'),
  set: (text: string) => {
    form.value.constraints = text.split('\n')
  },
})
const checked = ref(false)
const startTests = ref<'' | 'empty' | 'reuse'>('')
const key = postAction()
const candidate = computed(() => ({
  ...definitionFor(
    { title: form.value.title, rawStatement: form.value.statement },
    form.value.entrySpec,
    base.value.definition,
  ),
  constraints: form.value.constraints.map((x) => x.trim()).filter(Boolean),
  constraintsConfirmed: checked.value,
}))
const complete = computed(
  () =>
    form.value.title.trim() &&
    form.value.statement.trim() &&
    [...form.value.title].length <= 100 &&
    [...form.value.statement].length <= 20000 &&
    !entryIssue(form.value.entrySpec),
)
const canPublish = computed(
  () =>
    base.value.definition?.constraintsConfirmed &&
    checked.value &&
    !edited.value &&
    !modified.value &&
    (!props.view.testSet || !!startTests.value),
)
function resetReview() {
  checked.value = false
  startTests.value = ''
}
watch([title, raw, form], resetReview, { deep: true, flush: 'sync' })
watch(() => props.view.currentTestVersion, resetReview)
watch(
  () => modified.value || edited.value,
  (v) => emit('dirty', v),
)
function setForm(source: ExerciseDraft) {
  form.value = initialForm(source)
  original.value = JSON.stringify(form.value)
}
function fillFromRaw() {
  form.value.title = title.value
  form.value.statement = raw.value
}

async function applyExtraction(x: Extraction) {
  if (
    blocked.value ||
    modified.value ||
    x.status !== 'READY' ||
    x.exerciseId !== base.value.exerciseId ||
    x.sourceDraftRevision !== base.value.draftRevision
  )
    return
  if (!window.confirm('用建议替换候选定义并保存为草稿？原题面不变，未保存的定义修改将被替换。'))
    return
  waiting.value = true
  issue.value = ''
  try {
    const saved = await exerciseApi.saveDraft(
      props.token,
      { ...base.value, definition: { ...x.proposedDefinition, constraintsConfirmed: false } },
      x.extractionId,
    )
    base.value = saved
    setForm(saved)
    resetReview()
    emit('saved', saved)
  } catch (e) {
    await failure(e)
  } finally {
    waiting.value = false
  }
}
async function publish() {
  if (!canPublish.value || blocked.value) return
  waiting.value = true
  issue.value = ''
  try {
    const { view } = props
    const initial =
      startTests.value === 'reuse' && view.testSet ? view.testSet.cases.map(writableCase) : []
    const revision = base.value.draftRevision
    const result = await exerciseApi.confirm(
      props.token,
      view,
      revision,
      initial,
      key([revision, view.currentExerciseVersion, view.currentTestVersion, initial]),
    )
    if (result.exerciseId !== view.exerciseId) throw new Error('确认结果与本题不一致。')
    checked.value = false
    startTests.value = ''
    window.scrollTo(0, 0)
    emit(
      'changed',
      '已确认题意 v' +
        result.exerciseVersion +
        '，生成测试 v' +
        result.testVersion +
        '。现在可以维护测试用例。',
    )
  } catch (e) {
    await failure(e)
  } finally {
    waiting.value = false
  }
}

function useLatest(server: ExerciseDraft, keepText: boolean) {
  const keepForm = keepText && edited.value
  base.value = server
  if (!keepForm) setForm(server)
  else original.value = JSON.stringify(initialForm(server))
  checked.value = false
  if (!keepText) {
    title.value = server.title
    raw.value = server.rawStatement
  }
  latest.value = undefined
  issue.value = ''
  emit('refresh')
}

async function failure(e: unknown) {
  window.scrollTo(0, 0)
  issue.value = exerciseError(e)
  if (e instanceof ApiError && e.code === 'VERSION_CONFLICT') {
    try {
      latest.value = await exerciseApi.draft(props.token, props.view.exerciseId)
      issue.value = '服务端版本已变化，本机内容已保留。请比较后选择处理方式。'
    } catch (err) {
      issue.value = exerciseError(err)
    }
  }
}
async function save(structured = false) {
  if (blocked.value || !valid.value) return
  waiting.value = true
  issue.value = ''
  try {
    const saved = await exerciseApi.saveDraft(props.token, {
      ...base.value,
      title: title.value,
      rawStatement: raw.value,
      definition: structured ? candidate.value : base.value.definition,
    })
    base.value = saved
    if (structured) {
      setForm(saved)
      checked.value = !!saved.definition?.constraintsConfirmed
    } else if (!saved.definition && !edited.value) setForm(saved)
    emit('saved', saved)
  } catch (e) {
    await failure(e)
  } finally {
    waiting.value = false
  }
}
</script>
<template>
  <div class="stack" :class="{ 'draft-layout': canConfirm }">
    <section v-if="latest" class="panel card conflict" role="alert">
      <h2>版本冲突 · 服务端修订 {{ latest.draftRevision }}</h2>
      <p>{{ issue }}</p>
      <div class="pair">
        <div>
          <b>我的标题与题面</b>
          <p>{{ title }}</p>
          <pre>{{ raw }}</pre>
        </div>
        <div>
          <b>服务器标题与题面</b>
          <p>{{ latest.title }}</p>
          <pre>{{ latest.rawStatement }}</pre>
        </div>
      </div>
      <details>
        <summary>比较候选定义</summary>
        <div class="pair">
          <pre>{{ candidate }}</pre>
          <pre>{{ latest.definition }}</pre>
        </div>
      </details>
      <div class="actions">
        <button class="secondary-button" @click="useLatest(latest, false)">采用服务器版本</button>
        <button class="secondary-button" @click="useLatest(latest, true)">
          保留本机编辑，手动合并
        </button>
      </div>
      <p class="hint">选择后不会自动提交。请检查合并结果再保存。</p>
    </section>
    <p v-else-if="issue" role="alert" class="issue">{{ issue }}</p>
    <fieldset class="panel card raw" :disabled="blocked">
      <div class="row">
        <h2>原始题面</h2>
        <span class="hint">草稿修订 {{ base.draftRevision }}</span>
      </div>
      <label>练习标题<input v-model="title" /></label>
      <label>题目要求<textarea v-model="raw" rows="5" /></label>
      <div class="actions">
        <button class="secondary-button" :disabled="!modified || !valid" @click="save()">
          保存原题面
        </button>
        <p class="hint">
          {{
            valid
              ? '仅更新草稿，保留已保存的候选定义和正式版本。'
              : '标题 1–100 字，题面 1–20000 字，均不可留空。'
          }}
        </p>
      </div>
    </fieldset>
    <fieldset v-if="canConfirm" class="panel card" :disabled="blocked">
      <div class="row">
        <h2>整理题意</h2>
        <button class="plain-button" @click="fillFromRaw">从原题面填入</button>
      </div>
      <p class="hint">原题面保留原文。下面的标题、说明和入口用于生成已确认版本。</p>
      <ExtractionPanel
        :key="base.draftRevision"
        :base="base"
        :token="token"
        :owner="view.ownerLearnerId"
        :modified="modified"
        @apply="applyExtraction"
      />
      <label>题意标题<input v-model="form.title" /></label>
      <label>题意说明<textarea v-model="form.statement" rows="4" /></label>
      <EntryFields v-model="form.entrySpec" />
      <label
        >约束条件 · 每行一条<textarea
          v-model="constraints"
          rows="3"
          placeholder="例如，子数组连续且非空"
        />
      </label>
      <details>
        <summary>检查输入和输出格式</summary>
        <pre>{{ candidate.inputSchema }}</pre>
        <pre>{{ candidate.outputSchema }}</pre>
      </details>
      <label class="check"
        ><input type="checkbox" v-model="checked" />我已核对题意、入口、输入输出和约束</label
      >
      <div class="actions">
        <button
          class="secondary-button"
          @click="save(true)"
          :disabled="!complete || !valid || !checked"
        >
          保存题意定义
        </button>
        <p class="hint" v-if="!canPublish">先保存核对过的定义，再创建正式版本。</p>
      </div>
      <template v-if="view.testSet">
        <p>重新确认将同时生成新题意和测试版本。请选择这次要提交的测试。</p>
        <details>
          <summary>查看当前 {{ view.testSet.cases.length }} 条用例</summary>
          <pre>{{ view.testSet.cases }}</pre>
        </details>
        <label
          >新版本的测试集
          <select v-model="startTests">
            <option value="">请选择</option>
            <option value="empty">从空测试集开始</option>
            <option value="reuse">我已核对并重新确认全部当前用例</option>
          </select>
        </label>
      </template>
      <p v-else class="hint">首次确认将创建空测试集。之后可添加测试用例。</p>
      <button class="primary-button" :disabled="!canPublish" @click="publish">
        确认题意并创建版本
      </button>
    </fieldset>
  </div>
</template>
