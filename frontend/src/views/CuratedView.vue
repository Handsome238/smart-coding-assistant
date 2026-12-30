<script setup lang="ts">
import { ref, watch, computed } from 'vue'
import { useRoute } from 'vue-router'
import { session, connectionState, capabilities } from '../state/session'
import {
  problemApi,
  searchProblems,
  type ProblemSummary,
  type ProblemFilter,
  type ProblemDetail,
  type Difficulty,
} from '../api/problems'
import { problemContext } from '../api/code'
import PracticeCode from '../components/workspace/PracticeCode.vue'
import { signature } from '../state/entry'

const route = useRoute()
const labels = { BASIC: '基础', CORE: '核心', ADVANCED: '进阶' }
const language = ref<'' | 'java'>('java')
const difficulty = ref<Difficulty | ''>('')
const topic = ref('')
const items = ref<ProblemSummary[]>([])
const next = ref<string | null>(null)
const selected = ref<ProblemDetail>()
const busy = ref(false)
const error = ref('')
const active = computed(() => (connectionState.value === 'connected' ? session.value : null))
const java = computed(() =>
  capabilities.value?.languages.some((lang) => lang.id === 'java' && lang.enabled),
)
const filter = computed<ProblemFilter>(() => ({
  language: language.value || undefined,
  difficulty: difficulty.value || undefined,
  topic: topic.value.trim() || undefined,
}))
const applied = ref<ProblemFilter>()
let generation = 0
async function load(more = false) {
  const ticket = ++generation
  const owner = active.value
  if (!owner) return
  busy.value = true
  error.value = ''
  try {
    if (route.query.problemId !== undefined) {
      selected.value = undefined
      if (!java.value) throw new Error('当前服务未开放 Java。')
      const data = await problemApi.detail(
        owner.accessToken,
        String(route.query.problemId),
        route.query.version === undefined ? undefined : Number(route.query.version),
      )
      if (ticket === generation) selected.value = data
    } else {
      selected.value = undefined
      if (!more) {
        items.value = []
        next.value = null
        applied.value = filter.value
      }
      const page = await searchProblems(
        owner.accessToken,
        applied.value ?? filter.value,
        next.value ?? undefined,
      )
      if (ticket !== generation) return
      items.value.push(...page.items)
      next.value = page.hasMore ? page.nextCursor : null
    }
  } catch (e) {
    if (ticket === generation) error.value = (e as Error).message
  } finally {
    if (ticket === generation) busy.value = false
  }
}
watch(
  [active, () => route.fullPath],
  () => {
    if (route.path === '/curated') void load()
  },
  { immediate: true },
)
</script>
<template>
  <main id="main-content" class="workspace practice wide">
    <div class="row">
      <h1>{{ selected?.title ?? '精选题库' }}</h1>
      <RouterLink v-if="route.query.problemId !== undefined" class="back" to="/curated"
        >← 返回题库</RouterLink
      >
    </div>
    <p v-if="!active" class="entry-note">请先连接匿名档案，再读取已发布题目。</p>
    <template v-else>
      <p v-if="error" class="issue" role="alert">
        {{ error }} <button class="plain-button" @click="load()">重试</button>
      </p>
      <p role="status" v-if="busy">正在读取题库…</p>
      <div v-if="selected" class="split">
        <section class="panel card">
          <p class="hint">
            {{ labels[selected.difficulty] }} · {{ selected.topics.join(' / ') }} · 题意 v{{
              selected.version
            }}
            · 测试 v{{ selected.testVersion }}
          </p>
          <p class="statement-text">{{ selected.statement }}</p>
          <code class="signature">{{ signature(selected.entrySpec) }}</code>
          <p v-for="(text, i) in selected.constraintsText" :key="i">{{ text }}</p>
          <div class="entry-note" v-for="(example, i) in selected.examples" :key="i">
            <b>公开样例 {{ i + 1 }}</b>
            <pre>{{ JSON.stringify(example.input) }}</pre>
            <p>期望输出 {{ JSON.stringify(example.expected) }}</p>
          </div>
          <details>
            <summary>查看输入和输出格式</summary>
            <pre>{{ selected.inputSchema }}</pre>
            <pre>{{ selected.outputSchema }}</pre>
          </details>
        </section>
        <PracticeCode
          :ability="selected.capabilities"
          :title="selected.title"
          :key="selected.id + ':' + selected.version + ':' + selected.testVersion"
          :context="problemContext('CURATED', selected.id, selected.version, selected.testVersion)"
          :entry="selected.entrySpec"
          :schema="selected.inputSchema"
          :template="selected.template"
        />
      </div>
      <section v-else-if="route.query.problemId === undefined" class="panel card">
        <form class="actions" @submit.prevent="load()">
          <label
            >语言<select v-model="language">
              <option value="">全部语言</option>
              <option value="java">Java</option>
            </select></label
          >
          <label
            >难度<select v-model="difficulty">
              <option value="">全部难度</option>
              <option v-for="(label, id) in labels" :key="id" :value="id">{{ label }}</option>
            </select></label
          >
          <label
            >知识点名称或编号<input
              v-model="topic"
              placeholder="完整名称，如数组或 BFS"
              maxlength="64"
          /></label>
          <button class="primary-button" :disabled="busy">筛选题目</button>
        </form>
        <p v-if="applied?.topic && !busy && !error && items.length" role="status" class="hint">
          知识点「{{ applied.topic }}」 · {{ next ? '已加载' : '共' }} {{ items.length }} 道题
        </p>
        <div v-if="!busy && !error && !items.length" class="empty-content">
          <h2>暂无符合条件的已发布题目</h2>
          <p>请调整筛选条件，或先用自己的题目练习。</p>
          <RouterLink to="/custom" class="text-link">进入自定义练习 →</RouterLink>
        </div>
        <div v-for="p in items" :key="p.id" class="row history-row">
          <div>
            <h3>{{ p.title }}</h3>
            <p class="hint">
              {{ labels[p.difficulty] }} · {{ p.topics.join(' / ') }} · v{{ p.version }}
            </p>
          </div>
          <RouterLink
            v-if="java && p.languages.includes('java')"
            class="secondary-button"
            :to="{ path: '/curated', query: { problemId: p.id, version: p.version } }"
            >打开题目</RouterLink
          >
          <p v-else>Java 暂不可用</p>
        </div>
        <button
          v-if="next && JSON.stringify(filter) === JSON.stringify(applied)"
          :disabled="busy"
          class="plain-button"
          @click="load(true)"
        >
          加载更多
        </button>
      </section>
    </template>
  </main>
</template>
