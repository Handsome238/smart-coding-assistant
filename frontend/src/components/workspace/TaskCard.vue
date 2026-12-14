<script setup lang="ts">
import { ref, onBeforeUnmount } from 'vue'
import { check, type Api, type Task } from '../../api/activities'
import { watchTask, active } from '../../state/watchTask'
const p = defineProps<{ api: Api; initial: Task; validate: (t: Task) => void }>()
const emit = defineEmits<{ done: [t: Task] }>()
const task = ref(p.initial),
  error = ref(''),
  notice = ref(''),
  busy = ref(false)
const names = {
  QUEUED: '排队中',
  RUNNING: '处理中',
  SUCCEEDED: '任务完成',
  FAILED: '任务失败',
  TIMED_OUT: '任务超时',
  CANCELLED: '已取消',
}
const monitor = watchTask(
  p.api,
  p.initial,
  (t) => {
    p.validate(t)
    task.value = t
    error.value = ''
    if (!active(t)) emit('done', t)
  },
  (m) => (error.value = m),
)
onBeforeUnmount(monitor.stop)
async function cancel() {
  busy.value = true
  try {
    const r = await p.api.cancel(task.value.taskId)
    check(r.taskId === task.value.taskId)
    notice.value = r.cancelApplied ? '取消已受理' : '任务已结束，保留原结果'
    await monitor.refresh()
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <div class="stack">
    <div class="row">
      <b role="status">{{ task.type }} · {{ names[task.state] }}</b>
      <span v-if="task.progress" class="hint"
        >{{ task.progress.stage }}　{{ task.progress.completed }} /
        {{ task.progress.total ?? '—' }}</span
      >
      <button v-if="active(task)" class="secondary-button" :disabled="busy" @click="cancel">
        取消任务
      </button>
    </div>
    <small>{{ task.taskId }} · {{ new Date(task.createdAt).toLocaleString() }}</small>
    <p v-if="notice">{{ notice }}</p>
    <p class="issue" v-if="error">
      {{ error }} <button class="plain-button" @click="monitor.refresh">重新查询</button>
    </p>
    <p class="issue" v-if="task.error">{{ task.error.code }} · {{ task.error.message }}</p>
  </div>
</template>
