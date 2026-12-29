<script setup lang="ts">
import { computed, ref, onMounted, onBeforeUnmount } from 'vue'
import {
  activities,
  verifySearch,
  type Reference,
  labels,
  scopes,
  check,
  bound,
  verdict,
  type Task,
  type Ability,
  type Scope,
  type Evidence,
  type Reply,
} from '../../api/activities'
import { codeApi, sameContext, type Submission } from '../../api/code'
import { capabilities } from '../../state/session'
import { active } from '../../state/watchTask'
import TracePlayer from './TracePlayer.vue'
import TaskCard from './TaskCard.vue'
import TutorPanel from './TutorPanel.vue'
const p = defineProps<{
  token: string
  owner: string
  sub: Submission
  ready: boolean
  input?: string
  ability?: Ability
}>()
const emit = defineEmits<{ patch: [source: string] }>()
const api = activities(p.token, p.owner),
  s = p.sub
const java = computed(() => capabilities.value?.languages.find((l) => l.id === 'java' && l.enabled))
function permitted(scope: Scope) {
  if (!java.value) return false
  if (s.sourceType === 'FREE_CODE' && !capabilities.value?.features.freeCode) return false
  if (s.sourceType === 'CUSTOM' && !capabilities.value?.features.customExercises) return false
  if (scope === 'COMPILE') return java.value.compile && p.ability?.compile !== false
  return (
    java.value.run &&
    p.ability?.run !== false &&
    ((scope !== 'ALL' && scope !== 'SAMPLE') || p.ability?.judge === true) &&
    (scope !== 'USER_TESTS' || p.ability?.userTests === true)
  )
}
const states = {
  RUN: '执行',
  TRACE: '回放',
  TUTOR: '辅导',
  COUNTEREXAMPLE: '反例',
  EXERCISE_EXTRACT: '提取',
}
const tasks = ref<Task[]>([]),
  next = ref<string | null>(null),
  busy = ref(false),
  error = ref(''),
  chosen = ref(''),
  evidence = ref<Evidence>(),
  reply = ref<Reply>(),
  loading = ref(false),
  resultError = ref('')
const selected = computed(() => tasks.value.find((t) => t.taskId === chosen.value))
const run = computed(() => {
  const x = evidence.value?.data
  return x && 'scope' in x ? x : null
})
const manifest = computed(() => {
  const x = evidence.value?.data
  return x && 'traceId' in x ? x : null
})
const searchEnabled = computed(
  () =>
    s.sourceType === 'CURATED' &&
    !!capabilities.value?.features.counterexample &&
    p.ability?.counterexample === true,
)
const found = computed(() => {
  const x = evidence.value?.data
  return x && 'found' in x ? x : null
})
const reference = ref<Reference>()
async function reveal() {
  if (
    busy.value ||
    !p.ready ||
    !window.confirm(
      '查看审核参考解会登记第 4 级提示，此题后续完成方式会标记为查看参考解后完成。确认查看？',
    )
  )
    return
  busy.value = true
  error.value = ''
  try {
    reference.value = await api.reference(s, true)
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
function replay() {
  const key = found.value?.inputRef
  if (!key) return
  return start(
    'TRACE',
    async () => {
      const record = await codeApi.input(p.token, s, key)
      check(record.origin === 'COUNTEREXAMPLE' && alive && p.ready && found.value?.inputRef === key)
      return api.trace(s, key)
    },
    undefined,
    key,
  )
}
const inputs = new Map<string, string>(),
  requested = new Map<string, Scope>()
const cycle = ref(0)
let ticket = 0,
  alive = true
onBeforeUnmount(() => {
  ticket++
  alive = false
})
function validate(t: Task) {
  bound(s, t)
}
function choose(t: Task) {
  chosen.value = t.taskId
  ticket++
  loading.value = false
  resultError.value = ''
  evidence.value = undefined
  reply.value = undefined
}
async function history(more = false) {
  busy.value = true
  error.value = ''
  try {
    const page = await api.tasks(s, more ? (next.value ?? undefined) : undefined)
    if (!alive) return
    page.items.forEach(validate)
    const items = page.items
    tasks.value = more
      ? [...tasks.value, ...items.filter((x) => !tasks.value.some((y) => x.taskId === y.taskId))]
      : items
    next.value = page.nextCursor
    if (!more && !items.length) {
      ticket++
      chosen.value = ''
      evidence.value = undefined
      reply.value = undefined
      resultError.value = ''
      loading.value = false
    }
    if (!more && items.length) {
      cycle.value++
      choose(items[0])
    }
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
onMounted(() => history())
async function start(
  kind: Task['type'],
  post: () => Promise<Task>,
  scope?: Scope,
  input = p.input,
) {
  if (busy.value || !p.ready) return
  if (tasks.value.filter(active).length >= (capabilities.value?.limits.concurrentTasks ?? 2)) {
    error.value = '当前提交已有任务处理中，请等待完成或取消任务。'
    return
  }

  busy.value = true
  error.value = ''
  try {
    const t = await post()
    if (!alive) return
    validate(t)
    check(t.type === kind)
    if (input && (scope === 'CUSTOM' || kind === 'TRACE')) inputs.set(t.taskId, input)
    if (scope) requested.set(t.taskId, scope)
    tasks.value = [t, ...tasks.value.filter((x) => x.taskId !== t.taskId)]
    choose(t)
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
function done(t: Task) {
  tasks.value = tasks.value.map((x) => (x.taskId === t.taskId ? t : x))
  if (chosen.value === t.taskId && t.resultRef) void result(t)
}
async function result(t: Task) {
  const ref = t.resultRef
  if (!ref) return
  const seq = ++ticket
  loading.value = true
  resultError.value = ''
  try {
    if (t.type === 'TUTOR') {
      check(ref.kind === 'TUTOR_REPLY')
      const r = await api.reply(ref.id)
      check(r.replyId === ref.id && r.submissionId === s.submissionId)
      if (seq === ticket) reply.value = r
    } else {
      check(ref.kind === 'EVIDENCE')
      const e = await api.evidence(ref.id)
      bound(s, e)
      check(e.taskId === t.taskId && e.evidenceId === ref.id)
      const d = e.data
      if (t.type === 'COUNTEREXAMPLE' && d) verifySearch(s, e)
      else if (d) {
        check(('scope' in d || 'traceId' in d) && sameContext(s, d))
        if (t.type === 'RUN') {
          check(
            'scope' in d &&
              scopes(s).includes(d.scope) &&
              (d.scope !== 'CUSTOM' ||
                !inputs.has(t.taskId) ||
                d.cases.every((c) => c.inputRef === inputs.get(t.taskId))) &&
              (!requested.has(t.taskId) || requested.get(t.taskId) === d.scope),
          )
        } else {
          check(
            t.type === 'TRACE' &&
              'traceId' in d &&
              d.evidenceId === ref.id &&
              (!inputs.has(t.taskId) || inputs.get(t.taskId) === d.inputRef),
          )
          bound(s, d)
        }
      }
      if (seq === ticket) evidence.value = e
    }
  } catch (e) {
    if (seq === ticket) resultError.value = (e as Error).message
  } finally {
    if (seq === ticket) loading.value = false
  }
}
</script>
<template>
  <section class="stack study">
    <h3>运行与回放</h3>
    <p class="hint" v-if="!ready">仅查看固定提交的历史。请先保存修改并创建对应提交。</p>
    <p v-if="s.sourceType === 'CURATED' && ability?.judge === false" class="hint">
      该题暂未开放样例测试与正式判题。可查看题面和公开样例。
    </p>
    <template v-if="scopes(sub).length">
      <div class="actions">
        <button
          v-for="scope in scopes(sub)"
          :key="scope"
          class="secondary-button"
          :disabled="busy || !ready || !permitted(scope) || (scope === 'CUSTOM' && !input)"
          @click="start('RUN', () => api.run(sub, scope, input), scope)"
        >
          {{ labels[scope] }}
        </button>
        <button
          class="secondary-button"
          :disabled="busy || !ready || !input || !java?.trace || ability?.trace === false"
          @click="start('TRACE', () => api.trace(sub, input!))"
        >
          生成执行回放
        </button>
      </div>
      <p class="hint" v-if="!java?.run">执行服务未开放，仍可查看历史记录。</p>
      <p v-else class="hint">
        {{
          input
            ? '运行与回放使用已登记输入 ' + input
            : '运行输入与回放需先保存或读取本次提交的输入。'
        }}
      </p>
    </template>
    <p v-else class="hint">讲解片段仅支持辅导。</p>
    <div class="actions" v-if="sub.sourceType === 'CURATED'">
      <button
        v-if="searchEnabled"
        class="secondary-button"
        :disabled="busy || !ready"
        @click="start('COUNTEREXAMPLE', () => api.search(sub, searchEnabled))"
      >
        寻找反例
      </button>
      <button v-if="!reference" class="secondary-button" :disabled="busy || !ready" @click="reveal">
        查看审核参考解
      </button>
    </div>
    <details v-if="reference" open>
      <summary>已查看参考解 · 提示等级 4 · 题库 v{{ reference.problemVersion }}</summary>
      <p class="statement-text">{{ reference.explanation }}</p>
      <pre>{{ reference.source }}</pre>
    </details>
    <p v-if="error" class="issue" role="alert">{{ error }}</p>
    <div class="row">
      <b>任务记录</b
      ><button class="plain-button" :disabled="busy" @click="history()">刷新记录</button>
    </div>
    <p v-if="!tasks.length && !busy && !error" class="hint">此提交暂无任务。</p>
    <div v-for="t in tasks" :key="t.taskId" class="history-row">
      <TaskCard
        :key="cycle"
        v-if="active(t) || chosen === t.taskId"
        :api="api"
        :initial="t"
        :validate="validate"
        @done="done"
      />
      <span v-else
        >{{ states[t.type] }} · {{ t.state }} · {{ new Date(t.createdAt).toLocaleString() }}</span
      >
      <button v-if="chosen !== t.taskId" class="plain-button" @click="choose(t)">查看任务</button>
    </div>
    <button v-if="next" :disabled="busy" class="plain-button" @click="history(true)">
      加载更多任务
    </button>
    <p v-if="loading">正在读取结果…</p>
    <p v-if="resultError" class="issue">
      {{ resultError }}
      <button v-if="selected" class="plain-button" @click="result(selected)">重新读取</button>
    </p>
    <template v-if="evidence"
      ><small
        >证据 {{ evidence.evidenceId }} · {{ evidence.toolStatus }} ·
        {{ evidence.runnerVersion }}</small
      >
      <p v-if="evidence.error" class="issue">{{ evidence.error.message }}</p>
      <p v-if="evidence.truncated || run?.outputTruncated" class="issue">部分输出或证据已截断。</p>
      <p v-if="!evidence.data">没有可展示的执行数据。</p></template
    >
    <template v-if="run">
      <b>{{ labels[run.scope] }} · {{ verdict(run) }}</b>
      <p>{{ run.executionStatus }} · {{ run.durationMs }} ms · {{ run.validationBasis }}</p>
      <p v-if="run.scope !== 'COMPILE'">
        执行 {{ run.summary.executed }} / {{ run.summary.total }}　已比较
        {{ run.summary.compared }} / {{ run.summary.comparisonTotal }}　匹配
        {{ run.summary.matched }}　观察 {{ run.summary.observationTotal }}
      </p>
      <p v-for="(d, i) in run.diagnostics" :key="i" class="issue">
        {{ d.severity }} · {{ d.source }} 行 {{ d.line }} 列 {{ d.column }}　{{ d.message }}
      </p>
      <div v-for="c in run.cases" :key="c.caseId" class="entry-note">
        <b>{{ c.caseId }} · {{ c.verdict }}</b>
        <p v-if="c.visibility !== 'PUBLIC'">隐藏测试 · 不展示输入与输出</p>
        <template v-else
          ><p v-if="c.inputRef">输入编号 {{ c.inputRef }}</p>
          <p v-if="c.comparisonEligible">
            {{ c.matched === null ? '未比较' : c.matched ? '匹配' : '不匹配' }} · 期望
            {{ JSON.stringify(c.expected) }} · {{ c.expectedSource }} / {{ c.verificationStatus }}
          </p>
          <p v-else>观察项，不计入通过数</p>
          <template v-if="c.actual">
            <pre>实际值　{{ JSON.stringify(c.actual.value) }} · {{ c.actual.executionStatus }}</pre>
            <pre v-if="c.actual.stderr">{{ c.actual.stderr }}</pre></template
          ><span v-else>无实际值</span>
        </template>
      </div>
      <template v-if="!run.cases.some((c) => c.visibility !== 'PUBLIC')">
        <pre v-if="run.stdout">标准输出　{{ run.stdout }}</pre>
        <pre v-if="run.stderr">错误输出　{{ run.stderr }}</pre>
      </template>
    </template>
    <div v-if="found" class="stack entry-note">
      <b>{{
        found.found
          ? '已确认反例 · ' + found.failureVerdict
          : '本次搜索未发现反例，不能据此判定通过'
      }}</b>
      <p>
        尝试 {{ found.candidatesTried }} 个候选 · 种子 {{ found.seed }} ·
        {{
          found.stopReason === 'BUDGET_REACHED'
            ? '预算已用完'
            : found.stopReason === 'FOUND'
              ? '已找到'
              : '候选已耗尽'
        }}
      </p>
      <template v-if="found.found">
        <p>
          重复确认 {{ found.confirmations }} 次 · 缩减 {{ found.shrink.beforeSize }} →
          {{ found.shrink.afterSize }}（{{ found.shrink.metric }}），尝试
          {{ found.shrink.attempts }} 次
        </p>
        <pre>
输入 {{ JSON.stringify(found.input) }}
期望 {{ JSON.stringify(found.expected) }}
实际 {{ JSON.stringify(found.actual) }}</pre>
        <p>输入编号 {{ found.inputRef }}</p>
        <button
          class="secondary-button"
          :disabled="busy || !ready || !java?.trace || !ability?.trace"
          @click="replay"
        >
          回放此反例
        </button>
      </template>
      <details>
        <summary>审核依据与输入范围</summary>
        <pre>{{ found.oracle }}</pre>
        <pre>{{ found.inputDomain }}</pre>
      </details>
    </div>
    <div v-if="!run && evidence?.data && 'diagnostics' in evidence.data" class="issue">
      编译失败，未生成反例。
      <p v-for="(d, i) in evidence.data.diagnostics" :key="i">
        {{ d.source }} · {{ d.line }} 行 {{ d.column }} 列　{{ d.message }}
      </p>
    </div>
    <TracePlayer
      v-if="manifest"
      :key="manifest.traceId"
      :api="api"
      :manifest="manifest"
      :sub="sub"
    />
    <TutorPanel
      v-if="capabilities?.features.conversations"
      :api="api"
      :sub="sub"
      :reply="reply"
      :ready="ready"
      :busy="busy || tasks.some((t) => t.type === 'TUTOR' && active(t))"
      :evidence="evidence?.toolStatus === 'SUCCESS' ? evidence.evidenceId : undefined"
      @ask="(post) => start('TUTOR', post)"
      @patch="emit('patch', $event)"
    />
  </section>
</template>
<style scoped>
.study {
  border-top: 2px solid var(--border);
  padding-top: 18px;
}
.study h3 {
  background: #e2d6ff;
  padding: 12px 16px;
  border-radius: 12px;
}
.study small {
  overflow-wrap: anywhere;
}
</style>
