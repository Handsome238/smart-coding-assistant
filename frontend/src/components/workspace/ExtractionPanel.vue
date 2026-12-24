<script setup lang="ts">
import { ref, onMounted } from 'vue'
import {
  activities,
  check,
  checkExtractionTask,
  type Task,
  type Extraction,
} from '../../api/activities'
import { ApiError } from '../../api/client'
import { active } from '../../state/watchTask'
import TaskCard from './TaskCard.vue'
import type { ExerciseDraft } from '../../api/types'
import { capabilities } from '../../state/session'
const p = defineProps<{ owner: string; token: string; base: ExerciseDraft; modified: boolean }>()
const emit = defineEmits<{ apply: [x: Extraction]; conflict: [e: ApiError] }>()
const api = activities(p.token, p.owner),
  id = p.base.exerciseId,
  revision = p.base.draftRevision
const task = ref<Task>(),
  value = ref<Extraction>(),
  busy = ref(false),
  error = ref('')
function validate(t: Task) {
  checkExtractionTask(t, id, revision)
}
function report(e: unknown) {
  if (e instanceof ApiError && e.code === 'VERSION_CONFLICT') emit('conflict', e)
  else error.value = (e as Error).message
}
async function loadResult(key: string) {
  const x = await api.extraction(key, id, revision)
  value.value = x
}
async function restore() {
  busy.value = true
  error.value = ''
  try {
    const state = await api.extractionState(id, revision)
    // 最近一次任务可能失败或仍在执行，成功记录需独立恢复。
    try {
      if (state.latestExtractionId) await loadResult(state.latestExtractionId)
    } finally {
      task.value = state.task ?? undefined
    }
  } catch (e) {
    report(e)
  } finally {
    busy.value = false
  }
}
async function start() {
  busy.value = true
  error.value = ''
  try {
    const t = await api.extract(id, revision)
    validate(t)
    task.value = t
  } catch (e) {
    report(e)
  } finally {
    busy.value = false
  }
}
async function done(t: Task) {
  task.value = t
  if (t.state !== 'SUCCEEDED') return
  busy.value = true
  try {
    check(t.resultRef?.kind === 'EXERCISE_EXTRACTION')
    if (value.value?.extractionId !== t.resultRef.id) await loadResult(t.resultRef.id)
    error.value = ''
  } catch (e) {
    report(e)
  } finally {
    busy.value = false
  }
}
onMounted(restore)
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
      <button :disabled="busy" class="plain-button" @click="restore">重新读取</button>
    </p>
    <template v-if="value">
      <p class="hint">本修订最近一次成功的建议 · {{ value.extractionId }}</p>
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
        :disabled="busy || modified || !!(task && active(task)) || value.status !== 'READY'"
        @click="emit('apply', value)"
      >
        应用到候选定义
      </button>
    </template>
  </div>
</template>
