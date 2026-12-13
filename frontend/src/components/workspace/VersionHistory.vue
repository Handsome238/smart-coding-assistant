<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { ApiError } from '../../api/client'
import { exerciseApi, exerciseError, sameVersions } from '../../api/exercises'
import type { ExerciseEvent, ExerciseView, Versions } from '../../api/types'
import { postAction } from '../../state/postAction'
import { signature } from '../../state/entry'

const props = defineProps<{ token: string; id: string; current: Versions; locked: boolean }>()
const emit = defineEmits<{ changed: [message: string]; refresh: [] }>()
const events = ref<ExerciseEvent[]>([])
const selected = ref<ExerciseView>()
const cursor = ref<string | null>(null)
const busy = ref(false)
const error = ref('')
const agreed = ref(false)
const actionKey = postAction()
const labels = {
  CONFIRMED: '首次确认',
  DEFINITION_UPDATED: '重新确认',
  TESTS_UPDATED: '保存测试',
  RESTORED: '恢复历史',
}
async function run(fn: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await fn()
  } catch (e) {
    error.value = e instanceof ApiError ? exerciseError(e) : (e as Error).message
    if (e instanceof ApiError && e.code === 'VERSION_CONFLICT') {
      agreed.value = false
      emit('changed', '当前版本已改变。已停止恢复，请核对最新版本。')
    }
  } finally {
    busy.value = false
  }
}
function list(more = false) {
  return run(async () => {
    const page = await exerciseApi.history(
      props.token,
      props.id,
      more ? (cursor.value ?? undefined) : undefined,
    )
    events.value = more ? [...events.value, ...page.items] : page.items
    cursor.value = page.hasMore ? page.nextCursor : null
  })
}
onMounted(() => list())
function preview(pair: Versions) {
  agreed.value = false
  selected.value = undefined
  return run(async () => {
    const detail = await exerciseApi.detail(props.token, props.id, pair)
    if (
      detail.currentExerciseVersion !== props.current.exerciseVersion ||
      detail.currentTestVersion !== props.current.testVersion
    ) {
      emit('changed', '版本已变动，请从最新列表重新选择。')
      return
    }
    selected.value = detail
  })
}
function restore() {
  const from = selected.value?.testSet
  if (!from || !agreed.value || props.locked || sameVersions(from, props.current)) return
  return run(async () => {
    const result = await exerciseApi.restore(
      props.token,
      props.id,
      from,
      props.current,
      actionKey([
        from.exerciseVersion,
        from.testVersion,
        props.current.exerciseVersion,
        props.current.testVersion,
      ]),
    )
    if (
      result.exerciseId !== props.id ||
      !sameVersions(result.restoredFrom, from) ||
      !result.needsNewSubmission
    )
      throw new Error('恢复来源返回异常，请重新核对历史。')
    agreed.value = false
    emit(
      'changed',
      '已恢复为题意 v' +
        result.exerciseVersion +
        '、测试 v' +
        result.testVersion +
        '。原草稿保留，后续运行需重新提交。',
    )
  })
}
function back() {
  selected.value = undefined
  error.value = ''
}
</script>
<template>
  <div class="stack">
    <p v-if="error" class="issue" role="alert">{{ error }}</p>
    <fieldset class="stack" :disabled="busy || locked">
      <template v-if="selected?.definition && selected.testSet">
        <div class="row">
          <button class="plain-button" @click="back">← 返回历史列表</button>
          <span class="save-state"
            >只读 · 题意 v{{ selected.testSet.exerciseVersion }} · 测试 v{{
              selected.testSet.testVersion
            }}</span
          >
        </div>
        <section class="panel card">
          <h2>{{ selected.definition.title }}</h2>
          <p class="statement-text">{{ selected.definition.statement }}</p>
          <code class="signature">{{ signature(selected.definition.entrySpec) }}</code>
          <p v-for="(constraint, i) in selected.definition.constraints" :key="i">
            {{ constraint }}
          </p>
          <h3>测试用例 · {{ selected.testSet.cases.length }}</h3>
          <div v-for="(c, i) in selected.testSet.cases" :key="c.caseId" class="entry-note">
            <b>{{ i + 1 }} · {{ c.expectedProvided ? '比较' : '观察' }}</b>
            <pre>{{ JSON.stringify(c.input) }}</pre>
            <p v-if="c.expectedProvided">
              期望 {{ JSON.stringify(c.expected) }} ·
              {{ c.expectedSource === 'MODEL_SUGGESTED' ? '模型建议' : '用户填写' }}
            </p>
          </div>
        </section>
        <section v-if="!sameVersions(selected.testSet, current)" class="panel card">
          <h2>恢复所选版本</h2>
          <p>
            当前题意 v{{ current.exerciseVersion }}、测试 v{{
              current.testVersion
            }}。恢复会复制出新版本，保留所有历史和草稿，不继承运行结果。
          </p>
          <label class="check"
            ><input type="checkbox" v-model="agreed" />确认重用题意 v{{
              selected.testSet.exerciseVersion
            }}
            与测试 v{{ selected.testSet.testVersion }}</label
          >
          <button class="primary-button" :disabled="!agreed" @click="restore">恢复为新版本</button>
        </section>
      </template>
      <section v-else class="panel card">
        <div class="row">
          <h2>版本历史</h2>
          <button class="plain-button" @click="list()">刷新列表</button>
        </div>
        <div v-for="event in events" :key="event.historyId" class="row history-row">
          <div>
            <b
              >{{ labels[event.eventType] }} · 题意 v{{ event.exerciseVersion }} / 测试 v{{
                event.testVersion
              }}</b
            >
            <p class="hint">
              {{ new Date(event.createdAt).toLocaleString() }}
              <span v-if="event.restoredFrom">
                · 来源 v{{ event.restoredFrom.exerciseVersion }} / v{{
                  event.restoredFrom.testVersion
                }}</span
              >
            </p>
          </div>
          <button class="secondary-button" @click="preview(event)">
            {{ sameVersions(event, current) ? '查看当前' : '查看历史' }}
          </button>
        </div>
        <button v-if="cursor" class="plain-button" @click="list(true)">加载更多</button>
        <p v-if="busy">正在读取…</p>
      </section>
    </fieldset>
  </div>
</template>
