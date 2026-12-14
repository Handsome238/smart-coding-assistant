<script setup lang="ts">
import { watch, computed, onMounted, onBeforeUnmount, ref } from 'vue'
import { codeApi, type Submission, type InputRecord } from '../../api/code'
import type { ExerciseDefinition } from '../../api/types'
import { codeError, ownerKey } from '../../state/codeDraft'
import { inputValue, pendingPost } from '../../state/submission'
import { parameters } from '../../state/entry'

const props = defineProps<{
  token: string
  owner: string
  sub: Submission
  allowWrite: boolean
  schema?: ExerciseDefinition['inputSchema']
  notes?: string
  limit: number
}>()
const emit = defineEmits<{ inputReady: [ref?: string] }>()
const spec = props.sub.entrySpec
const fields = spec.mode === 'EXPLAIN_ONLY' ? [] : parameters(spec)
const raw = ref(fields.map(() => ''))
const inputRef = ref('')
const registered = ref('')
const saved = ref<InputRecord>()
const error = ref('')
const busy = ref(false)
watch(
  [raw, inputRef, busy, saved],
  () => {
    const s = saved.value
    emit(
      'inputReady',
      !busy.value &&
        s?.inputRef === inputRef.value.trim() &&
        registered.value === JSON.stringify(raw.value)
        ? s.inputRef
        : undefined,
    )
  },
  { deep: true },
)
const storeKey = ownerKey(props.owner) + 'input:' + props.sub.submissionId
const action = pendingPost(storeKey + ':pending')
let alive = true
onBeforeUnmount(() => {
  alive = false
})
const origins = {
  CUSTOM: '手动输入',
  SAMPLE: '公开样例',
  USER_CASE: '用户用例',
  COUNTEREXAMPLE: '反例',
}
const showCopy = computed(
  () =>
    props.allowWrite &&
    saved.value &&
    fields.some((p, i) => text(saved.value!.value[p.name]) !== raw.value[i]),
)
function text(value: unknown) {
  return typeof value === 'string' ? value : JSON.stringify(value)
}
function fill() {
  const record = saved.value
  if (!record) return
  raw.value = fields.map((p) => text(record.value[p.name]))
  registered.value = JSON.stringify(raw.value)
}
function display(result: InputRecord) {
  registered.value = JSON.stringify(raw.value)
  saved.value = result
  inputRef.value = result.inputRef
  if (alive)
    try {
      localStorage.setItem(storeKey, result.inputRef)
    } catch {
      error.value = '输入已保存，请手动记下输入编号。'
    }
}
async function read() {
  if (busy.value || !inputRef.value.trim()) return
  busy.value = true
  error.value = ''
  saved.value = undefined
  try {
    display(await codeApi.input(props.token, props.sub, inputRef.value.trim()))
  } catch (e) {
    error.value = codeError(e)
  } finally {
    busy.value = false
  }
}
async function send() {
  if (busy.value || !props.allowWrite) return
  error.value = ''
  busy.value = true
  try {
    const value = inputValue(props.sub, raw.value, props.schema, props.limit)
    const key = await action.key(value)
    if (!alive) return
    const result = await codeApi.saveInput(props.token, props.sub, value, key)
    action.complete()
    display(result)
  } catch (e) {
    error.value = codeError(e)
  } finally {
    busy.value = false
  }
}
onMounted(() => {
  try {
    inputRef.value = localStorage.getItem(storeKey) ?? ''
  } catch {
    /* 可手动按编号读取 */
  }
  if (inputRef.value) void read()
})
</script>
<template>
  <section class="stack inputs">
    <h3>提交输入</h3>
    <fieldset v-if="allowWrite" class="stack" :disabled="busy">
      <p v-if="spec.mode === 'JAVA_METHOD'" class="hint">
        字符串直接填写。数组用 JSON，long 数组元素用双引号。无参数方法提交空对象。
      </p>
      <label v-for="(p, i) in fields" :key="p.name"
        >{{ p.name }} · {{ p.type }}
        <textarea v-model="raw[i]" :rows="spec.mode === 'JAVA_MAIN' ? 4 : 1" spellcheck="false" />
      </label>
      <div class="actions">
        <button class="secondary-button" @click="send">保存并校验输入</button>
        <button
          v-if="spec.mode === 'JAVA_MAIN' && notes"
          class="plain-button"
          @click="raw[0] = notes"
        >
          使用输入笔记
        </button>
      </div>
    </fieldset>
    <form class="actions" @submit.prevent="read">
      <label
        >输入编号<input
          v-model="inputRef"
          :disabled="busy"
          placeholder="输入本次提交的 inputRef"
          maxlength="64"
      /></label>
      <button class="secondary-button" :disabled="busy || !inputRef.trim()">读取输入</button>
    </form>
    <p class="issue" role="alert" v-if="error">{{ error }}</p>
    <div v-if="saved" class="entry-note">
      <b>{{ origins[saved.origin] }} · 已保存</b>
      <p v-if="registered !== JSON.stringify(raw)" class="issue">
        输入已编辑，请重新保存后再运行或回放。
      </p>
      <p>{{ saved.inputRef }}</p>
      <pre>{{ JSON.stringify(saved.value, null, 2) }}</pre>
      <p>仅表示输入已登记，不代表代码运行或测试通过。</p>
      <button v-if="showCopy" class="plain-button" @click="fill">填入编辑区</button>
    </div>
  </section>
</template>
<style scoped>
.inputs {
  padding-top: 16px;
  border-top: 1px solid var(--border);
}
</style>
