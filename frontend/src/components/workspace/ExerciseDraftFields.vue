<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { exerciseError } from '../../api/exercises'
import { createPersonalExercise, creationIssue, exerciseBody } from '../../state/exerciseCreation'
import { capabilities, connectionState, session, sessionBusy } from '../../state/session'
import { exerciseModeKey, type LocalDraft } from '../../state/storage'
import ExerciseLibrary from './ExerciseLibrary.vue'

const draft = defineModel<LocalDraft>({ required: true })
const creating = ref(false)
const error = ref('')
const body = computed(() => exerciseBody(draft.value))
const entryMode = computed({
  get: () => body.value.entryMode,
  set: (value) => {
    draft.value.entryMode = value
  },
})
const connected = computed(() => connectionState.value === 'connected' && !sessionBusy.value)
const available = computed(
  () => connected.value && capabilities.value?.features.customExerciseDrafts === true,
)
const issue = computed(() => {
  if (!session.value) return '当前仅保存到本机。建立匿名档案后可新建个人练习，访客草稿将单独保留。'
  if (!connected.value) return '档案未连接，仍可在本机编辑。'
  if (!available.value || !capabilities.value) return '服务端尚未开放个人练习草稿。'
  if (!capabilities.value.languages.some((lang) => lang.id === 'java' && lang.enabled))
    return '当前服务未开放 Java。'
  return creationIssue(body.value, capabilities.value.limits)
})
const sameAction = computed(() => draft.value.creation?.body === JSON.stringify(body.value))
const created = computed(() => sameAction.value && draft.value.creation?.exerciseId)
watch(body, () => {
  error.value = ''
})

async function create() {
  if (creating.value || created.value || issue.value || !session.value) return
  creating.value = true
  error.value = ''
  try {
    const owner = session.value
    const mode = entryMode.value
    const id = await createPersonalExercise(owner.accessToken, draft.value)
    if (session.value?.learnerId === owner.learnerId) {
      try {
        localStorage.setItem(exerciseModeKey(owner.learnerId, id), mode)
      } catch {
        /* 入口也可在题意页重新选择 */
      }
    }
  } catch (e) {
    error.value = exerciseError(e)
  } finally {
    creating.value = false
  }
}
</script>

<template>
  <div class="title-row">
    <label for="exercise-title">练习标题</label>
    <ExerciseLibrary v-if="session && available" :token="session.accessToken" />
  </div>
  <input
    id="exercise-title"
    v-model="draft.title"
    placeholder="例如：统计连续子数组的个数"
    :disabled="creating"
  />
  <label for="statement">题目要求</label>
  <textarea
    id="statement"
    v-model="draft.statement"
    rows="7"
    placeholder="粘贴题面，记录输入、输出和约束。"
    :disabled="creating"
  />
  <template v-if="available">
    <label for="entry-mode">题目入口</label>
    <select id="entry-mode" v-model="entryMode" :disabled="creating">
      <option value="JAVA_MAIN">Main 程序 · 标准输入输出</option>
      <option value="JAVA_METHOD">Solution 方法 · 具名参数</option>
    </select>
    <p v-if="entryMode === 'JAVA_METHOD'" class="field-help">
      此选项仅用于新建题面。编辑器仍保留本机代码，方法参数将在确认题意时设置。
    </p>
    <button
      class="primary-button"
      type="button"
      :disabled="creating || !!issue || !!created"
      @click="create"
    >
      {{
        creating
          ? '正在新建…'
          : created
            ? '已新建个人练习'
            : sameAction
              ? '重试新建'
              : '新建个人练习'
      }}
    </button>
  </template>
  <RouterLink
    v-if="created && available"
    class="secondary-button open-created"
    :to="'/custom/' + created"
    >打开练习，整理题意 →</RouterLink
  >
  <p v-if="error" role="alert" class="field-help failure">{{ error }}</p>
  <p class="field-help" role="status">
    <template v-if="issue">{{ issue }}</template>
    <template v-else-if="created"
      >已保存为题意草稿，可在“我的练习”中查看。代码和输入仍保存在本机。</template
    >
    <template v-else-if="sameAction && !creating"
      >上次新建结果还未确认，请先查看“我的练习”或按原内容重试。</template
    >
    <template v-else>这里只新建练习。修改已有题目，请在“我的练习”中打开对应练习。</template>
  </p>
</template>

<style scoped>
.open-created {
  text-align: center;
  text-decoration: none;
}
.title-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: 32px;
}
select {
  font: inherit;
  font-size: 14px;
  padding: 10px;
  border: 1px solid #cbd6d0;
  border-radius: 6px;
  background: white;
  color: inherit;
}
.failure {
  color: #9b3628;
}
</style>
