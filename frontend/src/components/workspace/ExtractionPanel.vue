<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { activities, check, type Task, type Extraction } from '../../api/activities'
import { active } from '../../state/watchTask'
import TaskCard from './TaskCard.vue'
import type { ExerciseDraft } from '../../api/types'
import { capabilities } from '../../state/session'
const p = defineProps<{ owner: string; token: string; base: ExerciseDraft; modified: boolean }>()
const emit = defineEmits<{ apply: [x: Extraction] }>()
const api = activities(p.token, p.owner),
  id = p.base.exerciseId,
  revision = p.base.draftRevision
const key =
  'coding-assistant:v1:practice:' + encodeURIComponent(p.owner) + ':extract:' + id + ':' + revision
const task = ref<Task>(),
  value = ref<Extraction>(),
  busy = ref(false),
  error = ref('')
function validate(t: Task) {
  check(
    t.type === 'EXERCISE_EXTRACT' &&
      t.sourceType === 'CUSTOM' &&
      t.exerciseId === id &&
      t.sourceDraftRevision === revision &&
      t.submissionId === null &&
      t.codeHash === null,
  )
}
async function start(previous?: string) {
  busy.value = true
  error.value = ''
  try {
    const t = previous ? await api.task(previous) : await api.extract(id, revision)
    validate(t)
    check(!previous || t.taskId === previous)
    task.value = t
    value.value = undefined
    try {
      localStorage.setItem(key, t.taskId)
    } catch {
      /* 本页仍可继续 */
    }
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
async function done(t: Task) {
  task.value = t
  if (!t.resultRef || t.state !== 'SUCCEEDED') return
  busy.value = true
  error.value = ''
  try {
    check(t.resultRef.kind === 'EXERCISE_EXTRACTION')
    const x = await api.extraction(t.resultRef.id)
    check(
      x.extractionId === t.resultRef.id &&
        x.exerciseId === id &&
        x.sourceDraftRevision === revision,
    )
    value.value = x
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
onMounted(() => {
  try {
    const old = localStorage.getItem(key)
    if (old) void start(old)
  } catch {
    /* 可手动提取 */
  }
})
</script>
<template>
  <div class="stack">
    <button
      class="secondary-button"
      :disabled="
        busy || modified || !!(task && active(task)) || !capabilities?.features.exerciseExtraction
      "
      @click="start()"
    >
      提取题意建议
    </button>
    <p class="hint" v-if="!capabilities?.features.exerciseExtraction">
      模型未开放，可手动整理题意。
    </p>
    <p class="hint" v-else-if="modified">请先保存原题面。</p>
    <TaskCard
      v-if="task"
      :key="task.taskId"
      :api="api"
      :initial="task"
      :validate="validate"
      @done="done"
    />
    <p class="issue" v-if="error">
      {{ error }}
      <button v-if="task?.resultRef" class="plain-button" @click="done(task)">重新读取</button>
    </p>
    <template v-if="value">
      <p class="issue" v-if="value.status !== 'READY' || modified">
        建议已过期或题面有修改，不能应用。
      </p>
      <p v-for="f in value.fieldSources" :key="f.field">
        {{ f.field }} · {{ f.origin === 'USER_TEXT' ? '题面原文' : '模型推测' }} {{ f.quote }}
      </p>
      <p v-for="a in value.ambiguities" :key="a.question" class="issue">
        {{ a.field }} · {{ a.question }}
      </p>
      <pre>{{ value.proposedDefinition }}</pre>
      <details>
        <summary>模型建议用例 · 未核验，不计入正式测试</summary>
        <pre>{{ value.testSuggestions }}</pre>
      </details>
      <button
        class="secondary-button"
        :disabled="busy || modified || value.status !== 'READY'"
        @click="emit('apply', value)"
      >
        应用到候选定义
      </button>
    </template>
  </div>
</template>
