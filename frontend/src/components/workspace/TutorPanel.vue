<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { check, type Reply, type Api, type Task, type Message } from '../../api/activities'
import { byteCount, normalize, type Submission } from '../../api/code'
import { capabilities } from '../../state/session'
const p = defineProps<{
  api: Api
  sub: Submission
  ready: boolean
  busy: boolean
  reply?: Reply
  evidence?: string
}>()
const emit = defineEmits<{ ask: [post: () => Promise<Task>]; patch: [source: string] }>()
const conversation = ref(''),
  history = ref<Message[]>([]),
  next = ref<string | null>(null),
  text = ref(''),
  level = ref(1),
  error = ref(''),
  loading = ref(false),
  display = ref<Reply>(),
  from = ref(1),
  to = ref(1)
const lines = p.sub.source.split('\n')
const suggestion = computed(() => display.value?.content.suggestedCode)
const valid = computed(
  () =>
    p.ready &&
    display.value?.deliveryMode === 'MODEL' &&
    display.value.content.hintLevel === 3 &&
    display.value.submissionId === p.sub.submissionId &&
    suggestion.value?.baseSubmissionId === p.sub.submissionId &&
    suggestion.value.baseCodeHash === p.sub.codeHash,
)
const proposed = computed(() => {
  if (
    !valid.value ||
    !suggestion.value ||
    !Number.isInteger(from.value) ||
    !Number.isInteger(to.value) ||
    from.value < 1 ||
    to.value < from.value ||
    to.value > lines.length
  )
    return ''
  return [
    ...lines.slice(0, from.value - 1),
    normalize(suggestion.value.snippet),
    ...lines.slice(to.value),
  ].join('\n')
})
let generation = 0
async function load(more = false) {
  const ticket = ++generation
  loading.value = true
  error.value = ''
  try {
    if (!conversation.value) {
      const list = await p.api.conversations(p.sub)
      if (ticket !== generation) return
      conversation.value = list.items[0]?.conversationId ?? ''
    }
    if (!conversation.value) return
    const data = await p.api.messages(
      conversation.value,
      more ? (next.value ?? undefined) : undefined,
    )
    if (ticket !== generation) return
    history.value = more ? [...history.value, ...data.items] : data.items
    next.value = data.nextCursor
  } catch (e) {
    if (ticket === generation) error.value = (e as Error).message
  } finally {
    if (ticket === generation) loading.value = false
  }
}
onMounted(() => load())
watch(
  () => p.reply,
  (r) => {
    display.value = r
    if (r) {
      conversation.value = r.conversationId
      void load()
    }
  },
  { immediate: true },
)
async function show(m: Message) {
  if (!m.replyId) return
  const ticket = ++generation
  loading.value = true
  try {
    const r = await p.api.reply(m.replyId)
    check(
      r.conversationId === conversation.value &&
        r.submissionId === m.submissionId &&
        r.replyId === m.replyId,
    )
    if (ticket === generation) display.value = r
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    if (ticket === generation) loading.value = false
  }
}
function ask() {
  const question = text.value.trim(),
    hint = level.value,
    refs = p.evidence ? [p.evidence] : []
  if (!p.ready || !question || [...question].length > 4000 || p.busy || loading.value) return
  emit('ask', async () => {
    if (!conversation.value) {
      const latest = await p.api.conversations(p.sub)
      conversation.value =
        latest.items[0]?.conversationId ?? (await p.api.create(p.sub)).conversationId
    }
    const task = await p.api.ask(conversation.value, p.sub, question, hint, refs)
    if (text.value.trim() === question) text.value = ''
    void load()
    return task
  })
}
function apply() {
  if (
    valid.value &&
    proposed.value &&
    window.confirm('确认用预览中的完整代码更新草稿并创建新提交？')
  )
    emit('patch', proposed.value)
}
</script>
<template>
  <section class="stack">
    <h3>分级辅导</h3>
    <p class="hint" v-if="!capabilities?.features.modelTutor">模型未开放，回复仅整理已知事实。</p>
    <label
      >提示等级<select v-model.number="level">
        <option value="1">一级 · 概念</option>
        <option value="2">二级 · 定位条件</option>
        <option value="3">三级 · 局部思路与改法</option>
      </select></label
    >
    <label
      >向助手提问<textarea rows="3" v-model="text" placeholder="哪一步让我漏掉了答案？" />
    </label>
    <p v-if="evidence" class="hint">随问题附上所选证据 {{ evidence }}</p>
    <button
      class="primary-button"
      :disabled="!ready || busy || loading || !text.trim() || [...text.trim()].length > 4000"
      @click="ask"
    >
      发送问题
    </button>
    <p v-if="error" class="issue">{{ error }}</p>
    <article v-if="display" class="entry-note stack" :key="display.replyId">
      <b>{{
        display.deliveryMode === 'MODEL'
          ? '模型提示 · ' + display.content.hintLevel + ' 级'
          : '事实回复 · 未使用模型'
      }}</b>
      <p v-if="display.submissionId !== sub.submissionId" class="issue">
        其他提交的历史回复 · {{ display.submissionId }}
      </p>
      <p class="statement-text">{{ display.content.diagnosis }}</p>
      <p class="statement-text">{{ display.content.hintText }}</p>
      <p>{{ display.content.nextAction.label }}</p>
      <small>证据来源　{{ display.content.evidenceRefs.join('、') || '无运行证据' }}</small>
      <template
        v-if="suggestion && display.deliveryMode === 'MODEL' && display.content.hintLevel === 3"
      >
        <pre>{{ suggestion.snippet }}</pre>
        <p v-if="!valid" class="issue">代码、版本或提交已变化，请重新比对。</p>
        <template v-else
          ><div class="pair">
            <label
              >替换起始行<input
                type="number"
                min="1"
                :max="lines.length"
                v-model.number="from" /></label
            ><label
              >结束行（包含）<input
                type="number"
                :min="from"
                :max="lines.length"
                v-model.number="to"
            /></label>
          </div>
          <b>原文件 · 高亮待替换区域</b>
          <pre><span v-for="(line,i) in lines" :key="i" :class="{removed:i+1>=from&&i+1<=to}">{{i+1}}　{{line}}</span></pre>
          <template v-if="proposed"
            ><b>修改后完整文件</b>
            <pre><span v-for="(line,i) in proposed.split('\n')" :key="i" :class="{added:i+1>=from&&i+1<from+normalize(suggestion.snippet).split('\n').length}">{{i+1}}　{{line}}</span></pre>
          </template>
          <button
            class="secondary-button"
            :disabled="busy || !proposed || proposed === sub.source || byteCount(proposed) > 65536"
            @click="apply"
          >
            确认修改并重新提交
          </button></template
        ></template
      >
    </article>
    <details>
      <summary>本版本对话历史</summary>
      <button class="plain-button" :disabled="loading || busy" @click="load()">刷新对话</button>
      <p v-if="!history.length && !loading">暂无对话</p>
      <div v-for="m in history" :key="m.messageId" class="history-row">
        <small
          >{{ new Date(m.createdAt).toLocaleString() }} ·
          {{ m.submissionId === sub.submissionId ? '当前提交' : m.submissionId }}</small
        >
        <p v-if="m.text">{{ m.text }}</p>
        <button class="plain-button" :disabled="loading" v-if="m.replyId" @click="show(m)">
          查看历史回复
        </button>
      </div>
      <button v-if="next" class="plain-button" :disabled="loading" @click="load(true)">
        更早消息
      </button>
    </details>
  </section>
</template>
<style scoped>
pre span {
  display: block;
}
.removed {
  background: #ffd8d8;
}
.added {
  background: #bcf0d8;
}
h3 {
  background: #bcf0d8;
  padding: 12px 16px;
  border-radius: 12px;
}
</style>
