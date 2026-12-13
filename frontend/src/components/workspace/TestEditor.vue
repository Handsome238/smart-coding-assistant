<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import type { Capabilities, ExerciseDefinition, TestSet } from '../../api/types'
import { ApiError } from '../../api/client'
import { exerciseApi, exerciseError, sameVersions } from '../../api/exercises'
import {
  caseKey,
  casesPrefix,
  caseWrites,
  localCases,
  mergeCases,
  rowFor,
  type CaseDraft,
  type CaseRow,
} from '../../state/cases'
import { parameters, signature } from '../../state/entry'
const props = defineProps<{
  token: string
  owner: string
  id: string
  definition: ExerciseDefinition
  base: TestSet
  limits: Capabilities['limits']
  locked: boolean
}>()
const emit = defineEmits<{ changed: [message: string]; refresh: [] }>()
const entry = props.definition.entrySpec
const main = entry.mode === 'JAVA_MAIN'
const params = parameters(entry)
const max = Math.min(30, props.limits.userCases)
const prefix = casesPrefix(props.owner, props.id)
const key = caseKey(prefix, props.base)
const rows = ref<CaseRow[]>([])
const stored = ref<CaseDraft[]>([])
const dirty = ref(false)
const ready = ref(false)
const busy = ref(false)
const error = ref('')
const warning = ref('')
const clearAll = ref(false)
const pending = computed(() => stored.value[0])
const sameBase = computed(() => pending.value && sameVersions(pending.value, props.base))
const compatible = computed(
  () => pending.value && signature(pending.value.entry) === signature(entry),
)
const baseline = (row: CaseRow) => props.base.cases.find((c) => c.caseId === row.caseId)
const sources = { MODEL_SUGGESTED: '模型建议', USER: '用户填写', REVIEWED_REFERENCE: '审核参考' }
let lastWrite = ''
let merged: CaseDraft | undefined
async function open() {
  error.value = ''
  busy.value = true
  try {
    const current = await exerciseApi.tests(props.token, props.id, props.base)
    rows.value = current.cases.map((c) => rowFor(entry, c))
    try {
      stored.value = localCases(localStorage, prefix).sort(
        (a, b) => Number(sameVersions(b, props.base)) - Number(sameVersions(a, props.base)),
      )
    } catch {
      warning.value = '无法读取本机测试草稿。'
    }
    ready.value = true
  } catch (e) {
    error.value = exerciseError(e)
  } finally {
    busy.value = false
  }
}
onMounted(open)

function cache() {
  dirty.value = true
  clearAll.value = false
  error.value = ''
  const snapshot: CaseDraft = {
    exerciseVersion: props.base.exerciseVersion,
    testVersion: props.base.testVersion,
    editedAt: new Date().toISOString(),
    entry,
    cases: rows.value,
  }
  lastWrite = JSON.stringify(snapshot)
  try {
    localStorage.setItem(key, lastWrite)
    warning.value = ''
  } catch {
    warning.value = '本机保存失败，请勿刷新页面。'
  }
}
watch(
  rows,
  () => {
    if (ready.value) cache()
  },
  { deep: true, flush: 'sync' },
)

function applyLocal() {
  const source = pending.value
  if (!source || !compatible.value) return
  if (!sameBase.value) merged = source
  stored.value = []
  rows.value = sameVersions(source, props.base)
    ? source.cases
    : mergeCases(rows.value, source.cases)
}
function discard() {
  const source = pending.value
  if (!source || !window.confirm('确定放弃这份未保存的本机测试草稿？')) return
  try {
    localStorage.removeItem(caseKey(prefix, source))
    stored.value.shift()
  } catch {
    warning.value = '无法清除本机草稿。'
  }
}
async function save() {
  if (
    busy.value ||
    !dirty.value ||
    pending.value ||
    props.locked ||
    (!rows.value.length && !clearAll.value)
  )
    return
  busy.value = true
  error.value = ''
  try {
    const writes = caseWrites(rows.value, props.definition, props.limits, props.base)
    const result = await exerciseApi.saveTests(props.token, props.id, props.base, writes)
    try {
      if (localStorage.getItem(key) === lastWrite) localStorage.removeItem(key)
      if (merged && localStorage.getItem(caseKey(prefix, merged)) === JSON.stringify(merged))
        localStorage.removeItem(caseKey(prefix, merged))
    } catch {
      warning.value = '测试已保存，请检查本机缓存。'
    }
    dirty.value = false
    emit(
      'changed',
      '已保存测试 v' + result.testVersion + '，共 ' + result.cases.length + ' 条。尚未运行。',
    )
  } catch (e) {
    error.value = exerciseError(e)
    if (e instanceof ApiError && e.code === 'VERSION_CONFLICT') {
      cache()
      error.value = '测试版本已变化，已保留本机编辑。'
      if (!warning.value) emit('refresh')
    }
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <div class="stack">
    <section v-if="pending" class="panel card conflict">
      <h2>{{ sameBase ? '发现未保存的测试草稿' : '测试版本已变化，请比较后合并' }}</h2>
      <p>
        本机题意 v{{ pending.exerciseVersion }} · 测试 v{{ pending.testVersion }} ·
        {{ new Date(pending.editedAt).toLocaleString() }}
      </p>
      <details>
        <summary>比较本机与已保存的用例</summary>
        <div class="pair">
          <div>
            本机
            <pre>{{ pending.cases }}</pre>
          </div>
          <div>
            当前版本
            <pre>{{ base.cases }}</pre>
          </div>
        </div>
      </details>
      <p v-if="!compatible" class="hint">入口签名已变化，请对照本机数据手动录入新用例。</p>
      <p v-else-if="!sameBase" class="hint">
        同编号采用本机编辑，保留服务端新增项。请核对删除项、输入和期望后再保存。
      </p>
      <div class="actions">
        <button v-if="compatible" class="secondary-button" @click="applyLocal">
          {{ sameBase ? '恢复本机编辑' : '合并到编辑区' }}
        </button>
        <button class="plain-button" @click="stored = []">继续使用服务端版本</button>
        <button class="plain-button" @click="discard">放弃本机草稿</button>
      </div>
    </section>
    <div class="row">
      <h2>测试用例 · {{ rows.length }} / {{ max }}</h2>
      <span class="hint" role="status">{{
        busy ? '正在同步…' : dirty ? '本机编辑 · 尚未提交' : '测试 v' + base.testVersion
      }}</span>
    </div>
    <p class="hint">
      {{
        main
          ? '按文本精确比较，保留空格和空行。'
          : '数组使用 JSON，如 [1,2]。long 数组中的元素须加双引号。字符串直接填写原文。'
      }}
      不填期望值的用例仅用于观察。
    </p>
    <p v-if="warning" class="issue">{{ warning }}</p>
    <button v-if="!ready && !busy" class="secondary-button" @click="open">重新读取用例</button>
    <fieldset class="stack" :disabled="busy || locked || !ready || !!pending">
      <section v-for="(row, i) in rows" :key="i" class="panel card">
        <div class="row">
          <h3>用例 {{ i + 1 }} · {{ row.expectedProvided ? '比较' : '观察' }}</h3>
          <button class="plain-button" @click="rows.splice(i, 1)">删除用例 {{ i + 1 }}</button>
        </div>
        <p v-if="baseline(row)?.expectedSource" class="hint">
          已保存期望来源 · {{ sources[baseline(row)!.expectedSource!] }} ·
          {{ baseline(row)?.verificationStatus === 'USER_CONFIRMED' ? '用户已确认' : '待核对' }}
        </p>
        <label v-for="(p, j) in params" :key="p.name"
          >{{ p.name }} · {{ p.type }}
          <textarea
            v-model="row.inputs[j]"
            :rows="main ? 3 : 1"
            spellcheck="false"
            @input="row.confirmed = false"
          />
        </label>
        <label class="check"
          ><input
            type="checkbox"
            v-model="row.expectedProvided"
            @change="row.confirmed = false"
          />填写期望值</label
        >
        <template v-if="row.expectedProvided">
          <label
            >期望输出 · {{ main ? 'stdout' : entry.returnType
            }}<textarea
              v-model="row.expected"
              :rows="main ? 3 : 1"
              @input="row.confirmed = false"
            />
          </label>
          <label v-if="main" class="check"
            ><input
              type="checkbox"
              v-model="row.ignoreNewline"
              @change="row.confirmed = false"
            />忽略一个末尾换行</label
          >
          <label class="check"
            ><input type="checkbox" v-model="row.confirmed" />我已核对本例的输入与期望输出</label
          >
        </template>
      </section>
      <p v-if="!rows.length && ready" class="entry-note">
        还没有用例。添加输入后可以选择是否填写期望值。
      </p>
      <label v-if="!rows.length && dirty" class="check"
        ><input type="checkbox" v-model="clearAll" />确认保存空测试集</label
      >
      <div class="actions">
        <button
          class="secondary-button"
          :disabled="rows.length >= max"
          @click="rows.push(rowFor(entry))"
        >
          ＋ 添加用例
        </button>
        <button
          class="primary-button"
          :disabled="!dirty || (!rows.length && !clearAll)"
          @click="save"
        >
          保存整套测试
        </button>
      </div>
    </fieldset>
    <p v-if="error" role="alert" class="issue">{{ error }}</p>
  </div>
</template>
