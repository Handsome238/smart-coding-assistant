<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { session, connectionState } from '../state/session'
import { profile, mistakes, type Profile, type Mistake } from '../api/learning'
import type { SourceType, ContextRef } from '../api/types'
const user = computed(() => (connectionState.value === 'connected' ? session.value : null))
const data = ref<Profile>(),
  cards = ref<Mistake[]>([]),
  next = ref<string | null>(null),
  type = ref<SourceType | ''>(''),
  resource = ref(''),
  error = ref(''),
  busy = ref(false)
const modes = {
  NOT_COMPLETED: '未完成',
  INDEPENDENT: '独立完成',
  ASSISTED: '提示后完成',
  AFTER_REFERENCE: '查看参考解后完成',
}
const status = { OPEN: '待复查', RESOLVED: '已解决', USER_CASES_MATCHED: '用户测试已匹配' }
const stamp = (t: string) => new Date(t).toLocaleString()
function label(c: ContextRef) {
  return c.sourceType === 'FREE_CODE'
    ? '自由代码'
    : (c.sourceType === 'CUSTOM' ? '个人题 ' + c.exerciseId : '精选题 ' + c.problemId) +
        ' · 题意 v' +
        (c.exerciseVersion ?? c.problemVersion) +
        ' / 测试 v' +
        c.testVersion
}
let generation = 0
function clear() {
  cards.value = []
  next.value = null
  error.value = ''
}
watch(type, () => {
  resource.value = ''
  clear()
})
watch(resource, clear)
async function load(more = false, all = false) {
  const ticket = ++generation,
    u = user.value
  if (!more) clear()
  if (all) data.value = undefined
  busy.value = false
  if (!u) return
  busy.value = true
  try {
    if (all) {
      const result = await profile(u.accessToken, u.learnerId)
      if (ticket !== generation) return
      data.value = result
    }
    const page = await mistakes(
      u.accessToken,
      type.value,
      resource.value.trim(),
      more ? (next.value ?? undefined) : undefined,
    )
    if (ticket !== generation) return
    cards.value.push(...page.items)
    next.value = page.nextCursor
  } catch (e) {
    if (ticket === generation) error.value = (e as Error).message
  } finally {
    if (ticket === generation) busy.value = false
  }
}
watch(user, () => load(false, true), { immediate: true })
</script>
<template>
  <main id="main-content" class="workspace practice">
    <div class="row">
      <h1>学习记录</h1>
      <button v-if="user" class="secondary-button" :disabled="busy" @click="load(false, true)">
        刷新记录
      </button>
    </div>
    <p v-if="!user" class="entry-note">请先连接匿名档案，查看自己的练习记录。</p>
    <template v-else>
      <p v-if="error" role="alert" class="issue">{{ error }}</p>
      <p v-if="busy" role="status">正在读取记录…</p>
      <div class="pair" v-if="data">
        <section class="card panel">
          <h2>最近活动</h2>
          <p class="hint">最近 20 条运行与辅导 · 自由代码不计入题目完成进度</p>
          <p v-if="!data.recentActivities.length">暂无活动</p>
          <article v-for="a in data.recentActivities" :key="a.taskId" class="history-row">
            <b>{{ a.activityType === 'RUN' ? '运行' : '辅导' }} · {{ label(a) }}</b>
            <p>{{ stamp(a.occurredAt) }}</p>
            <details>
              <summary>关联记录</summary>
              提交 {{ a.submissionId }}<br />任务 {{ a.taskId }}
            </details>
          </article>
        </section>
        <section class="card panel">
          <h2>练习进度</h2>
          <p class="hint">用户测试仅反映已填写的用例。查看参考解计为第 4 级提示。</p>
          <p v-if="!data.recentCompletions.length">暂无完成记录</p>
          <article v-for="a in data.recentCompletions" :key="a.submissionId" class="history-row">
            <b>{{ label(a) }}</b>
            <p>{{ modes[a.completionMode] }} · 最高提示 {{ a.maxHintLevel }} 级</p>
            <p>
              {{
                a.validationBasis === 'USER_CASES'
                  ? '用户测试'
                  : a.validationBasis === 'CURATED_SUITE'
                    ? '精选正式测试'
                    : a.validationBasis
              }}
              · {{ stamp(a.updatedAt) }}
            </p>
            <small>提交 {{ a.submissionId }}</small>
          </article>
        </section>
      </div>
      <section class="panel card">
        <h2>错误记录</h2>
        <form class="actions" @submit.prevent="load()">
          <label
            >来源<select v-model="type" :disabled="busy">
              <option value="">全部来源</option>
              <option value="CURATED">精选题库</option>
              <option value="CUSTOM">自定义练习</option>
              <option value="FREE_CODE">自由代码</option>
            </select></label
          >
          <label v-if="type === 'CUSTOM' || type === 'CURATED'"
            >题目编号（可选）<input v-model="resource" maxlength="64" :disabled="busy" /></label
          ><button :disabled="busy" class="secondary-button">查询错误</button>
        </form>
        <p v-if="!cards.length && !busy && !error" class="hint">
          当前列表为空。调整筛选后点击查询错误。
        </p>
        <article v-for="m in cards" :key="m.cardId" class="history-row">
          <div class="row">
            <b>{{ label(m) }} · {{ m.errorTag }}</b
            ><span class="save-state" :class="{ warning: m.status === 'OPEN' }">{{
              status[m.status]
            }}</span>
          </div>
          <p>{{ stamp(m.createdAt) }} · 提交 {{ m.submissionId }}</p>
          <p>证据 {{ m.evidenceRefs.join('、') }}</p>
        </article>
        <button v-if="next" :disabled="busy" class="secondary-button" @click="load(true)">
          加载更多错误
        </button>
      </section>
    </template>
  </main>
</template>
<style scoped>
.pair {
  align-items: start;
}
.pair section {
  max-height: 490px;
  overflow: auto;
}
h2 {
  padding: 10px 14px;
  border-radius: 12px;
  background: #ffe3ab;
}
.pair section:first-child h2 {
  background: #bcf0d8;
}
.pair section:last-child h2 {
  background: #e2d6ff;
}
</style>
