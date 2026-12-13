<script setup lang="ts">
import { ref } from 'vue'
import { exerciseApi, exerciseError, type ExerciseQuery } from '../../api/exercises'
import type { ExerciseDraft, ExerciseStatus, ExerciseSummary } from '../../api/types'

const props = defineProps<{ token: string }>()
const dialog = ref<HTMLDialogElement>()
const query = ref('')
const status = ref<ExerciseStatus | ''>('')
const items = ref<ExerciseSummary[]>([])
const next = ref<string | null>(null)
const preview = ref<ExerciseDraft | null>(null)
const busy = ref(false)
const error = ref('')
const labels = {
  NOT_STARTED: '未开始',
  IN_PROGRESS: '练习中',
  USER_TESTS_MATCHED: '个人测试匹配',
  NEEDS_ATTENTION: '需要检查',
}
let filters: ExerciseQuery = {}
let generation = 0

function openLibrary() {
  dialog.value?.showModal()
  query.value = ''
  status.value = ''
  void search()
}

// 关闭后再打开或发起新搜索时，忽略上一轮延迟到达的结果。
async function load<T>(read: () => Promise<T>, apply: (data: T) => void) {
  const id = ++generation
  busy.value = true
  error.value = ''
  try {
    const result = await read()
    if (id === generation) apply(result)
  } catch (e) {
    if (id === generation) error.value = exerciseError(e)
  } finally {
    if (id === generation) busy.value = false
  }
}

function search(more = false) {
  if (!more) {
    items.value = []
    next.value = null
    preview.value = null
    filters = {
      q: query.value.trim() ? query.value : undefined,
      status: status.value || undefined,
      limit: 10,
    }
  }
  const params = { ...filters, cursor: next.value ?? undefined }
  return load(
    () => exerciseApi.list(props.token, params),
    (page) => {
      items.value = [...items.value, ...page.items]
      next.value = page.nextCursor
    },
  )
}

function view(id: string) {
  return load(
    () => exerciseApi.draft(props.token, id),
    (draft) => {
      preview.value = draft
    },
  )
}
</script>

<template>
  <button
    class="plain-button library-link"
    type="button"
    aria-haspopup="dialog"
    @click="openLibrary"
  >
    我的练习
  </button>
  <dialog ref="dialog" aria-labelledby="library-title">
    <header>
      <h2 id="library-title">{{ preview ? '题意草稿 · 只读' : '我的练习' }}</h2>
      <button class="plain-button" type="button" @click="dialog?.close()">关闭</button>
    </header>
    <section v-if="preview">
      <button class="plain-button" type="button" @click="preview = null">← 返回列表</button>
      <h3>{{ preview.title }}</h3>
      <p class="field-help">
        草稿修订 {{ preview.draftRevision }} · {{ new Date(preview.updatedAt).toLocaleString() }}
      </p>
      <p class="statement">{{ preview.rawStatement }}</p>
      <p class="field-help">这里显示当前草稿原文，已确认题意可能不同。查看不会改变本机编辑内容。</p>
    </section>
    <section v-else>
      <form @submit.prevent="search()">
        <input
          type="search"
          aria-label="按标题搜索"
          placeholder="按标题搜索"
          v-model="query"
          :disabled="busy"
          autofocus
        />
        <select aria-label="题意确认状态" v-model="status" :disabled="busy">
          <option value="">全部状态</option>
          <option value="DRAFT">草稿</option>
          <option value="CONFIRMED">已确认</option>
        </select>
        <button class="secondary-button" :disabled="busy || [...query].length > 100">查询</button>
      </form>
      <p v-if="[...query].length > 100" role="alert">查询标题最多 100 字。</p>
      <p v-if="error" class="failure" role="alert">{{ error }}</p>
      <p v-else-if="busy" role="status">正在读取…</p>
      <p v-else-if="!items.length" class="field-help">
        没有找到练习。可以调整筛选条件，或返回工作台新建。
      </p>
      <ul v-if="items.length">
        <li v-for="item in items" :key="item.exerciseId">
          <div>
            <RouterLink class="exercise-open" :to="'/custom/' + item.exerciseId"
              >{{ item.title }} · 打开练习</RouterLink
            >
            <p class="field-help">
              {{ item.status === 'DRAFT' ? '草稿' : '已确认' }} ·
              {{ labels[item.practiceStatus] }} · {{ new Date(item.updatedAt).toLocaleString() }}
            </p>
          </div>
          <button
            type="button"
            class="secondary-button"
            :disabled="busy"
            @click="view(item.exerciseId)"
          >
            查看题面
          </button>
        </li>
      </ul>
      <button
        v-if="next && (filters.q ?? '') === query && (filters.status ?? '') === status"
        class="plain-button"
        type="button"
        :disabled="busy"
        @click="search(true)"
      >
        加载更多
      </button>
    </section>
  </dialog>
</template>

<style scoped>
.exercise-open {
  color: var(--accent);
  font-weight: 600;
  text-underline-offset: 4px;
}
.library-link {
  color: var(--accent);
  padding: 4px 0 4px 12px;
  min-height: 32px;
}
dialog {
  color: inherit;
  width: min(620px, 94vw);
  max-height: 80vh;
  padding: 0;
  border: 0;
  border-radius: var(--radius);
  font-size: 14px;
  overflow-wrap: anywhere;
}
dialog::backdrop {
  background: #163f3466;
}
header,
form,
li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
header {
  border-bottom: 1px solid var(--border);
  padding: 8px 20px;
  position: sticky;
  top: 0;
  background: white;
}
section {
  padding: 16px 20px;
}
form {
  flex-wrap: wrap;
  margin-bottom: 14px;
}
input {
  flex: 1 1 150px;
  min-width: 0;
}
select {
  font: inherit;
  color: inherit;
  border: 1px solid #cbd6d0;
  border-radius: 6px;
  padding: 10px;
  background: white;
}
ul {
  list-style: none;
  margin: 0;
  padding: 0;
}
li {
  padding: 14px 0;
  border-top: 1px solid var(--border);
}
.statement {
  white-space: pre-wrap;
  margin: 16px 0;
  padding: 14px;
  background: #f3f7f4;
  line-height: 1.8;
}
.failure {
  color: #9b3628;
}
</style>
