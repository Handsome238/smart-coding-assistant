<script setup lang="ts">
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import { bound, check, type Frame, type Api, type Manifest } from '../../api/activities'
import type { Submission } from '../../api/code'
const p = defineProps<{ api: Api; sub: Submission; manifest: Manifest }>()
const list = ref<Frame[]>([]),
  index = ref(0),
  busy = ref(false),
  error = ref(''),
  playing = ref(false)
const event = computed(() => list.value[index.value]),
  lines = p.sub.source.split('\n')
const m = p.manifest
function changed(name: string, index: number) {
  return event.value.changed.some(
    (c) => c.frameId === event.value.frameId && c.name === name && c.path[0] === index,
  )
}
let timer: ReturnType<typeof setTimeout>,
  verified = false,
  alive = true
function pause() {
  clearTimeout(timer)
  playing.value = false
}
onBeforeUnmount(() => {
  alive = false
  pause()
})
async function load() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    if (!verified) {
      const x = await p.api.manifest(m.traceId)
      bound(p.sub, x)
      check(
        x.traceId === m.traceId &&
          x.eventCount === m.eventCount &&
          x.evidenceId === m.evidenceId &&
          x.inputRef === m.inputRef &&
          x.phaseSemantics === 'BEFORE_LOCATION' &&
          x.eventCount <= 800 &&
          x.status === m.status,
      )
      verified = true
    }
    if (list.value.length < m.eventCount) {
      const page = await p.api.events(m, list.value.length)
      list.value.push(...page.items)
    }
  } catch (e) {
    pause()
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
async function forward() {
  if (index.value + 1 >= list.value.length) await load()
  if (index.value + 1 < list.value.length) index.value++
  if (!alive || index.value >= m.eventCount - 1 || error.value) pause()
  if (playing.value) timer = setTimeout(forward, 850)
}
function previous() {
  pause()
  index.value--
}
function next() {
  pause()
  void forward()
}
function toggle() {
  if (playing.value) pause()
  else {
    playing.value = true
    void forward()
  }
}
onMounted(load)
</script>
<template>
  <section class="stack">
    <h3>执行回放 · {{ m.status }} · {{ m.executionStatus ?? '未观察到程序结束' }}</h3>
    <p class="hint">
      输入 {{ m.inputRef }} · 采集结束不代表算法正确。行定位显示执行前状态，变化相对上一停止点。
    </p>
    <p v-if="m.truncated || m.status === 'TRUNCATED'" class="issue">
      轨迹已裁剪 · {{ m.truncationReason }}，缺失内容未采集。
    </p>
    <p v-if="error" class="issue">
      {{ error }} <button class="plain-button" @click="load">重试读取</button>
    </p>
    <p v-if="busy">正在读取事件…</p>
    <p v-else-if="!m.eventCount">没有可回放的事件。</p>
    <template v-if="event">
      <div class="actions">
        <button class="secondary-button" :disabled="!index || busy" @click="previous">
          上一步
        </button>
        <button
          class="primary-button"
          :disabled="busy || index + 1 >= m.eventCount"
          @click="toggle"
        >
          {{ playing ? '暂停' : '播放' }}
        </button>
        <button
          class="secondary-button"
          :disabled="busy || index + 1 >= m.eventCount"
          @click="next"
        >
          下一步
        </button>
        <span>{{ event.eventId }} / {{ m.eventCount }}</span>
      </div>
      <input
        type="range"
        aria-label="已加载事件"
        min="0"
        :max="list.length - 1"
        v-model.number="index"
        :disabled="busy"
        @input="pause"
      />
      <b
        >{{ event.kind }} · {{ event.phase }} · {{ event.source ?? '无源码位置' }}
        {{ event.line }}</b
      >
      <pre
        v-if="event.line"
      ><template v-for="n in [event.line-1,event.line,event.line+1]" :key="n"><span v-if="n>0&&n<=lines.length" :class="{focus:n===event.line}">{{n}}　{{lines[n-1]}}</span></template></pre>
      <p v-if="event.truncated" class="issue">本帧变量或调用栈已裁剪。</p>
      <p v-if="event.exception" class="issue">
        {{ event.exception.type }} · {{ event.exception.message }} ·
        {{ event.exception.caught ? '已捕获' : '未捕获' }}
      </p>
      <p v-if="event.kind === 'METHOD_EXIT'">返回 {{ JSON.stringify(event.returnValue) }}</p>
      <b>当前帧 · {{ event.method }} {{ event.frameId }}</b>
      <div v-for="(meta, name) in event.variableMeta" :key="name">
        {{ meta.type }} {{ name }} · {{ meta.scopeId }}
        <div class="cells" v-if="Array.isArray(event.arrays[name])">
          <span
            v-for="(cell, i) in event.arrays[name]"
            :key="i"
            :class="{ focus: changed(String(name), i) }"
            ><small>[{{ i }}]</small>{{ JSON.stringify(cell) }}</span
          >
          <span v-if="!event.arrays[name]?.length">[]</span>
        </div>
        <pre v-else>{{
          JSON.stringify(
            Object.hasOwn(event.arrays, name) ? event.arrays[name] : event.locals[name],
          ) ?? '未采集'
        }}</pre>
        <span v-if="meta.truncated" class="hint"
          >已裁剪
          <template v-if="meta.totalLength !== undefined"
            >{{ meta.capturedLength }} / {{ meta.totalLength }}</template
          >，其余未采集</span
        >
      </div>
      <b>变化</b>
      <div v-for="(c, i) in event.changed" :key="i">
        {{ c.frameId }} · {{ c.name }}{{ c.path.map((n) => '[' + n + ']').join('') }} ·
        {{ c.changeType }}　{{ c.changeType === 'ADDED' ? '不存在' : JSON.stringify(c.before) }} →
        {{ c.changeType === 'REMOVED' ? '不存在' : JSON.stringify(c.after) }}
      </div>
      <b>调用栈 · 顶帧在前</b>
      <div v-for="s in event.stack" :key="s.frameId">
        {{ s.method }} · {{ s.frameId }} · 行 {{ s.line ?? '—' }}
      </div>
    </template>
  </section>
</template>
<style scoped>
.cells {
  display: flex;
  gap: 6px;
  max-width: 100%;
  overflow: auto;
  padding: 6px 0;
}
.cells span {
  border: 1px solid var(--ink);
  border-radius: 9px;
  min-width: 46px;
  flex: none;
  text-align: center;
  padding: 6px;
  font-family: Consolas, monospace;
}
.cells small {
  display: block;
  color: var(--muted);
}
pre span {
  display: block;
}
.focus {
  background: #ffdf64;
  color: #172047;
}
</style>
